# LockChat (Phase 1: architecture, backend, crypto foundation)
See `docs/ARCHITECTURE.md` first (includes the AGPL licensing note and an honest implemented/not-implemented list).

## Backend
1. Create a Supabase project. Enable Realtime *Authorization* (private channels only).
2. `supabase link --project-ref <ref> && supabase db push`
3. In the SQL editor create the Vault secrets (see top of `0004_jobs.sql`).
4. `supabase secrets set EDGE_WEBHOOK_SECRET=... SYNTHETIC_EMAIL_DOMAIN=... FCM_SERVICE_ACCOUNT_JSON="$(cat sa.json)"`
5. `supabase functions deploy register push-notify cleanup-storage`
6. Create the creator account with `supabase/seed_creator.sql`.

## Android
Locally: put `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SYNTHETIC_EMAIL_DOMAIN` in `local.properties`, then `gradle :app:assembleDebug` (Gradle 8.10+, JDK 17).
CI: push to GitHub, add the same three repository secrets; the APK is uploaded as a workflow artifact.

## Phase 3 additions
* New optional config `CREATOR_CONTACT_URL` (e.g. `mailto:you@example.com` or `https://t.me/you`) for the "Contact the creator" link; add it to `local.properties` / GitHub secrets.
* `tools/smoke_test.sh` exercises the deployed invite endpoints (invalid / valid / weak password / rate limit).
* First-run order: deploy backend -> run `supabase/seed_creator.sql` -> create the first code in the SQL editor (the editor has no signed-in user, so the creator RPC can't be used): `insert into invite_codes(code, created_by, max_uses, auto_approve) select private.gen_invite_code(), id, 1, true from profiles where role='creator' returning code;` (the creator UI for this arrives in Phase 4) -> install APK -> sign up.
