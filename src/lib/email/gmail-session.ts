import { decryptSecret, encryptSecret } from "@/lib/security/crypto";

/** Encrypted Gmail tokens, kept in an httpOnly cookie and tied to one BriefReady account. */
export const GMAIL_SESSION_COOKIE = "br_gmail_session";
/** OAuth state for the Gmail connect flow: `<random>.<userId>`. */
export const GMAIL_STATE_COOKIE = "br_oauth_state";

export interface GmailSession {
  userId: string;
  accessToken: string;
  refreshToken: string | null;
  expiresAt: number;
}

export function sealGmailSession(session: GmailSession): string {
  return encryptSecret(JSON.stringify(session));
}

/**
 * The Gmail tokens in the cookie, only when they belong to `userId`. A cookie from before
 * connections were tied to accounts, or from another account on the same browser, is ignored.
 */
export function openGmailSession(cookie: string | undefined, userId: string): GmailSession | null {
  if (!cookie) return null;
  const plain = decryptSecret(cookie);
  if (!plain) return null;
  try {
    const session = JSON.parse(plain) as Partial<GmailSession>;
    if (session.userId !== userId || typeof session.accessToken !== "string") return null;
    return {
      userId,
      accessToken: session.accessToken,
      refreshToken: typeof session.refreshToken === "string" ? session.refreshToken : null,
      expiresAt: Number(session.expiresAt) || 0,
    };
  } catch {
    return null;
  }
}

export function gmailStateValue(state: string, userId: string): string {
  return `${state}.${userId}`;
}

/** True when the state Google sent back matches the cookie and the same user is signed in. */
export function isValidGmailState(cookie: string | undefined, returned: string | null, userId: string): boolean {
  if (!cookie || !returned) return false;
  const dot = cookie.indexOf(".");
  if (dot <= 0) return false;
  return cookie.slice(0, dot) === returned && cookie.slice(dot + 1) === userId;
}

/** OAuth state for a connect started in the Android app: sealed user id and expiry, so no cookie is needed. */
const MOBILE_STATE_PREFIX = "m.";
const MOBILE_STATE_TTL_MS = 10 * 60 * 1000;

export function mobileGmailState(userId: string, now = Date.now()): string {
  return MOBILE_STATE_PREFIX + encryptSecret(JSON.stringify({ userId, exp: now + MOBILE_STATE_TTL_MS }));
}

export function isMobileGmailState(state: string | null): boolean {
  return Boolean(state?.startsWith(MOBILE_STATE_PREFIX));
}

/** The user who started a mobile connect, or null when the state is forged or older than ten minutes. */
export function openMobileGmailState(state: string | null, now = Date.now()): string | null {
  if (!isMobileGmailState(state)) return null;
  const plain = decryptSecret(state!.slice(MOBILE_STATE_PREFIX.length));
  if (!plain) return null;
  try {
    const parsed = JSON.parse(plain) as { userId?: unknown; exp?: unknown };
    if (typeof parsed.userId !== "string" || typeof parsed.exp !== "number" || parsed.exp < now) return null;
    return parsed.userId;
  } catch {
    return null;
  }
}

/** Where the browser goes back to the Android app after a mobile connect. */
export const MOBILE_GMAIL_RETURN = "briefready://gmail";
