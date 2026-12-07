# LockChat — Architecture (Phase 1)

## 1. Components
| Layer | Choice | Role |
|---|---|---|
| Android app | Kotlin, Compose, modules `:app`, `:core:crypto`, `:core:data` | UI, **all** encryption/decryption, local encrypted store |
| Auth | Supabase Auth (email+password, synthetic email `username@<domain>`) | Sessions; public sign-up **disabled** |
| Data | Supabase Postgres + RLS | Ciphertext relay, membership, invites, bans, scheduling |
| Realtime | Postgres Changes (inbox, receipts) + private Presence channel `presence:members` | Delivery events, online status |
| Media | Supabase Storage, private bucket `media` | Client-side-encrypted blobs only |
| Server logic | Edge Functions: `register`, `push-notify`, `cleanup-storage`; `pg_cron` jobs | Invite redemption, FCM wake-ups, retention |
| Push | FCM, data-only wake-up, **no content** | App wakes → pulls → decrypts locally |

## 2. Trust model
* Server learns: who messaged whom, when, ciphertext size, delivery/read times, IP addresses (via Supabase infrastructure), push tokens.
* Server never learns: message text, media content/keys, private keys, local history.
* Not hidden by Signal Protocol: metadata. "Minimal metadata" here means *short retention*, not *no metadata*. We do not use sealed sender in Phase 1.
* First contact is trust-on-first-use. A malicious/compromised server could substitute a peer's public keys at first contact; safety-number comparison (libsignal `Fingerprint`) is the mitigation and **must** be surfaced in UI (Phase 3).
* A compromised creator account can approve/ban members but cannot read messages. A compromised Supabase service-role key could create accounts and alter metadata, still not decrypt.

## 3. E2EE design
* Protocol: Signal (PQXDH key agreement with Kyber prekeys + Double Ratchet) via libsignal. No custom crypto.
* Keys: identity key pair, signed EC prekey, last-resort Kyber prekey, 100 one-time EC + 100 one-time Kyber prekeys. Only **public** parts go to `identity_keys` / `one_time_prekeys` (via `publish_prekeys`). `fetch_prekey_bundle` hands out and consumes one-time keys atomically.
* At rest on device: every libsignal record is AES-256-GCM sealed with a non-exportable Android Keystore key, AAD-bound to its row (`EncryptedKv`).
* Wire: `messages.ciphertext` + `envelope_type` (2 normal, 3 pre-key). Media: random per-file AES-256-GCM key sent *inside* the encrypted message; blob uploaded to Storage under an opaque path.
* Single device per account in this phase. Multi-device needs per-device envelopes (schema has `device_id` reserved).
* Groups: libsignal SenderKey store is implemented; the group protocol/schema is a later phase.

## 4. Licensing — read before shipping
`org.signal:libsignal-android` is **AGPL-3.0**. If LockChat is distributed (APK to other people) it must be licensed AGPL-3.0-compatible and you must offer users the complete corresponding source. Signal also states that use outside Signal is unsupported and APIs change without notice. Options: (a) accept AGPL and publish LockChat's source (simplest, what this scaffold assumes); (b) obtain a commercial license from Signal (not something they advertise); (c) different protocol library — rejected because the requirement is Signal Protocol. Other dependencies: supabase-kt MIT, Ktor Apache-2.0, Compose/AndroidX Apache-2.0. Emoji assets (Apple) are a separate licensing question you have said is covered; I have not verified it.

## 5. Authorization (all server-enforced)
* Every policy and RPC starts from `private.is_active_member()` = profile `active`, not permanently banned, and `banned_until` not in the future. Evaluated per query, so a ban applies immediately even while a JWT is still valid.
* Ban also sets `auth.users.banned_until` (blocks sign-in/refresh) and deletes `auth.sessions`. Access tokens are 15 min.
* `role`, `status`, ban columns have **no UPDATE grant** to clients; only SECURITY DEFINER `creator_*` RPCs change them, and each calls `require_creator()`. A partial unique index guarantees one creator.
* Creator bootstrap: run `supabase/seed_creator.sql` once (creates the single creator profile for an auth user you add in the dashboard). Everything else goes through the invite flow.
* Rate limits (DB-backed, fixed window): invite verify 10/15 min/IP, register 8/h/IP, messages 120/min/user, bundle fetch 60/min, member search 30/min, key publish 20/h, scheduling 60/h.
* Invite codes: 12 chars from a 31-symbol alphabet ≈ 59 bits, CSPRNG. Distinct error states (invalid/expired/revoked/used) are returned as the spec requires; this is an oracle, which is why codes are long and verification is rate limited.

## 6. Scheduled messages
Client encrypts at *schedule time* (the server must never hold plaintext) and stores ciphertext in `scheduled_messages`. `pg_cron` runs every minute: `dispatch_scheduled()` locks due rows with `FOR UPDATE SKIP LOCKED`, inserts into `messages` (`ON CONFLICT (sender_id, client_msg_id) DO NOTHING`), marks `sent`, nulls the ciphertext. Edit = client re-encrypts and replaces; cancel = delete/`cancelled`. Time zones: `send_at` is UTC; `tz` is display only. Dispatch granularity ≈ 1 minute.
Known trade-off: encrypting early advances the Double Ratchet, so a scheduled message sent after later ones arrives out-of-order; libsignal tolerates a bounded number of skipped messages. A cancelled message leaves one skipped slot. Scheduling horizon capped at 30 days.

## 7. Retention (the "48-hour" policy, precisely)
| Data | Where | Policy |
|---|---|---|
| Message plaintext | Never on server | n/a |
| Ciphertext | `messages.ciphertext` | Purged at delivery ack; hard-deleted at 48 h regardless |
| Message row (ids, timestamps, receipts) | `messages` | Deleted 48 h after creation (rolling, hourly job — stricter than a 48-hour batch) |
| Encrypted media | Storage + `media_objects` | Deleted at 48 h by `cleanup-storage` |
| Scheduled ciphertext | `scheduled_messages` | Kept until send time (deliberate exception), then nulled; row deleted 48 h after |
| Audit log | `moderation_log` | 30 days |
| Rate-limit counters | `rate_limits` | 1 day |
| Account/profile/invite/join-request data | Postgres | Kept until account deletion (needed for membership) |
| Local history | Devices | Never touched by the server |
Consequences: a recipient offline for >48 h **loses** queued messages; a sender offline >48 h may never see final receipts (the sender app should persist statuses locally as they arrive). Supabase backups/WAL may retain deleted rows for the plan's backup window — we cannot claim "unrecoverable".

## 8. Implemented vs. needs configuration vs. not done
**Written (not executed in the authoring sandbox — no network, no Postgres, no Android SDK):**
SQL migrations 0001–0004 (schema, RLS, grants, storage + realtime authorization, RPCs, cron); edge functions; Gradle project + GitHub Actions workflow; `:core:crypto` (Keystore-sealed libsignal store, key generation, session setup, encrypt/decrypt); `:core:data` (auth/invite client, key publish/fetch, send, realtime inbox, receipts); minimal app shell.

**Needs your configuration:** a Supabase project; `supabase db push`; deploy the 3 functions; set secrets `EDGE_WEBHOOK_SECRET`, `FCM_SERVICE_ACCOUNT_JSON`, `SYNTHETIC_EMAIL_DOMAIN`; create the two Vault secrets from 0004; Realtime *Authorization* (private channels) enabled; GitHub secrets `SUPABASE_URL`, `SUPABASE_ANON_KEY`; a Firebase project (+ `google-services.json`, only needed when the FCM client lands); a Supabase plan whose Storage file-size limit fits 4K originals (free tier = 50 MB).

**Not implemented yet:** every screen and the official logo/brand assets (Phase 2–3); FCM client service; TUS resumable upload client; media encryption/transcode pipeline; emoji rendering pipeline; stickers; WebRTC calls + TURN server (needs infrastructure; STUN-only fails on many networks); safety-number UI; group chats; multi-device; automated tests; Arabic/French strings; Firebase/Play signing.

## 9. Known risks in this drop
1. **libsignal Java signatures** (`saveIdentity` return type, `markKyberPreKeyUsed`, `PreKeyBundle` ctor, any new PQ-ratchet parameters) are the most likely first CI failures; all confined to `:core:crypto`.
2. Versions marked VERIFY in `libs.versions.toml` (AGP, Kotlin, Ktor) were not checked against a resolver. supabase-kt 3.9.0 is the latest stable 3.x; a 4.0 alpha under the new `io.supabase` group exists — do not mix them.
3. Synthetic emails: Supabase Auth may reject undeliverable domains. Set `SYNTHETIC_EMAIL_DOMAIN` to a domain you own if `.invalid` is refused. Consequence: no password recovery.
4. `postgres_changes` is simple but is not the highest-throughput Realtime path; fine for this scale, revisit with Broadcast-from-DB if needed.
5. Delivery/read receipts are server-visible metadata. "Seen" and "Read" in the spec are modelled as one event (`read_at`); tell me if you want them distinct.
