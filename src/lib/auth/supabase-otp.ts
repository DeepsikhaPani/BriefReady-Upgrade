import type { BetterAuthPlugin } from "better-auth";
import { APIError, createAuthEndpoint } from "better-auth/api";
import { setSessionCookie } from "better-auth/cookies";
import * as z from "zod";

/**
 * Sign-in with a one-time code sent by email, through Supabase Auth.
 *
 * Supabase sends the code and checks it. Once it has, this plugin signs the person in to their
 * BriefReady account for that email (creating one the first time), so accounts, sessions and
 * the Android app's bearer tokens all stay in Better Auth. Supabase only proves the email.
 *
 * Needs SUPABASE_URL and SUPABASE_ANON_KEY. In Supabase, the "Magic Link" email template must
 * include {{ .Token }} so the email carries the code.
 */

export interface SupabaseConfig {
  url: string;
  anonKey: string;
}

export function supabaseOtpConfig(env: NodeJS.ProcessEnv = process.env): SupabaseConfig | null {
  const url = env.SUPABASE_URL?.trim().replace(/\/+$/, "");
  const anonKey = env.SUPABASE_ANON_KEY?.trim();
  if (!url || !anonKey) return null;
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== "https:" && parsed.hostname !== "localhost" && parsed.hostname !== "127.0.0.1") return null;
  } catch {
    return null;
  }
  return { url, anonKey };
}

export function isSupabaseOtpEnabled(env: NodeJS.ProcessEnv = process.env): boolean {
  return supabaseOtpConfig(env) !== null;
}

const EmailSchema = z.string().trim().toLowerCase().email().max(254);
const CodeSchema = z.string().trim().regex(/^\d{6,10}$/, "Enter the code from the email.");

type Fetch = typeof fetch;

/** Asks Supabase to email a sign-in code. Supabase creates its own user record the first time. */
export async function requestSupabaseCode(config: SupabaseConfig, email: string, fetchImpl: Fetch = fetch): Promise<{ ok: true } | { ok: false; status: number }> {
  const res = await fetchImpl(`${config.url}/auth/v1/otp`, {
    method: "POST",
    headers: { apikey: config.anonKey, "Content-Type": "application/json" },
    body: JSON.stringify({ email, create_user: true }),
  });
  return res.ok ? { ok: true } : { ok: false, status: res.status };
}

/** Checks a code with Supabase. Returns the email Supabase vouches for, or null. */
export async function verifySupabaseCode(config: SupabaseConfig, email: string, token: string, fetchImpl: Fetch = fetch): Promise<string | null> {
  const res = await fetchImpl(`${config.url}/auth/v1/verify`, {
    method: "POST",
    headers: { apikey: config.anonKey, "Content-Type": "application/json" },
    body: JSON.stringify({ type: "email", email, token }),
  });
  if (!res.ok) return null;
  const data = (await res.json().catch(() => null)) as { user?: { email?: unknown } } | null;
  const verified = typeof data?.user?.email === "string" ? data.user.email.trim().toLowerCase() : null;
  // Only the email the person asked for counts.
  return verified === email ? verified : null;
}

export const supabaseOtp = (): BetterAuthPlugin => ({
  id: "supabase-otp",
  endpoints: {
    /** Lets the app show the code option only when this server has it. */
    supabaseOtpStatus: createAuthEndpoint("/sign-in/supabase-otp/status", { method: "GET" }, async (ctx) =>
      ctx.json({ enabled: isSupabaseOtpEnabled() })
    ),
    sendSupabaseOtp: createAuthEndpoint(
      "/sign-in/supabase-otp/send",
      { method: "POST", body: z.object({ email: z.string() }) },
      async (ctx) => {
        const config = supabaseOtpConfig();
        if (!config) throw new APIError("NOT_FOUND", { message: "Sign-in with a code isn't turned on." });
        const email = EmailSchema.safeParse(ctx.body.email);
        if (!email.success) throw new APIError("BAD_REQUEST", { message: "Enter a valid email address." });
        const sent = await requestSupabaseCode(config, email.data);
        if (!sent.ok) {
          if (sent.status === 429) throw new APIError("TOO_MANY_REQUESTS", { message: "Too many codes asked for. Wait a minute and try again." });
          throw new APIError("BAD_GATEWAY", { message: "Couldn't send the code. Try again." });
        }
        // The same answer whether or not an account exists.
        return ctx.json({ sent: true });
      }
    ),
    verifySupabaseOtp: createAuthEndpoint(
      "/sign-in/supabase-otp/verify",
      { method: "POST", body: z.object({ email: z.string(), code: z.string() }) },
      async (ctx) => {
        const config = supabaseOtpConfig();
        if (!config) throw new APIError("NOT_FOUND", { message: "Sign-in with a code isn't turned on." });
        const email = EmailSchema.safeParse(ctx.body.email);
        const code = CodeSchema.safeParse(ctx.body.code);
        if (!email.success || !code.success) throw new APIError("BAD_REQUEST", { message: "Enter the code from the email." });
        const verified = await verifySupabaseCode(config, email.data, code.data);
        if (!verified) throw new APIError("UNAUTHORIZED", { message: "That code is wrong or has expired. Ask for a new one." });

        const adapter = ctx.context.internalAdapter;
        const found = await adapter.findUserByEmail(verified, { includeAccounts: true });
        let user = found?.user;
        if (!user) {
          user = await adapter.createUser({ email: verified, emailVerified: true, name: verified.split("@")[0] ?? "" }, { method: "email-otp" });
        } else if (!user.emailVerified) {
          // Whoever set up this account never proved the email. The code just did, so anything
          // attached before (a password, other sign-ins, open sessions) is removed first.
          for (const account of found?.accounts ?? []) await adapter.deleteAccount(account.id);
          await adapter.deleteUserSessions(user.id);
          user = (await adapter.updateUser(user.id, { emailVerified: true })) ?? user;
        }
        const session = await adapter.createSession(user.id);
        await setSessionCookie(ctx, { session, user });
        return ctx.json({ token: session.token, user: { id: user.id, name: user.name, email: user.email } });
      }
    ),
  },
  rateLimit: [
    { pathMatcher: (path) => path === "/sign-in/supabase-otp/send", window: 60, max: 3 },
    { pathMatcher: (path) => path === "/sign-in/supabase-otp/verify", window: 60, max: 10 },
  ],
});
