// OIDC 用戶端（openid-client）。只在伺服器端用：瀏覽器拿不到任何 token。
import * as client from "openid-client";
import { authSettings, type AuthSettings } from "./config";
import type { Session } from "./session";

/** 連 Keycloak 的逾時（秒）。連不上時要很快回錯誤頁，不能讓頁面一直轉。 */
const TIMEOUT_SECONDS = 5;
/** access token 剩不到這麼多秒就先換新的 */
const REFRESH_MARGIN_SECONDS = 60;

let discovered: Promise<client.Configuration> | null = null;

/**
 * 讀 OIDC 設定（/.well-known/openid-configuration）。成功才記住，失敗的話下次再試，
 * 所以 Keycloak 恢復後不用重開 Next.js。
 *
 * fresh：不用記住的設定，重新讀一次。開始登入時用：記住的設定不代表 Keycloak 現在連得上，
 * 照舊導過去的話，Keycloak 停掉時使用者只會看到瀏覽器的「無法連線」。
 */
export function oidcConfig(options: { fresh?: boolean } = {}): Promise<client.Configuration> {
  if (options.fresh) discovered = null;
  if (!discovered) {
    const s = authSettings();
    discovered = client
      .discovery(
        new URL(s.issuer),
        s.clientId,
        s.clientSecret || undefined,
        s.clientSecret ? client.ClientSecretPost(s.clientSecret) : client.None(),
        {
          timeout: TIMEOUT_SECONDS,
          [client.customFetch]: internalFetch(s),
          // 本機的 Keycloak 是 http；正式環境一律 https
          execute: s.issuer.startsWith("http://") ? [client.allowInsecureRequests] : [],
        },
      )
      .catch((e: unknown) => {
        discovered = null;
        throw e;
      });
  }
  return discovered;
}

/**
 * 本機 docker：瀏覽器用 localhost 連 Keycloak，容器裡要用服務名稱（AUTH_ISSUER_INTERNAL_URL）。
 * OIDC 設定與 token 的 iss 都是瀏覽器用的網址，這裡只在伺服器端發請求時換成容器內的位址。
 */
function internalFetch(s: AuthSettings): client.CustomFetch {
  // openid-client 的 body 型別（Uint8Array）比 fetch 宣告的寬，實際上 fetch 都收
  if (!s.issuerInternalUrl) return (url, options) => fetch(url, options as RequestInit);
  const from = new URL(s.issuer).origin;
  const to = new URL(s.issuerInternalUrl).origin;
  return (url, options) => fetch(url.startsWith(from) ? to + url.slice(from.length) : url, options as RequestInit);
}

export function redirectUri(s: AuthSettings): string {
  return `${s.appUrl}/auth/callback`;
}

export function sessionFrom(tokens: client.TokenEndpointResponse & client.TokenEndpointResponseHelpers, previous?: Session): Session {
  return {
    accessToken: tokens.access_token,
    expiresAt: Math.floor(Date.now() / 1000) + (tokens.expiresIn() ?? 300),
    // refresh 時 Keycloak 會給新的 refresh token；沒給就沿用舊的
    refreshToken: tokens.refresh_token ?? previous?.refreshToken,
    idToken: tokens.id_token ?? previous?.idToken,
  };
}

/**
 * access token 快到期就用 refresh token 換新的。回傳原本的 session（還沒到期）、新的 session，
 * 或 null（換不到：refresh token 過期、被撤銷，或 Keycloak 連不上），這時要重新登入。
 */
export async function refreshIfNeeded(session: Session): Promise<Session | null> {
  if (session.expiresAt - Date.now() / 1000 > REFRESH_MARGIN_SECONDS) return session;
  if (!session.refreshToken) return null;
  try {
    const tokens = await client.refreshTokenGrant(await oidcConfig(), session.refreshToken);
    return sessionFrom(tokens, session);
  } catch (e) {
    console.warn("更新 access token 失敗，要重新登入：", e instanceof Error ? e.message : e);
    return null;
  }
}
