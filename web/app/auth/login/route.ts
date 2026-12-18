// 開始登入：導到 OIDC（Keycloak）的登入頁。用 authorization code + PKCE，state、nonce、PKCE verifier
// 加密後放在 cookie，回到 /auth/callback 時核對。Keycloak 連不上就導到 /auth/error，不讓頁面壞掉。
import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";
import { authEnabled, authSettings, AuthConfigError, isSecure, LOGIN_COOKIE } from "@/lib/auth/config";
import { oidcConfig, redirectUri } from "@/lib/auth/oidc";
import { seal } from "@/lib/auth/session";

export const dynamic = "force-dynamic";

/** 登入流程要在幾秒內完成 */
const LOGIN_TIMEOUT = 10 * 60;

export async function GET(request: NextRequest) {
  if (!authEnabled()) return NextResponse.redirect(new URL("/", request.url));
  let s;
  try {
    s = authSettings();
  } catch (e) {
    if (e instanceof AuthConfigError) return NextResponse.redirect(new URL("/auth/error?reason=config", request.url));
    throw e;
  }

  let config;
  try {
    config = await oidcConfig({ fresh: true }); // 確認 Keycloak 現在連得上
  } catch (e) {
    console.error("讀不到 OIDC 設定：", e instanceof Error ? e.message : e);
    return NextResponse.redirect(`${s.appUrl}/auth/error?reason=unavailable`);
  }

  const verifier = client.randomPKCECodeVerifier();
  const state = client.randomState();
  const nonce = client.randomNonce();
  const url = client.buildAuthorizationUrl(config, {
    redirect_uri: redirectUri(s),
    scope: s.scope,
    code_challenge: await client.calculatePKCECodeChallenge(verifier),
    code_challenge_method: "S256",
    state,
    nonce,
  });

  const response = NextResponse.redirect(url);
  const returnTo = safeReturnTo(request.nextUrl.searchParams.get("returnTo"));
  response.cookies.set(LOGIN_COOKIE, await seal({ verifier, state, nonce, returnTo }, s.sessionSecret, LOGIN_TIMEOUT), {
    httpOnly: true,
    sameSite: "lax", // Keycloak 導回 /auth/callback 是跨站的導頁，Strict 的話不會帶這個 cookie
    secure: isSecure(s),
    path: "/auth",
    maxAge: LOGIN_TIMEOUT,
  });
  return response;
}

/** 只接受站內的路徑，避免登入後被導到別的網站。 */
function safeReturnTo(value: string | null): string {
  if (!value || !value.startsWith("/") || value.startsWith("//") || value.startsWith("/\\") || value.startsWith("/auth/")) {
    return "/";
  }
  return value;
}
