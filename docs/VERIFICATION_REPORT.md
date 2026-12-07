# Verification report (end of Phase 4 foundation)

## 0. Scope clarification recorded
LockChat is **internet-only**. No offline messaging, Bluetooth, Wi-Fi Direct or mesh is implemented or planned. (Messages composed while the phone has no connection are held on the device as "sending" and sent when the internet returns; this is retry-over-the-internet, not offline delivery.)

## 1. Build results
**None. Nothing was compiled or run.** The environment I work in has no network, no Android SDK, no Gradle, no Postgres, no Supabase CLI and no Deno (confirmed by probing). So:
* Gradle / Kotlin compilation: **not run.** Expect compile errors, most likely in `:core:crypto` (libsignal's Java signatures), supabase-kt call signatures, and Compose imports.
* Unit tests: **written, not run.**
* Migrations / Edge Functions deploy: **not run.**
* Invitation → registration → login: **not run** (script provided).

What I *did* execute here: the logo-asset script (output inspected visually on dark and light backgrounds); bracket-balance and XML well-formedness checks on all Kotlin/resource files; `bash -n` on the scripts. That is all.

**To get real results:** push the repo to GitHub. The `CI` workflow runs: Android unit tests, `assembleDebug`, lint, a local Supabase stack with all migrations applied from scratch, the pgTAP security suite and `deno check` on the Edge Functions, and uploads logs/APK as artifacts. Send me the failing logs and I will fix them. Then run `tools/smoke_test.sh` and `tools/e2e_flow.sh` against your project.

## 2. Status by category
### Implemented and tested
* Logo cut-out and launcher-icon asset generation (script executed, result inspected).

### Implemented but UNTESTED (written, never executed)
* Backend: schema, RLS, grants, invite/ban/creator RPCs, prekey RPCs, scheduling dispatcher, cleanup, hardening (0001–0005); Edge Functions `register`, `push-notify`, `cleanup-storage`.
* Tests that exist and will run in CI: 37 pgTAP assertions (RLS, escalation, invites, bans, prekeys, scheduling idempotency, retention); 6 crypto tests (self-test, no private material in upload, session survives restart, tamper rejection, replay rejection, rollback); 10 delivery tests (end-to-end, concurrent triggers don't duplicate, save-before-ack, ack-failure recovery, crash between decrypt and save, ordering, offline send + retry with same ciphertext, lost send response, restart, undecryptable handling, unread counts).
* Android: Keystore-sealed Signal store; engine; **encryption bootstrap gate** (library self-test → local store → public-key publish + read-back verification → prekey top-up; messaging impossible until it passes; retry / sign-out / confirmed reset); **delivery core** (atomic decrypt+save, then ack; dedupe; serialised sync; outbox; receipts; Realtime used only as a trigger with re-sync on every re-subscribe, network change, app start and every 60 s); invite → signup → login flow; session gate; Chats list, New Chat search, conversation screen (text only) with real server-derived Sent/Delivered/Read.

### Partially implemented
* Push notifications: server side only (data-only wake-up). No FCM client, no notifications yet.
* 48-hour cleanup: SQL part complete; media deletion depends on Edge Function + Vault configuration.
* Scheduled messages: server queue/dispatch done; no client UI or client encryption flow.
* Media: bucket, RLS and size/expiry bookkeeping only; no upload/download client.
* Presence: authorization policy only; no client.
* Creator administration: server RPCs only; no screens.
* Key hygiene: signed prekey never rotated; no safety numbers.

### Not implemented
Attachments panel, camera/photos/files/location, media quality pipeline, scheduled-message UI, About screen with comparison table, custom emoji keyboard/rendering, stickers, audio/video calls (WebRTC + TURN), creator dashboard UI, reactions, replies, groups, multi-device, app lock, notification UI, language switcher, Terms/Privacy documents, automated UI tests.

### Requires your configuration
Supabase project; `supabase db push`; **disable public sign-ups** and set JWT expiry in the hosted Auth settings; enable Realtime Authorization; create Vault secrets `edge_base_url` / `edge_webhook_secret`; set Edge secrets (`EDGE_WEBHOOK_SECRET`, `SYNTHETIC_EMAIL_DOMAIN`, `FCM_SERVICE_ACCOUNT_JSON`); run `seed_creator.sql`; create the first invite; GitHub secrets (`SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SYNTHETIC_EMAIL_DOMAIN`, `CREATOR_CONTACT_URL`); Firebase project + `google-services.json` (FCM client phase); Supabase plan whose Storage limit fits large originals; **a licensing decision** (see LICENSING.md).

## 3. Remaining concerns (highest first)
1. Nothing has run: treat every "implemented" line above as unverified until CI is green.
2. libsignal is AGPL-3.0: closed-source distribution is not allowed (LICENSING.md).
3. Hosted-project settings (sign-ups off, Realtime authorization, Vault) are manual and critical.
4. First-contact trust (no safety numbers) and on-device metadata in plaintext row ids (SECURITY_REVIEW.md).
5. Undelivered messages older than 48 h are deleted by design.
