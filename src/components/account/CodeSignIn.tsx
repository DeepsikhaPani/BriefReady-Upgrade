"use client";

import { useState } from "react";
import { Button } from "@/components/ui/Button";
import { authClient, authErrorMessage } from "@/lib/auth/client";
import { refreshAccount } from "@/lib/account/useAccount";
import { TextInput } from "./AccountShell";

/** Sign in with a one-time code sent by email (Supabase). No password needed. */
export function CodeSignIn({ next, onCancel }: { next: string; onCancel: () => void }) {
  const [email, setEmail] = useState("");
  const [code, setCode] = useState("");
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const send = async (e?: React.FormEvent) => {
    e?.preventDefault();
    setError(null);
    setBusy(true);
    const target = email.trim().toLowerCase();
    const result = await authClient.$fetch("/sign-in/supabase-otp/send", { method: "POST", body: { email: target } });
    setBusy(false);
    if (result.error) {
      setError(result.error.message || authErrorMessage(result.error));
      return;
    }
    setSentTo(target);
    setCode("");
  };

  const verify = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!sentTo) return;
    setError(null);
    setBusy(true);
    const result = await authClient.$fetch("/sign-in/supabase-otp/verify", { method: "POST", body: { email: sentTo, code: code.trim() } });
    if (result.error) {
      setBusy(false);
      setError(result.error.message || authErrorMessage(result.error));
      return;
    }
    await refreshAccount();
    try {
      window.sessionStorage.setItem("briefready_open_recent", "1");
    } catch {
      // Storage blocked: the workspace opens as usual.
    }
    window.location.assign(next);
  };

  const errorBox = error && (
    <p role="alert" className="rounded-[var(--radius-control)] border border-missing/40 bg-missing-fill/40 px-3 py-2 text-[14px] font-medium text-missing">
      {error}
    </p>
  );

  if (!sentTo) {
    return (
      <form onSubmit={send} className="space-y-4">
        <TextInput id="code-email" label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} maxLength={254} />
        {errorBox}
        <Button type="submit" loading={busy} className="w-full">
          {busy ? "Sending code" : "Email me a sign-in code"}
        </Button>
        <button type="button" onClick={onCancel} className="text-[14px] font-medium text-action hover:underline">
          Use a password instead
        </button>
      </form>
    );
  }

  return (
    <form onSubmit={verify} className="space-y-4">
      <p className="text-[15px] text-graphite">
        We sent a code to <span className="font-semibold text-ink">{sentTo}</span>. It works for a few minutes.
      </p>
      <TextInput
        id="code"
        label="Code"
        inputMode="numeric"
        autoComplete="one-time-code"
        required
        value={code}
        onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 10))}
        maxLength={10}
      />
      {errorBox}
      <Button type="submit" loading={busy} className="w-full" disabled={code.length < 6}>
        {busy ? "Signing in" : "Sign in"}
      </Button>
      <div className="flex flex-wrap gap-4 text-[14px] font-medium text-action">
        <button type="button" onClick={() => send()} disabled={busy} className="hover:underline">
          Send a new code
        </button>
        <button type="button" onClick={() => { setSentTo(null); setError(null); }} className="hover:underline">
          Use another email
        </button>
      </div>
    </form>
  );
}
