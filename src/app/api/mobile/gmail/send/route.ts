import { NextRequest, NextResponse } from "next/server";
import { requireUser, withDatabase } from "@/lib/auth/request";
import { isGmailSendEnabled } from "@/lib/email/gmail-config";
import { SendEmailSchema, sendThroughGmail } from "@/lib/email/gmail-send";
import { openGmailSession, sealGmailSession } from "@/lib/email/gmail-session";
import { NO_STORE } from "@/lib/mobile/projects";
import { guardJsonRequest } from "@/lib/security/guard";

/**
 * Sends an email through the Gmail account the app connected. The app sends its sealed
 * connection in `x-gmail-session`; a refreshed one comes back as `session` to store instead.
 */
export async function POST(request: NextRequest) {
  if (!isGmailSendEnabled()) {
    return NextResponse.json({ error: "Sending through Gmail is not available." }, { status: 503 });
  }
  const guard = await guardJsonRequest(request, { scope: "email", maxBytes: 64 * 1024 });
  if (!guard.ok) return guard.response;
  try {
    return await withDatabase(async () => {
      const auth = await requireUser(request, { write: true });
      if (auth.error) return auth.error;
      const parsed = SendEmailSchema.safeParse(guard.body);
      if (!parsed.success) {
        return NextResponse.json({ error: parsed.error.issues[0]?.message ?? "Invalid email request." }, { status: 400 });
      }
      const session = openGmailSession(request.headers.get("x-gmail-session") ?? undefined, auth.user.id);
      if (!session) {
        return NextResponse.json({ error: "Connect Gmail before sending.", code: "GMAIL_NOT_CONNECTED" }, { status: 401 });
      }
      const result = await sendThroughGmail(auth.user.id, session, parsed.data);
      if (!result.ok) {
        const code = result.status === 401 ? "GMAIL_NOT_CONNECTED" : undefined;
        return NextResponse.json({ error: result.error, code }, { status: result.status });
      }
      return NextResponse.json(
        {
          status: "sent",
          gmailMessageId: result.gmailMessageId,
          sentAt: result.sentAt,
          session: result.refreshed ? sealGmailSession(result.refreshed) : null,
        },
        { headers: NO_STORE }
      );
    });
  } finally {
    await guard.release();
  }
}
