#!/usr/bin/env bash
# Backend smoke test for the invite flow. Usage: SUPABASE_URL=... SUPABASE_ANON_KEY=... CODE=LOCK-XXXX-XXXX-XXXX tools/smoke_test.sh
set -u
call() { curl -s -X POST "$SUPABASE_URL/functions/v1/register" -H "apikey: $SUPABASE_ANON_KEY" -H "Authorization: Bearer $SUPABASE_ANON_KEY" -H 'Content-Type: application/json' -d "$1"; echo; }
echo "1) bogus code      (expect status: invalid)";  call '{"action":"verify","code":"LOCK-AAAA-BBBB-CCCC"}'
echo "2) real code       (expect status: valid, or expired/revoked/used)"; call "{\"action\":\"verify\",\"code\":\"${CODE:-}\"}"
echo "3) register with bogus code (expect error: invite_invalid)"; call '{"action":"register","code":"LOCK-AAAA-BBBB-CCCC","username":"smoketest","password":"correct horse battery"}'
echo "4) weak password   (expect error: bad_password)"; call "{\"action\":\"register\",\"code\":\"${CODE:-x}\",\"username\":\"smoketest\",\"password\":\"short\"}"
echo "5) rate limit      (expect 429 / rate_limited after ~10 verifies in 15 min)"; for i in $(seq 1 12); do call '{"action":"verify","code":"LOCK-ZZZZ-ZZZZ-ZZZZ"}' | tr -d '\n'; echo; done | sort | uniq -c
echo "6) public sign-up must be DISABLED (expect an error such as signup_disabled; if a user is created, turn off 'Allow new users to sign up' in Auth settings NOW)"
curl -s -X POST "$SUPABASE_URL/auth/v1/signup" -H "apikey: $SUPABASE_ANON_KEY" -H 'Content-Type: application/json' -d '{"email":"probe@example.com","password":"correct horse battery staple"}'; echo
echo "7) anon must not read tables (expect 401/permission denied)"
curl -s "$SUPABASE_URL/rest/v1/messages?select=*" -H "apikey: $SUPABASE_ANON_KEY" -H "Authorization: Bearer $SUPABASE_ANON_KEY"; echo
