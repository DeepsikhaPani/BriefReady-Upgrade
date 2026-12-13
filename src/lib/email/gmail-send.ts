import { z } from "zod";
import { validateEmailList } from "@/lib/email/generator";
import { buildMimeMessage, stripHeaderBreaks } from "@/lib/email/headers";
import type { GmailSession } from "@/lib/email/gmail-session";

export const SendEmailSchema = z.object({
  recipient: z.string().trim().min(3).max(2000),
  cc: z.string().trim().max(2000).optional().default(""),
  bcc: z.string().trim().max(2000).optional().default(""),
  // Line breaks in a subject would start new mail headers, so they're flattened.
  subject: z.string().transform(stripHeaderBreaks).pipe(z.string().min(1).max(300)),
  body: z.string().trim().min(1).max(20000),
  confirmedByUser: z.literal(true, {
    error: "Explicit user confirmation is required before sending an email.",
  }),
  idempotencyKey: z.string().min(8).max(128),
});

export type SendEmailInput = z.infer<typeof SendEmailSchema>;

export type GmailSendResult =
  | { ok: true; gmailMessageId: string; sentAt: string; duplicatePrevented?: boolean; refreshed: GmailSession | null }
  | { ok: false; status: number; error: string };

// Recent idempotency keys, kept in memory to prevent accidental duplicate sends.
const recentSends = new Map<string, { gmailMessageId: string; sentAt: string }>();
const MAX_REMEMBERED_SENDS = 500;

function rememberSend(key: string, value: { gmailMessageId: string; sentAt: string }) {
  recentSends.set(key, value);
  while (recentSends.size > MAX_REMEMBERED_SENDS) {
    const oldest = recentSends.keys().next().value;
    if (oldest === undefined) break;
    recentSends.delete(oldest);
  }
}

/** Exchanges an authorization code for Gmail tokens tied to `userId`. */
export async function exchangeGmailCode(code: string, redirectUri: string, userId: string): Promise<GmailSession | null> {
  const clientId = process.env.GOOGLE_CLIENT_ID?.trim();
  const clientSecret = process.env.GOOGLE_CLIENT_SECRET?.trim();
  if (!clientId || !clientSecret) return null;
  const tokenRes = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      code,
      client_id: clientId,
      client_secret: clientSecret,
      redirect_uri: redirectUri,
      grant_type: "authorization_code",
    }),
  });
  if (!tokenRes.ok) return null;
  const tokenData = await tokenRes.json();
  return {
    userId,
    accessToken: tokenData.access_token,
    refreshToken: tokenData.refresh_token ?? null,
    expiresAt: Date.now() + (Number(tokenData.expires_in) || 3600) * 1000,
  };
}

/**
 * Sends one email through the user's Gmail. Validates the addresses, refreshes an expiring
 * access token (returned as `refreshed` so the caller can store it) and prevents duplicate sends.
 */
export async function sendThroughGmail(userId: string, session: GmailSession, input: SendEmailInput): Promise<GmailSendResult> {
  const { recipient, cc, bcc, subject, body, idempotencyKey } = input;

  const toCheck = validateEmailList(recipient);
  if (!toCheck.valid || toCheck.emails.length === 0) {
    return {
      ok: false,
      status: 400,
      error: toCheck.invalidEmail
        ? `Invalid recipient email address: ${stripHeaderBreaks(toCheck.invalidEmail ?? "")}`
        : "At least one valid recipient email is required.",
    };
  }
  const ccCheck = validateEmailList(cc);
  if (!ccCheck.valid) {
    return { ok: false, status: 400, error: `Invalid CC email address: ${stripHeaderBreaks(ccCheck.invalidEmail ?? "")}` };
  }
  const bccCheck = validateEmailList(bcc);
  if (!bccCheck.valid) {
    return { ok: false, status: 400, error: `Invalid BCC email address: ${stripHeaderBreaks(bccCheck.invalidEmail ?? "")}` };
  }

  // Keyed per account, so one account can never see another's send result.
  const sendKey = `${userId}:${idempotencyKey}`;
  const existing = recentSends.get(sendKey);
  if (existing) return { ok: true, duplicatePrevented: true, refreshed: null, ...existing };

  let refreshed: GmailSession | null = null;
  if (Date.now() >= session.expiresAt - 60_000 && session.refreshToken) {
    const clientId = process.env.GOOGLE_CLIENT_ID?.trim();
    const clientSecret = process.env.GOOGLE_CLIENT_SECRET?.trim();
    if (clientId && clientSecret) {
      const refreshRes = await fetch("https://oauth2.googleapis.com/token", {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          client_id: clientId,
          client_secret: clientSecret,
          refresh_token: session.refreshToken,
          grant_type: "refresh_token",
        }),
      });
      if (!refreshRes.ok) {
        return { ok: false, status: 401, error: "Gmail authorization expired or was revoked. Please reconnect Gmail." };
      }
      const data = await refreshRes.json();
      refreshed = {
        userId,
        accessToken: data.access_token,
        refreshToken: session.refreshToken,
        expiresAt: Date.now() + (Number(data.expires_in) || 3600) * 1000,
      };
      session = refreshed;
    }
  }

  const rawMime = buildMimeMessage({
    to: toCheck.emails.join(", "),
    cc: ccCheck.emails.join(", "),
    bcc: bccCheck.emails.join(", "),
    subject,
    body,
  });

  const gmailRes = await fetch("https://gmail.googleapis.com/gmail/v1/users/me/messages/send", {
    method: "POST",
    headers: { Authorization: `Bearer ${session.accessToken}`, "Content-Type": "application/json" },
    body: JSON.stringify({ raw: rawMime }),
  });

  if (gmailRes.status === 401 || gmailRes.status === 403) {
    return { ok: false, status: 401, error: "Gmail permission was revoked or expired. Please reconnect your Gmail account." };
  }
  if (gmailRes.status === 429) {
    return { ok: false, status: 429, error: "Gmail API rate limit reached. Please try again in a moment." };
  }
  if (!gmailRes.ok) {
    return { ok: false, status: 502, error: "Failed to send email through Gmail API." };
  }

  const gmailData = await gmailRes.json();
  const gmailMessageId = String(gmailData.id ?? "");
  const sentAt = new Date().toISOString();
  rememberSend(sendKey, { gmailMessageId, sentAt });
  return { ok: true, gmailMessageId, sentAt, refreshed };
}
