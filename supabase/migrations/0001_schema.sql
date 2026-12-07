-- LockChat 0001: schema. Run via `supabase db push`.
-- The server only ever stores ciphertext + routing metadata. No plaintext, no private keys.

create extension if not exists pgcrypto with schema extensions;
create extension if not exists pg_net   with schema extensions;
create extension if not exists pg_cron  with schema pg_catalog;

create schema if not exists private;
revoke all on schema private from public;
grant usage on schema private to authenticated, service_role;

create type public.member_role   as enum ('member', 'creator');
create type public.member_status as enum ('pending', 'active', 'declined');
create type public.request_status as enum ('pending', 'approved', 'declined');
create type public.scheduled_status as enum ('pending', 'sent', 'cancelled', 'failed');

-- Tunables (retention etc.). Not readable by clients (RLS on, no policies).
create table public.app_config (key text primary key, value text not null);
insert into public.app_config(key, value) values
  ('retention_hours', '48'),
  ('audit_retention_days', '30'),
  ('max_schedule_days', '30');

create table public.profiles (
  id            uuid primary key references auth.users(id) on delete cascade,
  username      text not null unique check (username = lower(username) and username ~ '^[a-z0-9_.]{3,24}$'),
  display_name  text not null default '' check (char_length(display_name) <= 48),
  avatar_path   text,
  role          public.member_role   not null default 'member',
  status        public.member_status not null default 'pending',
  banned_until  timestamptz,
  ban_permanent boolean not null default false,
  ban_reason    text,
  last_seen_at  timestamptz,
  created_at    timestamptz not null default now()
);
-- Exactly one creator can ever exist.
create unique index profiles_single_creator on public.profiles ((true)) where role = 'creator';

create table public.invite_codes (
  id           uuid primary key default gen_random_uuid(),
  code         text not null unique,
  created_by   uuid not null references public.profiles(id),
  expires_at   timestamptz,
  max_uses     int check (max_uses is null or max_uses > 0),
  uses         int not null default 0,
  auto_approve boolean not null default false,
  revoked_at   timestamptz,
  created_at   timestamptz not null default now()
);

create table public.join_requests (
  id         uuid primary key default gen_random_uuid(),
  user_id    uuid not null unique references public.profiles(id) on delete cascade,
  invite_id  uuid references public.invite_codes(id) on delete set null,
  message    text check (char_length(message) <= 280),
  status     public.request_status not null default 'pending',
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  decided_by uuid references public.profiles(id)
);

create table public.moderation_log (
  id         bigserial primary key,
  actor_id   uuid not null references public.profiles(id),
  target_id  uuid,
  action     text not null,
  detail     jsonb not null default '{}',
  created_at timestamptz not null default now()
);

create table public.rate_limits (
  key text primary key, window_start timestamptz not null, count int not null
);

-- Signal protocol public key material (one device per account in this phase).
create table public.identity_keys (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  registration_id int not null,
  device_id int not null default 1,
  identity_key bytea not null,
  signed_prekey_id int not null,
  signed_prekey bytea not null,
  signed_prekey_signature bytea not null,
  kyber_prekey_id int not null,            -- last-resort Kyber prekey
  kyber_prekey bytea not null,
  kyber_prekey_signature bytea not null,
  updated_at timestamptz not null default now()
);
create table public.one_time_prekeys (
  id bigserial primary key,
  user_id uuid not null references public.profiles(id) on delete cascade,
  kind text not null check (kind in ('ec', 'kyber')),
  key_id int not null,
  public_key bytea not null,
  signature bytea,                          -- required for kyber
  unique (user_id, kind, key_id)
);

create table public.media_objects (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references public.profiles(id) on delete cascade,
  storage_path text generated always as (owner_id::text || '/' || id::text) stored unique,
  size_bytes bigint not null check (size_bytes > 0),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '48 hours'
);

create table public.messages (
  id uuid primary key default gen_random_uuid(),
  sender_id    uuid not null references public.profiles(id) on delete cascade,
  recipient_id uuid not null references public.profiles(id) on delete cascade,
  client_msg_id uuid not null,
  envelope_type smallint not null check (envelope_type in (2, 3)), -- 2 SignalMessage, 3 PreKeySignalMessage
  ciphertext bytea not null check (octet_length(ciphertext) <= 262144),
  media_object_id uuid references public.media_objects(id) on delete set null,
  created_at   timestamptz not null default now(),
  delivered_at timestamptz,
  read_at      timestamptz,
  unique (sender_id, client_msg_id),
  check (sender_id <> recipient_id)
);
create index messages_recipient_idx on public.messages (recipient_id, created_at);
create index messages_created_idx   on public.messages (created_at);

create table public.scheduled_messages (
  id uuid primary key default gen_random_uuid(),
  sender_id    uuid not null references public.profiles(id) on delete cascade,
  recipient_id uuid not null references public.profiles(id) on delete cascade,
  client_msg_id uuid not null,
  envelope_type smallint not null check (envelope_type in (2, 3)),
  ciphertext bytea check (octet_length(ciphertext) <= 262144),    -- nulled once sent/cancelled
  media_object_id uuid references public.media_objects(id) on delete set null,
  send_at timestamptz not null,
  tz text,                                                          -- display only; send_at is UTC
  status public.scheduled_status not null default 'pending',
  failure_reason text,
  created_at timestamptz not null default now(),
  sent_at timestamptz,
  unique (sender_id, client_msg_id)
);
create index scheduled_due_idx on public.scheduled_messages (send_at) where status = 'pending';

create table public.push_tokens (
  token text primary key,
  user_id uuid not null references public.profiles(id) on delete cascade,
  platform text not null default 'android',
  updated_at timestamptz not null default now()
);

create table public.blocks (
  blocker_id uuid not null references public.profiles(id) on delete cascade,
  blocked_id uuid not null references public.profiles(id) on delete cascade,
  primary key (blocker_id, blocked_id)
);
