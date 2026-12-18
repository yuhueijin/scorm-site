// 伺服器端呼叫後端（Server Component、Route Handler 用；瀏覽器不直接連後端）。
// 登入開啟時帶 Authorization: Bearer <access token>，關閉時帶 cookie learner。
import { cookies } from "next/headers";
import { authEnabled, authSettings, isSecure } from "./auth/config";
import { refreshIfNeeded } from "./auth/oidc";
import { readSession, writeSession } from "./auth/session";

export const API_URL = process.env.API_URL ?? "http://localhost:8081";

export const LEARNER_COOKIE = "learner";
export const DEFAULT_LEARNER = "demo";
export const LEARNER_PATTERN = /^[A-Za-z0-9._@-]{1,64}$/;

/** 登入關閉時，目前選的學員（cookie learner）。 */
export async function currentLearner(): Promise<string> {
  const value = (await cookies()).get(LEARNER_COOKIE)?.value;
  return value && LEARNER_PATTERN.test(value) ? value : DEFAULT_LEARNER;
}

/**
 * 呼叫後端要帶的身分。沒登入（或登入已過期）回 null。
 * refresh=true 時 access token 快到期就先換新的並寫回 cookie，只能在 Route Handler 用
 * （Server Component 不能寫 cookie；頁面的 token 由 proxy.ts 先換好）。
 */
export async function backendHeaders(refresh: boolean): Promise<Headers | null> {
  const headers = new Headers();
  if (!authEnabled()) {
    headers.set("cookie", `${LEARNER_COOKIE}=${await currentLearner()}`);
    return headers;
  }
  const s = authSettings();
  const store = await cookies();
  let session = await readSession(store, s.sessionSecret);
  if (session && refresh) {
    const fresh = await refreshIfNeeded(session);
    if (fresh !== session) await writeSession(store, store, fresh, s.sessionSecret, isSecure(s));
    session = fresh;
  }
  if (!session) return null;
  headers.set("authorization", `Bearer ${session.accessToken}`);
  return headers;
}

/** Server Component 用：沒登入回 null。 */
export async function serverFetch(path: string): Promise<Response | null> {
  const headers = await backendHeaders(false);
  if (!headers) return null;
  return fetch(API_URL + path, { headers, cache: "no-store" });
}

/**
 * Route Handler 用：把瀏覽器的請求轉給後端，加上身分。body=true 時把請求內容串流過去（不讀進記憶體）。
 * 回傳後端的回應；沒登入回 401、連不到後端回 502（都是 ProblemDetail）。
 */
export async function callBackend(
  request: Request,
  path: string,
  init: { method: string; body?: boolean },
): Promise<Response> {
  const headers = await backendHeaders(true);
  if (!headers) return problem(401, "登入已過期，請重新整理頁面再登入一次");
  // 讓後端照樣檢查是不是跨站送來的
  const site = request.headers.get("sec-fetch-site");
  if (site) headers.set("sec-fetch-site", site);
  const contentType = request.headers.get("content-type");
  if (init.body && contentType) headers.set("content-type", contentType);
  try {
    return await fetch(API_URL + path, {
      method: init.method,
      headers,
      body: init.body ? request.body : undefined,
      duplex: "half", // 串流的 request body 必須設定
      cache: "no-store",
    } as RequestInit & { duplex: "half" });
  } catch (e) {
    console.error(`連不到後端 ${path}：`, e instanceof Error ? e.message : e);
    return problem(502, "連不到後端服務，請稍後再試");
  }
}

/** 把後端的回應原樣交給瀏覽器（只留需要的標頭）。 */
export function passThrough(res: Response): Response {
  const headers = new Headers();
  for (const name of ["content-type", "location", "cache-control"]) {
    const value = res.headers.get(name);
    if (value) headers.set(name, value);
  }
  return new Response(res.body, { status: res.status, headers });
}

const TITLES: Record<number, string> = { 401: "Unauthorized", 404: "Not Found", 502: "Bad Gateway" };

export function problem(status: number, detail: string): Response {
  return Response.json(
    { type: "about:blank", title: TITLES[status] ?? "Error", status, detail },
    { status, headers: { "content-type": "application/problem+json" } },
  );
}
