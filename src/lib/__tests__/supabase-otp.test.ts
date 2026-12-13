import { describe, expect, it, vi } from "vitest";

vi.mock("better-auth/api", () => ({ APIError: class extends Error {}, createAuthEndpoint: vi.fn() }));
vi.mock("better-auth/cookies", () => ({ setSessionCookie: vi.fn() }));

const { requestSupabaseCode, supabaseOtpConfig, verifySupabaseCode } = await import("../auth/supabase-otp");

const config = { url: "https://abc.supabase.co", anonKey: "anon" };
const env = (vars: Record<string, string | undefined>) => vars as NodeJS.ProcessEnv;
const respond = (status: number, body: unknown) =>
  vi.fn(async () => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));

describe("Supabase code sign-in", () => {
  it("is on only with an https project URL and an anon key", () => {
    expect(supabaseOtpConfig(env({}))).toBeNull();
    expect(supabaseOtpConfig(env({ SUPABASE_URL: "https://abc.supabase.co/" }))).toBeNull();
    expect(supabaseOtpConfig(env({ SUPABASE_URL: "http://abc.supabase.co", SUPABASE_ANON_KEY: "k" }))).toBeNull();
    expect(supabaseOtpConfig(env({ SUPABASE_URL: "https://abc.supabase.co/", SUPABASE_ANON_KEY: "k" }))).toEqual({ url: "https://abc.supabase.co", anonKey: "k" });
  });

  it("asks Supabase to email a code", async () => {
    const fetchImpl = respond(200, {});
    expect(await requestSupabaseCode(config, "a@b.co", fetchImpl)).toEqual({ ok: true });
    const [url, init] = fetchImpl.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe("https://abc.supabase.co/auth/v1/otp");
    expect((init.headers as Record<string, string>).apikey).toBe("anon");
    expect(JSON.parse(String(init.body))).toEqual({ email: "a@b.co", create_user: true });
    expect(await requestSupabaseCode(config, "a@b.co", respond(429, {}))).toEqual({ ok: false, status: 429 });
  });

  it("accepts a code only for the email it was sent to", async () => {
    expect(await verifySupabaseCode(config, "a@b.co", "123456", respond(200, { user: { email: "A@B.co" } }))).toBe("a@b.co");
    expect(await verifySupabaseCode(config, "a@b.co", "123456", respond(200, { user: { email: "other@b.co" } }))).toBeNull();
    expect(await verifySupabaseCode(config, "a@b.co", "000000", respond(403, { msg: "expired" }))).toBeNull();
    expect(await verifySupabaseCode(config, "a@b.co", "123456", respond(200, {}))).toBeNull();
  });
});
