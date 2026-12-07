-- pgTAP security tests. Run with: supabase test db   (after `supabase db reset` applied migrations 0001-0005)
begin;
select plan(37);

-- fixtures ------------------------------------------------------------------------------------------
insert into auth.users (id, email) values
  ('c0000000-0000-0000-0000-000000000001', 'boss@t'), ('a0000000-0000-0000-0000-000000000001', 'alice@t'),
  ('b0000000-0000-0000-0000-000000000001', 'bob@t'),  ('d0000000-0000-0000-0000-000000000001', 'carol@t');
insert into public.profiles (id, username, role, status) values
  ('c0000000-0000-0000-0000-000000000001', 'boss',  'creator', 'active'),
  ('a0000000-0000-0000-0000-000000000001', 'alice', 'member',  'active'),
  ('b0000000-0000-0000-0000-000000000001', 'bob',   'member',  'active'),
  ('d0000000-0000-0000-0000-000000000001', 'carol', 'member',  'pending');

create function pg_temp.act_as(uid uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', uid::text, true);
  perform set_config('request.jwt.claims', json_build_object('sub', uid, 'role', 'authenticated')::text, true);
  set local role authenticated;
end $$;

-- 1. privilege escalation -----------------------------------------------------------------------------
select pg_temp.act_as('d0000000-0000-0000-0000-000000000001');
select throws_ok($$update public.profiles set status = 'active' where id = 'd0000000-0000-0000-0000-000000000001'$$, '42501', null, 'pending user cannot self-approve');
reset role;
select pg_temp.act_as('a0000000-0000-0000-0000-000000000001');
select throws_ok($$update public.profiles set role = 'creator' where id = 'a0000000-0000-0000-0000-000000000001'$$, '42501', null, 'member cannot self-promote');
select throws_ok($$select public.creator_create_invite()$$, 'P0001', 'forbidden', 'member cannot create invites');
select throws_ok($$select public.creator_set_ban('b0000000-0000-0000-0000-000000000001','permanent',null,null,true)$$, 'P0001', 'forbidden', 'member cannot ban');
select throws_ok($$select public.claim_invite('X')$$, '42501', null, 'client cannot call service-only RPCs');
reset role;

-- 2. messaging rules -----------------------------------------------------------------------------------
select pg_temp.act_as('d0000000-0000-0000-0000-000000000001');
select throws_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext) values ('d0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001',gen_random_uuid(),2,'\x01')$$,
  '42501', null, 'pending member cannot send');
reset role;

select pg_temp.act_as('a0000000-0000-0000-0000-000000000001');
select lives_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext) values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111',2,'\x010203')$$, 'active member can send');
select throws_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext) values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111',2,'\x010203')$$,
  '23505', null, 'duplicate client_msg_id rejected (idempotent retry)');
select throws_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,delivered_at) values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001',gen_random_uuid(),2,'\x01',now())$$,
  '42501', null, 'sender cannot pre-set delivered_at');
select throws_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,created_at) values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001',gen_random_uuid(),2,'\x01',now()+interval '30 days')$$,
  '42501', null, 'sender cannot forge created_at');
select throws_ok($$insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext) values ('b0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000001',gen_random_uuid(),2,'\x01')$$,
  '42501', null, 'cannot send as someone else');
reset role;

select pg_temp.act_as('d0000000-0000-0000-0000-000000000001');
select is((select count(*)::int from public.messages), 0, 'outsider sees no messages');
reset role;

select pg_temp.act_as('b0000000-0000-0000-0000-000000000001');
select is((select count(*)::int from public.messages), 1, 'recipient sees the message');
update public.messages set delivered_at = '2000-01-01';
select is((select delivered_at > now() - interval '1 minute' from public.messages), true, 'delivered_at is stamped by the SERVER clock');
select is((select octet_length(ciphertext) from public.messages), 0, 'ciphertext purged on delivery');
update public.messages set delivered_at = null;
select isnt((select delivered_at from public.messages), null, 'receipt cannot be un-set');
reset role;

-- 3. invites ---------------------------------------------------------------------------------------------
select pg_temp.act_as('c0000000-0000-0000-0000-000000000001');
select public.creator_create_invite(interval '1 day', 1, false);
select public.creator_create_invite(interval '-1 minute', 1, false);
reset role;
create function pg_temp.cur_code() returns text language sql as $f$ select code from public.invite_codes where expires_at > now() order by created_at limit 1 $f$;
create function pg_temp.cur_id() returns uuid language sql as $f$ select id from public.invite_codes where expires_at > now() order by created_at limit 1 $f$;
create function pg_temp.old_code() returns text language sql as $f$ select code from public.invite_codes where expires_at <= now() order by created_at limit 1 $f$;
select is(public.invite_status(pg_temp.cur_code()), 'valid', 'fresh invite valid');
select is(public.invite_status(pg_temp.old_code()), 'expired', 'expired invite reported as expired');
select is(public.invite_status('LOCK-NOPE-NOPE-NOPE'), 'invalid', 'unknown invite invalid');
select lives_ok($$select * from public.claim_invite(pg_temp.cur_code())$$, 'claim succeeds once');
select throws_ok($$select * from public.claim_invite(pg_temp.cur_code())$$, 'P0001', 'invite_used', 'single-use invite cannot be claimed twice');
select pg_temp.act_as('c0000000-0000-0000-0000-000000000001');
select public.creator_revoke_invite(pg_temp.cur_id());
reset role;
select is(public.invite_status(pg_temp.cur_code()), 'revoked', 'revoked invite reported as revoked');

-- 4. bans --------------------------------------------------------------------------------------------------
select pg_temp.act_as('c0000000-0000-0000-0000-000000000001');
select throws_ok($$select public.creator_set_ban('b0000000-0000-0000-0000-000000000001','permanent',null,null,false)$$, 'P0001', 'confirmation_required', 'permanent ban needs explicit confirmation');
select throws_ok($$select public.creator_set_ban('c0000000-0000-0000-0000-000000000001','temporary',interval '1 hour')$$, 'P0001', 'cannot_target_creator', 'creator cannot ban self');
select public.creator_set_ban('b0000000-0000-0000-0000-000000000001', 'temporary', interval '1 hour', 'test');
reset role;
select is(private.is_active_member('b0000000-0000-0000-0000-000000000001'), false, 'temp-banned user is not active (RLS enforced immediately)');
select isnt((select banned_until from auth.users where id = 'b0000000-0000-0000-0000-000000000001'), null, 'auth-layer ban set (blocks sign-in/refresh)');
select pg_temp.act_as('b0000000-0000-0000-0000-000000000001');
select is((select count(*)::int from public.messages), 0, 'banned user reads nothing');
reset role;
select pg_temp.act_as('c0000000-0000-0000-0000-000000000001');
select public.creator_set_ban('b0000000-0000-0000-0000-000000000001', 'lift');
reset role;
select is(private.is_active_member('b0000000-0000-0000-0000-000000000001'), true, 'ban lifted');

-- 5. prekeys -------------------------------------------------------------------------------------------------
select pg_temp.act_as('b0000000-0000-0000-0000-000000000001');
select public.publish_prekeys(jsonb_build_object('registration_id',1,'identity_key','AQID','signed_prekey_id',1,'signed_prekey','AQID','signed_prekey_signature','AQID',
  'kyber_prekey_id',2,'kyber_prekey','AQID','kyber_prekey_signature','AQID'), '[{"kind":"ec","key_id":7,"public_key":"AQID"}]');
reset role;
select pg_temp.act_as('a0000000-0000-0000-0000-000000000001');
select is((public.fetch_prekey_bundle('b0000000-0000-0000-0000-000000000001')->>'prekey_id')::int, 7, 'first fetch gets the one-time prekey');
select is(public.fetch_prekey_bundle('b0000000-0000-0000-0000-000000000001')->>'prekey', null, 'one-time prekey consumed exactly once');
reset role;

-- 6. scheduling + retention --------------------------------------------------------------------------------
select pg_temp.act_as('a0000000-0000-0000-0000-000000000001');
insert into public.scheduled_messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,send_at)
  values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','22222222-2222-2222-2222-222222222222',2,'\x0a0b',now()+interval '2 minutes');
reset role;
update public.scheduled_messages set send_at = now() - interval '1 second';
select is(private.dispatch_scheduled(), 1, 'due scheduled message dispatched');
select is(private.dispatch_scheduled(), 0, 'second run sends nothing (no duplicates)');
select is((select count(*)::int from public.messages where client_msg_id = '22222222-2222-2222-2222-222222222222'), 1, 'exactly one delivered copy');

insert into public.messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,created_at)
  values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','33333333-3333-3333-3333-333333333333',2,'\x01',now()-interval '49 hours');
insert into public.scheduled_messages(sender_id,recipient_id,client_msg_id,envelope_type,ciphertext,send_at)
  values ('a0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','44444444-4444-4444-4444-444444444444',2,'\x01',now()+interval '5 days');
select private.cleanup_expired();
select is((select count(*)::int from public.messages where client_msg_id = '33333333-3333-3333-3333-333333333333'), 0, '>48h message deleted by cleanup');
select is((select count(*)::int from public.scheduled_messages where client_msg_id = '44444444-4444-4444-4444-444444444444'), 1, 'future scheduled message survives cleanup');

-- 7. anonymous ---------------------------------------------------------------------------------------------------
set local role anon;
select throws_ok($$select * from public.messages$$, '42501', null, 'anon cannot read messages');
select throws_ok($$select * from public.invite_codes$$, '42501', null, 'anon cannot read invite codes');
reset role;

select * from finish();
rollback;
