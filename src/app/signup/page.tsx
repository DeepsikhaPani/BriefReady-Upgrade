import { Suspense } from "react";
import { connection } from "next/server";
import type { Metadata } from "next";
import { AccountShell } from "@/components/account/AccountShell";
import { AuthForm } from "@/components/account/AuthForm";
import { isSupabaseOtpEnabled } from "@/lib/auth/supabase-otp";

export const metadata: Metadata = {
  title: "Create an account",
  robots: { index: false },
};

export default async function SignUpPage() {
  // Read the Supabase settings per request, so turning them on needs no rebuild.
  await connection();
  return (
    <AccountShell>
      <Suspense>
        <AuthForm mode="signup" codeSignIn={isSupabaseOtpEnabled()} />
      </Suspense>
    </AccountShell>
  );
}
