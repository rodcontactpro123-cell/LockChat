# Security review (Phase 4 foundation)
Status: **F** fixed in code (migration 0005 / client), **M** mitigated, **O** open, **C** requires your configuration, **A** accepted trade-off. Nothing here has been executed against a live system (see VERIFICATION_REPORT.md).

## Backend / RLS
| # | Finding | Status |
|---|---|---|
| 1 | Clients could insert `delivered_at`, `read_at`, `created_at`, media `expires_at` (forging receipts, dodging/abusing retention) because INSERT was table-wide | **F** column-level INSERT grants (0005); pgTAP tests |
| 2 | Recipient could reset receipts to NULL | **F** monotonic, server-clocked trigger |
| 3 | One caller could drain a target's one-time prekeys | **M** per-pair rate limit (10/h); last-resort Kyber key still allows sessions |
| 4 | Cleanup silently skipped media deletion if Vault secrets missing | **F** `creator_ops_status()` exposes it; **C** you must create the secrets |
| 5 | Webhook secret compared with `!==` | **F** constant-time compare |
| 6 | Rate limit keyed on the first `x-forwarded-for` entry (client-controlled) | **F** uses `cf-connecting-ip` / last entry + global caps |
| 7 | Public sign-up must be off in the HOSTED project (config.toml only affects local) | **C** Auth settings; `tools/smoke_test.sh` step 6 checks it |
| 8 | JWT lifetime setting is hosted-dashboard config (config.toml only local) | **C** set ~15 min |
| 9 | Realtime must have *Authorization* enabled for the presence policy to apply | **C** |
| 10 | `creator_set_ban` deletes `auth.sessions` / sets `auth.users.banned_until`; privilege to do so from a definer function is unverified on hosted Supabase | **O** pgTAP test covers it locally; verify on hosted |
| 11 | Any active member can look up (≥3 chars, rate-limited) and message any other active member: spam/enumeration | **O** design decision; consider contact approval or per-invite groups |
| 12 | RLS helper is evaluated per row; policies don't wrap `auth.uid()` in `(select …)` | **O** performance only, optimise after measuring |
| 13 | Invite codes are stored in plaintext so the creator can view/copy them (spec); 59-bit codes + rate limits | **A** |
| 14 | `claim_invite` increments before account creation; a crash between leaks one use | **A** minor |

## Authorization / bans / sessions
* Creator-only RPCs call `require_creator()`; role/status/ban columns have no UPDATE grant; one creator enforced by unique index. Banned/suspended users fail `is_active_member()` on every query immediately, are blocked at the Auth layer and have sessions deleted. **O**: access token stays valid until expiry but RLS denies all data.
* UI hiding of the Creator tab is cosmetic; enforcement is server-side only.

## Cryptography & keys
* Signal Protocol via libsignal; no custom crypto. Private keys: identity key pair, prekeys and sessions live only in the Keystore-sealed local DB (AES-256-GCM, AAD-bound per row, StrongBox when available). `CryptoTest.uploadContainsNoPrivateKeyMaterial` asserts that nothing private is in the upload; `relay.send` only accepts ciphertext bytes and `MessengerCoreTest` asserts the server row contains no plaintext.
* **O** Trust on first use: no safety-number/QR verification UI yet, so a malicious server could swap keys at first contact.
* **O** Local DB row *ids* (peer id, timestamp, client id) are plaintext in SQLite (values are sealed). A disk extraction reveals who chatted with whom and when. Fix: HMAC the ids with a Keystore-derived key.
* **O** No app lock / biometric gate; no `FLAG_SECURE`; signed prekey is never rotated.
* **A** The Keystore protects data at rest, not against malware running as the app on an unlocked/rooted device.
* Cloud backup and device transfer are disabled (`allowBackup=false` + extraction rules).

## Push
* `push-notify` sends a data-only FCM message `{t:"wake"}`: no content, no sender, no title. **O** The FCM *client* isn't built, so there are no notifications yet; when added, the app must build notification text locally after decrypting, honour a "hide previews" setting, and default to a generic text.

## 48-hour cleanup
* Rolling hourly delete at 48 h (stricter than every 48 h). Undelivered messages older than 48 h are deleted: recipients offline longer **lose** them. Pending scheduled messages are exempt. Supabase backups may retain deleted rows (no "unrecoverable" claim is made). Media deletion depends on the Edge Function + Vault secrets (see #4).
