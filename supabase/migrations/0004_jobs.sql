-- LockChat 0004: scheduled-message dispatch, retention cleanup, push webhook plumbing, pg_cron jobs.
-- MANUAL STEP (once, in the SQL editor — secrets must not live in migrations):
--   select vault.create_secret('https://<project-ref>.supabase.co/functions/v1', 'edge_base_url');
--   select vault.create_secret('<long random string>', 'edge_webhook_secret');   -- same value as EDGE_WEBHOOK_SECRET

create or replace function private.invoke_edge(fn text, payload jsonb default '{}')
returns void language plpgsql security definer set search_path = '' as $$
declare base text; sec text;
begin
  select decrypted_secret into base from vault.decrypted_secrets where name = 'edge_base_url';
  select decrypted_secret into sec  from vault.decrypted_secrets where name = 'edge_webhook_secret';
  if base is null or sec is null then return; end if;     -- not configured yet: do nothing
  perform net.http_post(url := base || '/' || fn,
    headers := jsonb_build_object('Content-Type', 'application/json', 'x-webhook-secret', sec), body := payload);
end $$;

-- Push wake-up carries NO message content: only "recipient X has something waiting".
create or replace function private.notify_new_message() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  begin perform private.invoke_edge('push-notify', jsonb_build_object('recipient_id', new.recipient_id));
  exception when others then null; end;                    -- push failure must never block message insert
  return new;
end $$;
create trigger messages_push after insert on public.messages
  for each row execute function private.notify_new_message();

-- Moves due ciphertext from the scheduled queue into the delivery queue. Safe to run concurrently:
-- FOR UPDATE SKIP LOCKED + status transition in the same transaction + UNIQUE(sender_id, client_msg_id).
create or replace function private.dispatch_scheduled() returns int
language plpgsql security definer set search_path = '' as $$
declare r public.scheduled_messages; n int := 0;
begin
  for r in select * from public.scheduled_messages where status = 'pending' and send_at <= now()
           order by send_at limit 500 for update skip locked
  loop
    begin
      if not (private.is_active_member(r.sender_id) and private.is_active_member(r.recipient_id))
         or private.is_blocked(r.recipient_id, r.sender_id) then
        update public.scheduled_messages set status = 'failed', failure_reason = 'not_permitted', ciphertext = null where id = r.id;
      else
        insert into public.messages (sender_id, recipient_id, client_msg_id, envelope_type, ciphertext, media_object_id)
        values (r.sender_id, r.recipient_id, r.client_msg_id, r.envelope_type, r.ciphertext, r.media_object_id)
        on conflict (sender_id, client_msg_id) do nothing;
        update public.scheduled_messages set status = 'sent', sent_at = now(), ciphertext = null where id = r.id;
        n := n + 1;
      end if;
    exception when others then
      update public.scheduled_messages set status = 'failed', failure_reason = left(sqlerrm, 200), ciphertext = null where id = r.id;
    end;
  end loop;
  return n;
end $$;

-- Rolling retention: runs hourly, deletes anything older than retention_hours (default 48).
create or replace function private.cleanup_expired() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare ttl interval := make_interval(hours => private.cfg_int('retention_hours'));
        m int; s int; l int; a int;
begin
  delete from public.messages where created_at < now() - ttl;                       get diagnostics m = row_count;
  -- Pending scheduled messages are the one deliberate exception: they must wait for their send time.
  delete from public.scheduled_messages where status <> 'pending' and coalesce(sent_at, created_at) < now() - ttl; get diagnostics s = row_count;
  delete from public.rate_limits where window_start < now() - interval '1 day';
  delete from public.moderation_log where created_at < now() - make_interval(days => private.cfg_int('audit_retention_days')); get diagnostics l = row_count;
  -- expired temp bans are normalised (is_active_member already ignores them)
  update public.profiles set banned_until = null, ban_reason = null where banned_until <= now() and not ban_permanent;
  -- Storage objects are removed by the cleanup-storage edge function (SQL cannot delete files from the object store).
  perform private.invoke_edge('cleanup-storage');
  return jsonb_build_object('messages', m, 'scheduled', s, 'audit', l);
end $$;

select cron.schedule('lockchat-dispatch-scheduled', '* * * * *', $$select private.dispatch_scheduled()$$);
select cron.schedule('lockchat-cleanup', '7 * * * *', $$select private.cleanup_expired()$$);
