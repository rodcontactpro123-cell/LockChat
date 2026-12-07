// Invite verification + account creation. The ONLY path to a new account (public signup is disabled).
// Uses the service role, which exists only inside Supabase Edge Functions secrets — never in the APK.
import { createClient } from "jsr:@supabase/supabase-js@2";

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } });
const DOMAIN = Deno.env.get("SYNTHETIC_EMAIL_DOMAIN") ?? "lockchat.invalid";
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

async function limited(key: string, max: number, windowSec: number) {
  const { data } = await admin.rpc("rl_check", { p_key: key, p_max: max, p_window: windowSec });
  return data !== true;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });
  // Never trust the FIRST x-forwarded-for entry (client-controlled). Prefer the CDN header, else the LAST (proxy-appended) entry.
  const xff = (req.headers.get("x-forwarded-for") ?? "").split(",").map((x) => x.trim()).filter(Boolean);
  const ip = req.headers.get("cf-connecting-ip") ?? xff[xff.length - 1] ?? "unknown";
  let body: any;
  try { body = await req.json(); } catch { return json(400, { error: "bad_json" }); }
  const code = String(body.code ?? "").toUpperCase().trim().slice(0, 40);

  if (body.action === "verify") {
    if (await limited(`inv:ip:${ip}`, 10, 900) || await limited("inv:global", 600, 3600)) return json(429, { error: "rate_limited" });
    const { data, error } = await admin.rpc("invite_status", { p_code: code });
    if (error) return json(500, { error: "server_error" });
    return json(200, { status: data });          // valid | invalid | expired | revoked | used
  }

  if (body.action === "register") {
    if (await limited(`reg:ip:${ip}`, 8, 3600) || await limited("reg:global", 200, 3600)) return json(429, { error: "rate_limited" });
    const username = String(body.username ?? "").toLowerCase();
    const password = String(body.password ?? "");
    if (!/^[a-z0-9_.]{3,24}$/.test(username)) return json(400, { error: "bad_username" });
    if (password.length < 10 || password.length > 128) return json(400, { error: "bad_password" });

    const { data: claim, error: claimErr } = await admin.rpc("claim_invite", { p_code: code });
    if (claimErr) {
      const m = claimErr.message;
      const known = ["invite_invalid", "invite_revoked", "invite_expired", "invite_used"].find((k) => m.includes(k));
      return json(known ? 400 : 500, { error: known ?? "server_error" });
    }
    const { invite_id, auto_approve } = Array.isArray(claim) ? claim[0] : claim;

    const { data: created, error: userErr } = await admin.auth.admin.createUser({
      email: `${username}@${DOMAIN}`, password, email_confirm: true,
    });
    if (userErr || !created.user) {
      await admin.rpc("release_invite", { p_invite: invite_id });
      return json(409, { error: "username_unavailable" });   // generic on purpose
    }
    const { data: status, error: finErr } = await admin.rpc("finalize_registration", {
      p_user: created.user.id, p_username: username, p_invite: invite_id,
      p_message: String(body.message ?? ""), p_auto: auto_approve,
    });
    if (finErr) {
      await admin.auth.admin.deleteUser(created.user.id);
      await admin.rpc("release_invite", { p_invite: invite_id });
      return json(409, { error: "username_unavailable" });
    }
    return json(200, { status });                 // 'pending' (awaiting creator) or 'active'
  }
  return json(400, { error: "bad_action" });
});
