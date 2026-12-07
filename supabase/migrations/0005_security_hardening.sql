-- LockChat 0005: fixes found in the Phase-4 security review (see docs/SECURITY_REVIEW.md).

-- [S1] Clients could insert rows with server-controlled columns (delivered_at/read_at set up front, created_at back/forward-dated
--      to dodge or abuse retention, media expires_at far in the future). INSERT is now column-restricted.
revoke insert on public.messages, public.scheduled_messages, public.media_objects from authenticated;
grant insert (sender_id, recipient_id, client_msg_id, envelope_type, ciphertext, media_object_id) on public.messages to authenticated;
grant insert (sender_id, recipient_id, client_msg_id, envelope_type, ciphertext, media_object_id, send_at, tz) on public.scheduled_messages to authenticated;
grant insert (id, owner_id, size_bytes) on public.media_objects to authenticated;

-- [S2] Receipt timestamps could be reset to NULL by the recipient. Receipts are now monotonic and server-clocked.
create or replace function private.messages_before_update() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  new.delivered_at := coalesce(old.delivered_at, case when new.delivered_at is not null or new.read_at is not null then now() end);
  new.read_at      := coalesce(old.read_at,      case when new.read_at is not null then now() end);
  if old.delivered_at is null and new.delivered_at is not null then new.ciphertext := '\x'::bytea; end if;  -- purge on delivery
  if old.delivered_at is not null then new.ciphertext := old.ciphertext; end if;
  return new;
end $$;

-- [S3] One caller could drain one target's one-time prekeys; add a per-pair limit (an established session needs only one fetch).
create or replace function public.fetch_prekey_bundle(p_target uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare k public.identity_keys; ec public.one_time_prekeys; ky public.one_time_prekeys;
begin
  if not private.is_active_member() or not private.is_active_member(p_target) then raise exception 'forbidden'; end if;
  if private.is_blocked(p_target, auth.uid()) then raise exception 'forbidden'; end if;
  if not private.check_rate_limit('bundle:' || auth.uid(), 60, 60) then raise exception 'rate_limited'; end if;
  if not private.check_rate_limit('bundle:' || auth.uid() || ':' || p_target, 10, 3600) then raise exception 'rate_limited'; end if;
  select * into k from public.identity_keys where user_id = p_target;
  if not found then raise exception 'no_keys'; end if;
  delete from public.one_time_prekeys where id = (select id from public.one_time_prekeys
    where user_id = p_target and kind = 'ec' order by id for update skip locked limit 1) returning * into ec;
  delete from public.one_time_prekeys where id = (select id from public.one_time_prekeys
    where user_id = p_target and kind = 'kyber' order by id for update skip locked limit 1) returning * into ky;
  return jsonb_build_object(
    'registration_id', k.registration_id, 'device_id', k.device_id, 'identity_key', encode(k.identity_key,'base64'),
    'signed_prekey_id', k.signed_prekey_id, 'signed_prekey', encode(k.signed_prekey,'base64'),
    'signed_prekey_signature', encode(k.signed_prekey_signature,'base64'),
    'prekey_id', ec.key_id, 'prekey', encode(ec.public_key,'base64'),
    'kyber_prekey_id', coalesce(ky.key_id, k.kyber_prekey_id),
    'kyber_prekey', encode(coalesce(ky.public_key, k.kyber_prekey),'base64'),
    'kyber_prekey_signature', encode(coalesce(ky.signature, k.kyber_prekey_signature),'base64'));
end $$;

-- [S4] Top-up of one-time prekeys without rotating the signed prekey.
create or replace function public.publish_one_time_prekeys(p_one_time jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare uid uuid := auth.uid(); o jsonb;
begin
  if not private.is_active_member() then raise exception 'forbidden'; end if;
  if not private.check_rate_limit('keys:' || uid, 20, 3600) then raise exception 'rate_limited'; end if;
  if jsonb_array_length(p_one_time) > 200 then raise exception 'too_many_prekeys'; end if;
  for o in select * from jsonb_array_elements(p_one_time) loop
    insert into public.one_time_prekeys (user_id, kind, key_id, public_key, signature)
    values (uid, o->>'kind', (o->>'key_id')::int, decode(o->>'public_key','base64'), decode(o->>'signature','base64'))
    on conflict (user_id, kind, key_id) do nothing;
  end loop;
end $$;

-- [S5] Cleanup used to fail SILENTLY if the Vault secrets were missing (media never deleted). Make that visible to the creator.
create or replace function public.creator_ops_status() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_creator();
  return jsonb_build_object(
    'edge_configured', exists (select 1 from vault.decrypted_secrets where name = 'edge_base_url')
                   and exists (select 1 from vault.decrypted_secrets where name = 'edge_webhook_secret'),
    'expired_media_rows_not_cleaned', (select count(*) from public.media_objects where expires_at < now() - interval '3 hours'),
    'overdue_scheduled', (select count(*) from public.scheduled_messages where status = 'pending' and send_at < now() - interval '5 minutes'),
    'oldest_message_age_hours', (select coalesce(extract(epoch from now() - min(created_at)) / 3600, 0) from public.messages));
end $$;

revoke execute on function public.publish_one_time_prekeys(jsonb), public.creator_ops_status() from public, anon;
grant execute on function public.publish_one_time_prekeys(jsonb), public.creator_ops_status() to authenticated;
revoke execute on function public.fetch_prekey_bundle(uuid) from public, anon;
grant execute on function public.fetch_prekey_bundle(uuid) to authenticated;
