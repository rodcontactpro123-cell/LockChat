// Deletes expired encrypted media from Storage, then its bookkeeping rows. Called hourly by private.cleanup_expired().
import { createClient } from "jsr:@supabase/supabase-js@2";

function safeEqual(a: string, b: string): boolean {   // constant-time compare of the webhook secret
  const x = new TextEncoder().encode(a), y = new TextEncoder().encode(b);
  let d = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) d |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return d === 0;
}

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } });

Deno.serve(async (req) => {
  if (!safeEqual(req.headers.get("x-webhook-secret") ?? "", Deno.env.get("EDGE_WEBHOOK_SECRET") ?? "")) return new Response("forbidden", { status: 403 });
  let removed = 0;
  for (let i = 0; i < 20; i++) {                       // up to 20 batches of 500 per run
    const { data: rows } = await admin.from("media_objects").select("id, storage_path")
      .lt("expires_at", new Date().toISOString()).limit(500);
    if (!rows?.length) break;
    const { error } = await admin.storage.from("media").remove(rows.map((r) => r.storage_path));
    if (error) return new Response(`storage_error: ${error.message}`, { status: 500 });   // rows kept -> retried next hour
    await admin.from("media_objects").delete().in("id", rows.map((r) => r.id));
    removed += rows.length;
  }
  return new Response(JSON.stringify({ removed }), { headers: { "Content-Type": "application/json" } });
});
