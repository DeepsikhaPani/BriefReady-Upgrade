import { NextRequest, NextResponse } from "next/server";
import { getSessionUser } from "@/lib/auth/server";
import { guardJsonRequest } from "@/lib/security/guard";
import { isGmailSendEnabled } from "@/lib/email/gmail-config";
import { GMAIL_SESSION_COOKIE, openGmailSession, sealGmailSession } from "@/lib/email/gmail-session";
import { SendEmailSchema, sendThroughGmail } from "@/lib/email/gmail-send";

export async function POST(request: NextRequest) {
  if (!isGmailSendEnabled()) {
    return NextResponse.json({ error: "Sending through Gmail is not available." }, { status: 503 });
  }
  const guard = await guardJsonRequest(request, { scope: "email", maxBytes: 64 * 1024 });
  if (!guard.ok) return guard.response;
  try {
    return await sendEmail(request, guard.body);
  } finally {
    await guard.release();
  }
}

async function sendEmail(request: NextRequest, rawBody: unknown) {
  // Gmail sending needs a BriefReady account; the Gmail connection belongs to it.
  const user = await getSessionUser(request.headers);
  if (!user) {
    return NextResponse.json({ error: "Sign in to send email through Gmail." }, { status: 401 });
  }

  const parsed = SendEmailSchema.safeParse(rawBody);
  if (!parsed.success) {
    return NextResponse.json(
      { error: parsed.error.issues[0]?.message ?? "Invalid email request." },
      { status: 400 }
    );
  }

  const session = openGmailSession(request.cookies.get(GMAIL_SESSION_COOKIE)?.value, user.id);
  if (!session) {
    return NextResponse.json(
      { error: "Gmail is not connected to this account. Connect Gmail before sending." },
      { status: 401 }
    );
  }

  const result = await sendThroughGmail(user.id, session, parsed.data);
  if (!result.ok) return NextResponse.json({ error: result.error }, { status: result.status });

  const response = NextResponse.json(
    result.duplicatePrevented
      ? { duplicatePrevented: true, gmailMessageId: result.gmailMessageId, sentAt: result.sentAt, status: "sent" }
      : { gmailMessageId: result.gmailMessageId, sentAt: result.sentAt, status: "sent" }
  );
  if (result.refreshed) {
    response.cookies.set(GMAIL_SESSION_COOKIE, sealGmailSession(result.refreshed), {
      httpOnly: true,
      sameSite: "lax",
      secure: process.env.NODE_ENV === "production",
      maxAge: 60 * 60 * 24 * 7,
      path: "/",
    });
  }
  return response;
}
