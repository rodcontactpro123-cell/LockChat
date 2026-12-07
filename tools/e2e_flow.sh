#!/usr/bin/env bash
# Invitation -> registration -> login -> account status, against a DEPLOYED project.
# Use an invite created with auto_approve=true (so the account becomes active immediately).
# Usage: SUPABASE_URL=... SUPABASE_ANON_KEY=... CODE=LOCK-XXXX-XXXX-XXXX DOMAIN=your.domain tools/e2e_flow.sh
set -eu
U="e2e$(date +%s | tail -c 7)"; P="correct horse battery $RANDOM"; D="${DOMAIN:-lockchat.invalid}"
H=(-H "apikey: $SUPABASE_ANON_KEY" -H 'Content-Type: application/json')
echo "verify:   $(curl -s -X POST "$SUPABASE_URL/functions/v1/register" "${H[@]}" -H "Authorization: Bearer $SUPABASE_ANON_KEY" -d "{\"action\":\"verify\",\"code\":\"$CODE\"}")"
echo "register: $(curl -s -X POST "$SUPABASE_URL/functions/v1/register" "${H[@]}" -H "Authorization: Bearer $SUPABASE_ANON_KEY" -d "{\"action\":\"register\",\"code\":\"$CODE\",\"username\":\"$U\",\"password\":\"$P\"}")"
TOKEN=$(curl -s -X POST "$SUPABASE_URL/auth/v1/token?grant_type=password" "${H[@]}" -d "{\"email\":\"$U@$D\",\"password\":\"$P\"}" | python3 -c 'import sys,json; print(json.load(sys.stdin).get("access_token",""))')
[ -n "$TOKEN" ] && echo "login:    OK (token received)" || { echo "login:    FAILED"; exit 1; }
echo "status:   $(curl -s -X POST "$SUPABASE_URL/rest/v1/rpc/my_status" "${H[@]}" -H "Authorization: Bearer $TOKEN" -d '{}')"
echo "reuse:    $(curl -s -X POST "$SUPABASE_URL/functions/v1/register" "${H[@]}" -H "Authorization: Bearer $SUPABASE_ANON_KEY" -d "{\"action\":\"verify\",\"code\":\"$CODE\"}")   (expect 'used' for single-use codes)"
