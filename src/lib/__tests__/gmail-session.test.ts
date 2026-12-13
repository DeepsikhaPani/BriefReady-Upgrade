import { describe, expect, it } from "vitest";
import { encryptSecret } from "../security/crypto";
import {
  gmailStateValue,
  isMobileGmailState,
  isValidGmailState,
  mobileGmailState,
  openGmailSession,
  openMobileGmailState,
  sealGmailSession,
} from "../email/gmail-session";

const session = { userId: "user-a", accessToken: "token", refreshToken: "refresh", expiresAt: 123 };

describe("Gmail session cookie", () => {
  it("opens only for the account that connected it", () => {
    const cookie = sealGmailSession(session);
    expect(openGmailSession(cookie, "user-a")).toEqual(session);
    expect(openGmailSession(cookie, "user-b")).toBeNull();
  });

  it("rejects cookies from before connections were tied to accounts", () => {
    const legacy = encryptSecret(JSON.stringify({ accessToken: "token", refreshToken: null, expiresAt: 1 }));
    expect(openGmailSession(legacy, "user-a")).toBeNull();
  });

  it("rejects missing or tampered cookies", () => {
    expect(openGmailSession(undefined, "user-a")).toBeNull();
    expect(openGmailSession("not.a.cookie", "user-a")).toBeNull();
  });
});

describe("Gmail OAuth state", () => {
  it("must match the returned state and the signed-in account", () => {
    const cookie = gmailStateValue("abc123", "user-a");
    expect(isValidGmailState(cookie, "abc123", "user-a")).toBe(true);
    expect(isValidGmailState(cookie, "abc123", "user-b")).toBe(false);
    expect(isValidGmailState(cookie, "other", "user-a")).toBe(false);
    expect(isValidGmailState(undefined, "abc123", "user-a")).toBe(false);
    expect(isValidGmailState("abc123", "abc123", "user-a")).toBe(false);
  });
});

describe("Mobile Gmail connect state", () => {
  it("names the account that started it", () => {
    const state = mobileGmailState("user-a", 1_000);
    expect(isMobileGmailState(state)).toBe(true);
    expect(openMobileGmailState(state, 2_000)).toBe("user-a");
  });

  it("expires after ten minutes", () => {
    const state = mobileGmailState("user-a", 0);
    expect(openMobileGmailState(state, 10 * 60 * 1000 + 1)).toBeNull();
  });

  it("rejects forged or web states", () => {
    expect(openMobileGmailState("m.not-sealed")).toBeNull();
    expect(openMobileGmailState("m." + encryptSecret("{}"))).toBeNull();
    expect(isMobileGmailState("abc123.user-a")).toBe(false);
    expect(openMobileGmailState(null)).toBeNull();
  });
});
