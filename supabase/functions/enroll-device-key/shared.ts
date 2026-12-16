// Shared Supabase access + request plumbing for DroidShield Edge Functions (Deno / Supabase Edge Runtime).
import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2";
import { AuthError, HTTP } from "./crypto.ts";
export * from "./crypto.ts";

// ------------------------------------------------------------------ Supabase access (new API keys)
function firstKey(raw: string | undefined | null): string | undefined {
  if (!raw) return undefined;
  try {
    const v = JSON.parse(raw);
    if (typeof v === "string") return v;
    if (v && typeof v === "object") return v.default ?? Object.values(v).find((x) => typeof x === "string") as string | undefined;
  } catch { return raw; }
  return undefined;
}
/** Prefers SUPABASE_SECRET_KEYS (sb_secret_...); falls back to the legacy service-role key. */
export function adminClient(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL");
  const key = firstKey(Deno.env.get("SUPABASE_SECRET_KEYS")) ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new Error("Supabase server credentials are not configured.");
  return createClient(url, key, { auth: { persistSession: false, autoRefreshToken: false } });
}
/** These functions authenticate in code (verify_jwt=false) so they work with sb_publishable_ keys and asymmetric user JWTs. */
export async function requireUser(req: Request, admin: SupabaseClient): Promise<string> {
  const m = /^Bearer\s+(.+)$/i.exec(req.headers.get("Authorization") ?? "");
  if (!m) throw new AuthError("unauthenticated", "Sign in first.");
  const { data, error } = await admin.auth.getUser(m[1]);
  if (error || !data.user) throw new AuthError("unauthenticated", "Invalid or expired session.");
  return data.user.id;
}

/** Append-only audit trail. Only the service role can insert; failure never blocks the user-facing operation. */
export async function logEvent(admin: SupabaseClient, e: { owner_id: string; device_id?: string | null; event_type: string; details?: Record<string, unknown> }) {
  const { error } = await admin.from("security_events").insert({ owner_id: e.owner_id, device_id: e.device_id ?? null, event_type: e.event_type, details: e.details ?? {} });
  if (error) console.error("security_events insert failed", error.message);
}

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, "Content-Type": "application/json" } });

export function serveJson(handler: (body: Record<string, unknown>, ctx: { req: Request; admin: SupabaseClient; uid: string; now: number }) => Promise<unknown>) {
  Deno.serve(async (req) => {
    if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
    if (req.method !== "POST") return json({ error: { code: "invalid-argument", message: "POST only." } }, 405);
    try {
      if (Number(req.headers.get("content-length") ?? 0) > 16_384) throw new AuthError("invalid-argument", "Request too large.");
      let body: Record<string, unknown>;
      try { body = await req.json(); } catch { throw new AuthError("invalid-argument", "Body must be JSON."); }
      if (!body || typeof body !== "object" || Array.isArray(body)) throw new AuthError("invalid-argument", "Body must be a JSON object.");
      const admin = adminClient();
      const uid = await requireUser(req, admin);
      return json(await handler(body, { req, admin, uid, now: Date.now() }));
    } catch (err) {
      if (err instanceof AuthError) return json({ error: { code: err.code, message: err.message } }, HTTP[err.code]);
      console.error("unhandled", err instanceof Error ? err.message : err);
      return json({ error: { code: "internal", message: "Internal error." } }, 500);
    }
  });
}
