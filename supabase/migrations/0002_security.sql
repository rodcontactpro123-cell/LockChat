-- LockChat 0002: helper predicates, Row Level Security, grants, storage + realtime authorization.

-- ---------- helpers (private schema: not exposed through the API) ----------
create or replace function private.is_active_member(uid uuid default auth.uid())
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.profiles p
    where p.id = uid and p.status = 'active' and not p.ban_permanent
      and (p.banned_until is null or p.banned_until <= now()));
$$;

create or replace function private.is_creator(uid uuid default auth.uid())
returns boolean language sql stable security definer set search_path = '' as $$
  select private.is_active_member(uid)
     and exists (select 1 from public.profiles p where p.id = uid and p.role = 'creator');
$$;

create or replace function private.is_blocked(by uuid, who uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.blocks b where b.blocker_id = by and b.blocked_id = who);
$$;

create or replace function private.check_rate_limit(p_key text, p_max int, p_window_seconds int)
returns boolean language plpgsql security definer set search_path = '' as $$
declare v_count int;
begin
  insert into public.rate_limits as r (key, window_start, count) values (p_key, now(), 1)
  on conflict (key) do update set
    window_start = case when r.window_start < now() - make_interval(secs => p_window_seconds) then now() else r.window_start end,
    count        = case when r.window_start < now() - make_interval(secs => p_window_seconds) then 1 else r.count + 1 end
  returning count into v_count;
  return v_count <= p_max;
end $$;

-- ---------- enable RLS everywhere; start from zero privileges ----------
do $$
declare t text;
begin
  foreach t in array array['app_config','profiles','invite_codes','join_requests','moderation_log','rate_limits',
    'identity_keys','one_time_prekeys','media_objects','messages','scheduled_messages','push_tokens','blocks']
  loop
    execute format('alter table public.%I enable row level security', t);
    execute format('revoke all on public.%I from anon, authenticated', t);
  end loop;
end $$;

-- ---------- profiles ----------
grant select on public.profiles to authenticated;
grant update (display_name, avatar_path, last_seen_at) on public.profiles to authenticated;
create policy profiles_select_self    on public.profiles for select to authenticated using (id = auth.uid());
create policy profiles_select_creator on public.profiles for select to authenticated using (private.is_creator());
create policy profiles_update_self    on public.profiles for update to authenticated
  using (id = auth.uid() and private.is_active_member()) with check (id = auth.uid());
-- role/status/ban columns have NO update grant: only SECURITY DEFINER creator RPCs can change them.

-- ---------- invites / join requests / moderation (creator only, read-only; writes via RPC) ----------
grant select on public.invite_codes, public.join_requests, public.moderation_log to authenticated;
create policy invites_creator  on public.invite_codes   for select to authenticated using (private.is_creator());
create policy joinreq_creator  on public.join_requests  for select to authenticated using (private.is_creator());
create policy joinreq_self     on public.join_requests  for select to authenticated using (user_id = auth.uid());
create policy modlog_creator   on public.moderation_log for select to authenticated using (private.is_creator());

-- ---------- Signal public keys ----------
grant select on public.identity_keys to authenticated;     -- own row only; others via fetch_prekey_bundle()
create policy idkeys_self on public.identity_keys for select to authenticated using (user_id = auth.uid());
grant select on public.one_time_prekeys to authenticated;  -- own row only (to count remaining)
create policy otpk_self on public.one_time_prekeys for select to authenticated using (user_id = auth.uid());
-- writes: publish_prekeys() RPC only.

-- ---------- media ----------
grant select, insert on public.media_objects to authenticated;
create policy media_select on public.media_objects for select to authenticated using (
  private.is_active_member() and (owner_id = auth.uid() or exists (
    select 1 from public.messages m where m.media_object_id = media_objects.id and m.recipient_id = auth.uid())));
create policy media_insert on public.media_objects for insert to authenticated
  with check (owner_id = auth.uid() and private.is_active_member() and private.check_rate_limit('media:' || auth.uid(), 60, 60));

-- ---------- messages ----------
grant select, insert on public.messages to authenticated;
grant update (delivered_at, read_at) on public.messages to authenticated;
create policy messages_select on public.messages for select to authenticated
  using (private.is_active_member() and (sender_id = auth.uid() or recipient_id = auth.uid()));
create policy messages_insert on public.messages for insert to authenticated with check (
  sender_id = auth.uid()
  and private.is_active_member() and private.is_active_member(recipient_id)
  and not private.is_blocked(recipient_id, sender_id)
  and private.check_rate_limit('msg:' || auth.uid(), 120, 60));
create policy messages_receipt on public.messages for update to authenticated
  using (private.is_active_member() and recipient_id = auth.uid()) with check (recipient_id = auth.uid());

-- Receipt timestamps are set by the SERVER clock (never client supplied); ciphertext is purged on delivery.
create or replace function private.messages_before_update() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.delivered_at is not null then
    new.delivered_at := coalesce(old.delivered_at, now());
    if old.delivered_at is null then new.ciphertext := '\x'::bytea; end if;
  end if;
  if new.read_at is not null then
    new.read_at := coalesce(old.read_at, now());
    new.delivered_at := coalesce(new.delivered_at, now());
  end if;
  return new;
end $$;
create trigger messages_before_update before update on public.messages
  for each row execute function private.messages_before_update();

-- ---------- scheduled messages (sender-managed until dispatched) ----------
grant select, insert, delete on public.scheduled_messages to authenticated;
grant update (ciphertext, envelope_type, send_at, tz, status) on public.scheduled_messages to authenticated;
create policy sched_select on public.scheduled_messages for select to authenticated
  using (private.is_active_member() and sender_id = auth.uid());
create policy sched_edit on public.scheduled_messages for update to authenticated
  using (sender_id = auth.uid() and status = 'pending' and send_at > now())
  with check (sender_id = auth.uid() and status in ('pending', 'cancelled')
              and (status = 'cancelled' or send_at > now() + interval '30 seconds'));
create policy sched_delete on public.scheduled_messages for delete to authenticated
  using (sender_id = auth.uid() and status = 'pending');
-- app_config is not readable by clients, so the horizon check goes through a definer helper:
create or replace function private.cfg_int(k text) returns int language sql stable security definer set search_path = '' as
  $$ select value::int from public.app_config where key = k $$;
create policy sched_insert on public.scheduled_messages for insert to authenticated with check (
  sender_id = auth.uid() and private.is_active_member() and private.is_active_member(recipient_id)
  and status = 'pending' and send_at > now() + interval '30 seconds'
  and send_at < now() + make_interval(days => private.cfg_int('max_schedule_days'))
  and private.check_rate_limit('sched:' || auth.uid(), 60, 3600));

-- ---------- push tokens / blocks ----------
grant select, insert, update, delete on public.push_tokens to authenticated;
create policy push_own on public.push_tokens for all to authenticated
  using (user_id = auth.uid() and private.is_active_member()) with check (user_id = auth.uid());
grant select, insert, delete on public.blocks to authenticated;
create policy blocks_own on public.blocks for all to authenticated
  using (blocker_id = auth.uid()) with check (blocker_id = auth.uid() and blocked_id <> auth.uid());

-- ---------- storage: private bucket of client-side-encrypted blobs ----------
insert into storage.buckets (id, name, public, file_size_limit)
values ('media', 'media', false, null) on conflict (id) do nothing;   -- real cap = your Supabase plan limit

create policy media_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'media' and private.is_active_member() and exists (
    select 1 from public.media_objects m where m.storage_path = storage.objects.name and m.owner_id = auth.uid()));
create policy media_download on storage.objects for select to authenticated using (
  bucket_id = 'media' and private.is_active_member() and (
    (storage.foldername(name))[1] = auth.uid()::text or exists (
      select 1 from public.messages msg join public.media_objects m on m.id = msg.media_object_id
      where m.storage_path = storage.objects.name and msg.recipient_id = auth.uid())));
create policy media_delete_own on storage.objects for delete to authenticated using (
  bucket_id = 'media' and (storage.foldername(name))[1] = auth.uid()::text);

-- ---------- realtime ----------
alter publication supabase_realtime add table public.messages, public.scheduled_messages, public.join_requests;
-- Presence runs on a PRIVATE channel named 'presence:members'; only active members may join/track.
create policy rt_presence_read  on realtime.messages for select to authenticated
  using (realtime.topic() = 'presence:members' and private.is_active_member());
create policy rt_presence_write on realtime.messages for insert to authenticated
  with check (realtime.topic() = 'presence:members' and private.is_active_member());
