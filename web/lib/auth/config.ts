// 登入（OIDC）的設定，都從環境變數讀（執行時讀，不在 build 時寫死）。
// AUTH_ENABLED 不是 "true" 就不登入：學員身分改用 cookie「learner」切換，測試階段 Keycloak 接不上時網站照樣能用。
// 後端的 AUTH_ENABLED 要設成一樣（docker-compose.yml 用同一個變數）。

export const SESSION_COOKIE = "scorm_session";
/** 登入途中（還沒回到 /auth/callback）暫存 state、nonce、PKCE verifier 的 cookie。 */
export const LOGIN_COOKIE = "scorm_login";
/** 登入後最久可以用多久（之後要重新登入）；實際上 Keycloak 的 SSO session 先到期就先失效。 */
export const SESSION_MAX_AGE = 12 * 60 * 60;

export function authEnabled(): boolean {
  return process.env.AUTH_ENABLED === "true";
}

export type AuthSettings = {
  /** OIDC issuer，跟 token 的 iss 完全一樣，例如 https://sso.example.com/realms/xxx */
  issuer: string;
  /** 伺服器端連 issuer 的另一個位址；只有本機 docker（瀏覽器與容器用不同網址連 Keycloak）需要 */
  issuerInternalUrl: string;
  clientId: string;
  /** 空的就當 public client（只靠 PKCE） */
  clientSecret: string;
  scope: string;
  /** 加密 session cookie 的金鑰，至少 32 個字元 */
  sessionSecret: string;
  /** 網站對外的網址，例如 https://scorm.example.com；登入完成的 redirect_uri 由它組成 */
  appUrl: string;
};

export class AuthConfigError extends Error {}

export function authSettings(): AuthSettings {
  const env = (name: string) => (process.env[name] ?? "").trim();
  const settings: AuthSettings = {
    issuer: env("AUTH_ISSUER"),
    issuerInternalUrl: env("AUTH_ISSUER_INTERNAL_URL"),
    clientId: env("AUTH_CLIENT_ID"),
    clientSecret: env("AUTH_CLIENT_SECRET"),
    scope: env("AUTH_SCOPE") || "openid profile email",
    sessionSecret: env("AUTH_SESSION_SECRET"),
    appUrl: env("APP_URL").replace(/\/+$/, ""),
  };
  const missing = [
    ["AUTH_ISSUER", settings.issuer],
    ["AUTH_CLIENT_ID", settings.clientId],
    ["AUTH_SESSION_SECRET", settings.sessionSecret],
    ["APP_URL", settings.appUrl],
  ]
    .filter(([, value]) => !value)
    .map(([name]) => name);
  if (missing.length > 0) {
    throw new AuthConfigError(`開啟登入（AUTH_ENABLED=true）時要設定 ${missing.join("、")}`);
  }
  if (settings.sessionSecret.length < 32) {
    throw new AuthConfigError("AUTH_SESSION_SECRET 至少要 32 個字元");
  }
  return settings;
}

/** 網站是 https 時 cookie 才加 Secure（本機是 http）。 */
export function isSecure(settings: AuthSettings): boolean {
  return settings.appUrl.startsWith("https://");
}
