// 頁面的登入檢查（Next.js 16 的 Proxy，以前叫 Middleware）。登入關閉（AUTH_ENABLED 不是 true）時什麼都不做。
// - 沒登入：導去 /auth/login，登入完回到原本的頁面。
// - access token 快到期：先換新的，寫回 cookie，頁面（Server Component）拿到的就是新的。
// 只管頁面。/api 的 Route Handler 自己換 token（lib/backend.ts）。特別是上傳不能經過 Proxy：
// Proxy 會把請求內容讀進記憶體，超過 10 MB 就截斷（proxyClientMaxBodySize）。
import { NextResponse, type NextRequest } from "next/server";
import { authEnabled, authSettings, AuthConfigError, isSecure } from "@/lib/auth/config";
import { refreshIfNeeded } from "@/lib/auth/oidc";
import { readSession, writeSession } from "@/lib/auth/session";

export async function proxy(request: NextRequest) {
  if (!authEnabled()) return NextResponse.next();

  let s;
  try {
    s = authSettings();
  } catch (e) {
    if (e instanceof AuthConfigError) return NextResponse.redirect(new URL("/auth/error?reason=config", request.url));
    throw e;
  }
  const returnTo = request.nextUrl.pathname + request.nextUrl.search;
  const login = `${s.appUrl}/auth/login?returnTo=${encodeURIComponent(returnTo)}`;

  const session = await readSession(request.cookies, s.sessionSecret);
  if (!session) return NextResponse.redirect(login);

  const fresh = await refreshIfNeeded(session);
  if (fresh === session) return NextResponse.next();
  if (!fresh) {
    const response = NextResponse.redirect(login);
    await writeSession(request.cookies, response.cookies, null, s.sessionSecret, isSecure(s));
    return response;
  }

  // 新的 token 同時給這次的頁面（改請求的 cookie）與瀏覽器（Set-Cookie）
  const pending: Parameters<SetCookie>[] = [];
  await writeSession(request.cookies, { set: (...args: Parameters<SetCookie>) => pending.push(args) }, fresh,
    s.sessionSecret, isSecure(s));
  for (const [name, value, options] of pending) {
    if (options.maxAge > 0) request.cookies.set(name, value);
    else request.cookies.delete(name);
  }
  const response = NextResponse.next({ request: { headers: request.headers } });
  for (const [name, value, options] of pending) response.cookies.set(name, value, options);
  return response;
}

type SetCookie = Parameters<typeof writeSession>[1]["set"];

export const config = {
  // 不管：/api（Route Handler 自己處理）、/auth（登入流程）、/scorm-content（播放憑證）、Next.js 的靜態檔
  matcher: ["/((?!api/|auth/|scorm-content/|_next/|favicon\\.ico).*)"],
};
