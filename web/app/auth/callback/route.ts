// 登入完成：Keycloak 帶著 code 導回這裡。核對 state、nonce、PKCE 後換成 token，加密存進 session cookie。
import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";
import { authEnabled, authSettings, AuthConfigError, isSecure, LOGIN_COOKIE } from "@/lib/auth/config";
import { oidcConfig, sessionFrom } from "@/lib/auth/oidc";
import { unseal, writeSession } from "@/lib/auth/session";

export const dynamic = "force-dynamic";

type LoginState = { verifier: string; state: string; nonce: string; returnTo: string };

export async function GET(request: NextRequest) {
  if (!authEnabled()) return NextResponse.redirect(new URL("/", request.url));
  let s;
  try {
    s = authSettings();
  } catch (e) {
    if (e instanceof AuthConfigError) return NextResponse.redirect(new URL("/auth/error?reason=config", request.url));
    throw e;
  }
  const fail = (reason: string) => {
    const response = NextResponse.redirect(`${s.appUrl}/auth/error?reason=${reason}`);
    response.cookies.set(LOGIN_COOKIE, "", { path: "/auth", maxAge: 0 });
    return response;
  };

  const error = request.nextUrl.searchParams.get("error");
  if (error) {
    console.warn("登入服務回傳錯誤：", error, request.nextUrl.searchParams.get("error_description") ?? "");
    return fail("denied");
  }
  const login = await unseal<LoginState>(request.cookies.get(LOGIN_COOKIE)?.value, s.sessionSecret);
  if (!login) return fail("expired");

  let config;
  try {
    config = await oidcConfig();
  } catch (e) {
    console.error("讀不到 OIDC 設定：", e instanceof Error ? e.message : e);
    return fail("unavailable");
  }

  let tokens;
  try {
    // redirect_uri 由這個網址去掉 query 得到，要跟登入時給的一樣，所以用 APP_URL 組，不用容器內看到的網址
    const currentUrl = new URL(`${s.appUrl}/auth/callback${request.nextUrl.search}`);
    tokens = await client.authorizationCodeGrant(config, currentUrl, {
      pkceCodeVerifier: login.verifier,
      expectedState: login.state,
      expectedNonce: login.nonce,
    });
  } catch (e) {
    console.error("換 token 失敗：", e instanceof Error ? e.message : e);
    return fail("failed");
  }

  const response = NextResponse.redirect(`${s.appUrl}${login.returnTo}`);
  response.cookies.set(LOGIN_COOKIE, "", { path: "/auth", maxAge: 0 });
  await writeSession(request.cookies, response.cookies, sessionFrom(tokens), s.sessionSecret, isSecure(s));
  return response;
}
