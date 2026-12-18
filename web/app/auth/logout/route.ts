// 登出：清掉 session cookie，再到 Keycloak 結束 SSO session，最後回到 /auth/logged-out。
// Keycloak 連不上時只清本機的 cookie。
import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";
import { authEnabled, authSettings, isSecure } from "@/lib/auth/config";
import { oidcConfig } from "@/lib/auth/oidc";
import { readSession, writeSession } from "@/lib/auth/session";

export const dynamic = "force-dynamic";

export async function POST(request: NextRequest) {
  if (!authEnabled() || request.headers.get("sec-fetch-site") === "cross-site") {
    return NextResponse.redirect(new URL("/", request.url), 303);
  }
  let s;
  try {
    s = authSettings();
  } catch {
    return NextResponse.redirect(new URL("/auth/error?reason=config", request.url), 303);
  }
  const session = await readSession(request.cookies, s.sessionSecret);
  let target = `${s.appUrl}/auth/logged-out`;
  if (session?.idToken) {
    try {
      const config = await oidcConfig();
      if (config.serverMetadata().end_session_endpoint) {
        target = client.buildEndSessionUrl(config, {
          id_token_hint: session.idToken,
          post_logout_redirect_uri: target,
        }).href;
      }
    } catch (e) {
      console.warn("登出時讀不到 OIDC 設定，只清掉網站的登入狀態：", e instanceof Error ? e.message : e);
    }
  }
  const response = NextResponse.redirect(target, 303);
  await writeSession(request.cookies, response.cookies, null, s.sessionSecret, isSecure(s));
  return response;
}
