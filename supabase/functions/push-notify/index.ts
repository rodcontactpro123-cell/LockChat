// Sends a DATA-ONLY FCM wake-up ("you have something waiting"). No message content ever goes through FCM:
// the app wakes, pulls ciphertext from Supabase, decrypts locally, then builds the notification itself.
import { createClient } from "jsr:@supabase/supabase-js@2";

function safeEqual(a: string, b: string): boolean {   // constant-time compare of the webhook secret
  const x = new TextEncoder().encode(a), y = new TextEncoder().encode(b);
  let d = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) d |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return d === 0;
}

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } });
const SECRET = Deno.env.get("EDGE_WEBHOOK_SECRET")!;
const SA = JSON.parse(Deno.env.get("FCM_SERVICE_ACCOUNT_JSON") ?? "{}");   // Firebase service account key

const b64u = (b: ArrayBuffer | Uint8Array) =>
  btoa(String.fromCharCode(...new Uint8Array(b))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

async function accessToken(): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const enc = (o: unknown) => b64u(new TextEncoder().encode(JSON.stringify(o)));
  const unsigned = `${enc({ alg: "RS256", typ: "JWT" })}.${enc({
    iss: SA.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600 })}`;
  const pem = SA.private_key.replace(/-----[^-]+-----/g, "").replace(/\s/g, "");
  const key = await crypto.subtle.importKey("pkcs8", Uint8Array.from(atob(pem), (c) => c.charCodeAt(0)),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: `${unsigned}.${b64u(sig)}` }),
  });
  return (await r.json()).access_token;
}

Deno.serve(async (req) => {
  if (!safeEqual(req.headers.get("x-webhook-secret") ?? "", SECRET)) return new Response("forbidden", { status: 403 });
  if (!SA.project_id) return new Response("fcm_not_configured", { status: 200 });
  const { recipient_id } = await req.json();
  const { data: tokens } = await admin.from("push_tokens").select("token").eq("user_id", recipient_id);
  if (!tokens?.length) return new Response("no_tokens");
  const at = await accessToken();
  for (const { token } of tokens) {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${SA.project_id}/messages:send`, {
      method: "POST", headers: { Authorization: `Bearer ${at}`, "Content-Type": "application/json" },
      body: JSON.stringify({ message: { token, data: { t: "wake" }, android: { priority: "HIGH" } } }),
    });
    if (r.status === 404) await admin.from("push_tokens").delete().eq("token", token);   // unregistered
  }
  return new Response("ok");
});
