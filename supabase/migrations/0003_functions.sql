-- LockChat 0003: RPCs. Client-callable ones check auth inside; service-only ones are revoked from clients.

-- ===== Registration (called ONLY by the `register` edge function with the service role) =====
create or replace function private.gen_invite_code() returns text
language plpgsql security definer set search_path = '' as $$
declare alphabet constant text := 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
        b bytea := extensions.gen_random_bytes(12); s text := ''; i int;
begin
  for i in 0..11 loop s := s || substr(alphabet, (get_byte(b, i) % 31) + 1, 1); end loop;
  return 'LOCK-' || substr(s,1,4) || '-' || substr(s,5,4) || '-' || substr(s,9,4);
end $$;

create or replace function public.invite_status(p_code text) returns text
language plpgsql security definer set search_path = '' as $$
declare r public.invite_codes;
begin
  select * into r from public.invite_codes where code = upper(btrim(p_code));
  if not found then return 'invalid'; end if;
  if r.revoked_at is not null then return 'revoked'; end if;
  if r.expires_at is not null and r.expires_at <= now() then return 'expired'; end if;
  if r.max_uses is not null and r.uses >= r.max_uses then return 'used'; end if;
  return 'valid';
end $$;

create or replace function public.claim_invite(p_code text)
returns table (invite_id uuid, auto_approve boolean)
language plpgsql security definer set search_path = '' as $$
declare r public.invite_codes;
begin
  select * into r from public.invite_codes where code = upper(btrim(p_code)) for update;
  if not found then raise exception 'invite_invalid'; end if;
  if r.revoked_at is not null then raise exception 'invite_revoked'; end if;
  if r.expires_at is not null and r.expires_at <= now() then raise exception 'invite_expired'; end if;
  if r.max_uses is not null and r.uses >= r.max_uses then raise exception 'invite_used'; end if;
  update public.invite_codes set uses = uses + 1 where id = r.id;
  return query select r.id, r.auto_approve;
end $$;

create or replace function public.release_invite(p_invite uuid) returns void
language sql security definer set search_path = '' as
  $$ update public.invite_codes set uses = greatest(uses - 1, 0) where id = p_invite $$;

create or replace function public.finalize_registration(p_user uuid, p_username text, p_invite uuid, p_message text, p_auto boolean)
returns text language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id, username, display_name, status)
  values (p_user, lower(p_username), p_username, case when p_auto then 'active' else 'pending' end::public.member_status);
  insert into public.join_requests (user_id, invite_id, message, status, decided_at)
  values (p_user, p_invite, left(p_message, 280), case when p_auto then 'approved' else 'pending' end::public.request_status,
          case when p_auto then now() end);
  return case when p_auto then 'active' else 'pending' end;
end $$;

create or replace function public.rl_check(p_key text, p_max int, p_window int) returns boolean
language sql security definer set search_path = '' as $$ select private.check_rate_limit(p_key, p_max, p_window) $$;

revoke execute on function public.invite_status(text), public.claim_invite(text), public.release_invite(uuid),
  public.finalize_registration(uuid,text,uuid,text,boolean), public.rl_check(text,int,int) from public, anon, authenticated;
grant execute on function public.invite_status(text), public.claim_invite(text), public.release_invite(uuid),
  public.finalize_registration(uuid,text,uuid,text,boolean), public.rl_check(text,int,int) to service_role;

-- ===== Member-facing =====
create or replace function public.my_status() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('status', p.status, 'role', p.role, 'banned', (p.ban_permanent or coalesce(p.banned_until > now(), false)),
                            'permanent', p.ban_permanent, 'banned_until', p.banned_until)
  from public.profiles p where p.id = auth.uid() $$;

create or replace function public.search_members(p_query text, p_limit int default 20)
returns table (id uuid, username text, display_name text, avatar_path text)
language plpgsql stable security definer set search_path = '' as $$
begin
  if not private.is_active_member() then raise exception 'forbidden'; end if;
  if char_length(btrim(p_query)) < 3 then return; end if;
  if not private.check_rate_limit('search:' || auth.uid(), 30, 60) then raise exception 'rate_limited'; end if;
  return query select p.id, p.username, p.display_name, p.avatar_path from public.profiles p
    where p.status = 'active' and not p.ban_permanent and (p.banned_until is null or p.banned_until <= now())
      and p.id <> auth.uid() and p.username like lower(btrim(p_query)) || '%'
    order by p.username limit least(p_limit, 20);
end $$;

create or replace function public.get_members(p_ids uuid[])
returns table (id uuid, username text, display_name text, avatar_path text)
language plpgsql stable security definer set search_path = '' as $$
begin
  if not private.is_active_member() then raise exception 'forbidden'; end if;
  return query select p.id, p.username, p.display_name, p.avatar_path from public.profiles p
    where p.id = any (p_ids[1:100]) and p.status = 'active';
end $$;

-- Replaces this account's published public key material. Private keys never leave the device.
-- p_identity: {registration_id, identity_key, signed_prekey_id, signed_prekey, signed_prekey_signature,
--              kyber_prekey_id, kyber_prekey, kyber_prekey_signature}   (all binary values base64)
-- p_one_time: [{kind:'ec'|'kyber', key_id, public_key, signature?}]
create or replace function public.publish_prekeys(p_identity jsonb, p_one_time jsonb default '[]')
returns void language plpgsql security definer set search_path = '' as $$
declare uid uuid := auth.uid(); o jsonb;
begin
  if not private.is_active_member() then raise exception 'forbidden'; end if;
  if not private.check_rate_limit('keys:' || uid, 20, 3600) then raise exception 'rate_limited'; end if;
  insert into public.identity_keys (user_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
      signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature, updated_at)
  values (uid, (p_identity->>'registration_id')::int, decode(p_identity->>'identity_key','base64'),
      (p_identity->>'signed_prekey_id')::int, decode(p_identity->>'signed_prekey','base64'),
      decode(p_identity->>'signed_prekey_signature','base64'), (p_identity->>'kyber_prekey_id')::int,
      decode(p_identity->>'kyber_prekey','base64'), decode(p_identity->>'kyber_prekey_signature','base64'), now())
  on conflict (user_id) do update set registration_id = excluded.registration_id, identity_key = excluded.identity_key,
      signed_prekey_id = excluded.signed_prekey_id, signed_prekey = excluded.signed_prekey,
      signed_prekey_signature = excluded.signed_prekey_signature, kyber_prekey_id = excluded.kyber_prekey_id,
      kyber_prekey = excluded.kyber_prekey, kyber_prekey_signature = excluded.kyber_prekey_signature, updated_at = now();
  if jsonb_array_length(p_one_time) > 200 then raise exception 'too_many_prekeys'; end if;
  for o in select * from jsonb_array_elements(p_one_time) loop
    insert into public.one_time_prekeys (user_id, kind, key_id, public_key, signature)
    values (uid, o->>'kind', (o->>'key_id')::int, decode(o->>'public_key','base64'), decode(o->>'signature','base64'))
    on conflict (user_id, kind, key_id) do nothing;
  end loop;
end $$;

-- Atomically hands out (and consumes) one one-time EC + one Kyber prekey for the target.
create or replace function public.fetch_prekey_bundle(p_target uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare k public.identity_keys; ec public.one_time_prekeys; ky public.one_time_prekeys;
begin
  if not private.is_active_member() or not private.is_active_member(p_target) then raise exception 'forbidden'; end if;
  if private.is_blocked(p_target, auth.uid()) then raise exception 'forbidden'; end if;
  if not private.check_rate_limit('bundle:' || auth.uid(), 60, 60) then raise exception 'rate_limited'; end if;
  select * into k from public.identity_keys where user_id = p_target;
  if not found then raise exception 'no_keys'; end if;
  delete from public.one_time_prekeys where id = (select id from public.one_time_prekeys
    where user_id = p_target and kind = 'ec' order by id for update skip locked limit 1) returning * into ec;
  delete from public.one_time_prekeys where id = (select id from public.one_time_prekeys
    where user_id = p_target and kind = 'kyber' order by id for update skip locked limit 1) returning * into ky;
  return jsonb_build_object(
    'registration_id', k.registration_id, 'device_id', k.device_id,
    'identity_key', encode(k.identity_key,'base64'),
    'signed_prekey_id', k.signed_prekey_id, 'signed_prekey', encode(k.signed_prekey,'base64'),
    'signed_prekey_signature', encode(k.signed_prekey_signature,'base64'),
    'prekey_id', ec.key_id, 'prekey', encode(ec.public_key,'base64'),
    'kyber_prekey_id', coalesce(ky.key_id, k.kyber_prekey_id),
    'kyber_prekey', encode(coalesce(ky.public_key, k.kyber_prekey),'base64'),
    'kyber_prekey_signature', encode(coalesce(ky.signature, k.kyber_prekey_signature),'base64'));
end $$;

-- ===== Creator-only administration (enforced here, not in the UI) =====
create or replace function private.require_creator() returns void language plpgsql
security definer set search_path = '' as $$
begin if not private.is_creator() then raise exception 'forbidden'; end if; end $$;

create or replace function public.creator_create_invite(p_expires_in interval default interval '7 days',
  p_max_uses int default 1, p_auto_approve boolean default false) returns public.invite_codes
language plpgsql security definer set search_path = '' as $$
declare r public.invite_codes;
begin
  perform private.require_creator();
  insert into public.invite_codes (code, created_by, expires_at, max_uses, auto_approve)
  values (private.gen_invite_code(), auth.uid(), case when p_expires_in is null then null else now() + p_expires_in end,
          p_max_uses, p_auto_approve) returning * into r;
  insert into public.moderation_log (actor_id, action, detail) values (auth.uid(), 'invite_create', jsonb_build_object('invite', r.id));
  return r;
end $$;

create or replace function public.creator_revoke_invite(p_invite uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_creator();
  update public.invite_codes set revoked_at = coalesce(revoked_at, now()) where id = p_invite;
  insert into public.moderation_log (actor_id, action, detail) values (auth.uid(), 'invite_revoke', jsonb_build_object('invite', p_invite));
end $$;

create or replace function public.creator_decide_join(p_request uuid, p_approve boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare r public.join_requests;
begin
  perform private.require_creator();
  update public.join_requests set status = case when p_approve then 'approved' else 'declined' end::public.request_status,
    decided_at = now(), decided_by = auth.uid() where id = p_request and status = 'pending' returning * into r;
  if not found then raise exception 'not_found'; end if;
  update public.profiles set status = case when p_approve then 'active' else 'declined' end::public.member_status where id = r.user_id;
  insert into public.moderation_log (actor_id, target_id, action) values (auth.uid(), r.user_id, case when p_approve then 'join_approve' else 'join_decline' end);
end $$;

-- p_mode: 'temporary' (needs p_duration) | 'permanent' (needs p_confirm = true) | 'lift'
create or replace function public.creator_set_ban(p_user uuid, p_mode text, p_duration interval default null,
  p_reason text default null, p_confirm boolean default false) returns void
language plpgsql security definer set search_path = '' as $$
declare until_ts timestamptz;
begin
  perform private.require_creator();
  if p_user = auth.uid() or exists (select 1 from public.profiles where id = p_user and role = 'creator') then
    raise exception 'cannot_target_creator'; end if;
  if p_mode = 'temporary' then
    if p_duration is null or p_duration <= interval '0' then raise exception 'duration_required'; end if;
    until_ts := now() + p_duration;
    update public.profiles set banned_until = until_ts, ban_permanent = false, ban_reason = p_reason where id = p_user;
  elsif p_mode = 'permanent' then
    if not p_confirm then raise exception 'confirmation_required'; end if;
    until_ts := now() + interval '100 years';
    update public.profiles set ban_permanent = true, banned_until = null, ban_reason = p_reason where id = p_user;
  elsif p_mode = 'lift' then
    update public.profiles set ban_permanent = false, banned_until = null, ban_reason = null where id = p_user;
    update auth.users set banned_until = null where id = p_user;
  else raise exception 'bad_mode'; end if;
  if p_mode <> 'lift' then
    update auth.users set banned_until = until_ts where id = p_user;   -- blocks sign-in + token refresh at the Auth layer
    delete from auth.sessions where user_id = p_user;                  -- kills existing sessions
  end if;
  insert into public.moderation_log (actor_id, target_id, action, detail)
  values (auth.uid(), p_user, 'ban_' || p_mode, jsonb_build_object('until', until_ts, 'reason', p_reason));
end $$;

create or replace function public.creator_stats() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_creator();
  return jsonb_build_object(
    'total_members',    (select count(*) from public.profiles where status = 'active'),
    'pending_requests', (select count(*) from public.join_requests where status = 'pending'),
    'banned_members',   (select count(*) from public.profiles where ban_permanent or banned_until > now()),
    'active_invites',   (select count(*) from public.invite_codes where revoked_at is null
                          and (expires_at is null or expires_at > now()) and (max_uses is null or uses < max_uses)));
  -- "online" comes from the Realtime presence channel, not the database.
end $$;

-- Expose the new RPCs to signed-in users only (each re-checks authorization internally).
revoke execute on all functions in schema public from public, anon;
grant execute on function public.my_status(), public.search_members(text,int), public.get_members(uuid[]),
  public.publish_prekeys(jsonb,jsonb), public.fetch_prekey_bundle(uuid), public.creator_create_invite(interval,int,boolean),
  public.creator_revoke_invite(uuid), public.creator_decide_join(uuid,boolean),
  public.creator_set_ban(uuid,text,interval,text,boolean), public.creator_stats() to authenticated;
grant execute on function public.invite_status(text), public.claim_invite(text), public.release_invite(uuid),
  public.finalize_registration(uuid,text,uuid,text,boolean), public.rl_check(text,int,int) to service_role;
