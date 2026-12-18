// 播放憑證：向後端取得這門課的短效憑證，設成只在 /scorm-content/{課程 id}/ 生效的 HttpOnly cookie。
// 憑證本身不回給瀏覽器的 JavaScript（課程裡的程式也讀不到），後端每次讀課程檔案都會檢查。
// 播放頁開始學習時呼叫一次，之後每 5 分鐘呼叫一次來更新。
import { NextResponse, type NextRequest } from "next/server";
import { PLAY_COOKIE } from "@/lib/api";
import { callBackend, passThrough, problem } from "@/lib/backend";

export const dynamic = "force-dynamic";

type PlayToken = { token: string; packageId: number; contentPath: string; expiresAt: string };

export async function POST(request: NextRequest, { params }: { params: Promise<{ attemptId: string }> }) {
  const { attemptId } = await params;
  if (!/^\d+$/.test(attemptId)) {
    return problem(404, "找不到這筆學習紀錄");
  }
  const res = await callBackend(request, `/api/attempts/${attemptId}/play-token`, { method: "POST" });
  if (!res.ok) return passThrough(res);

  const t: PlayToken = await res.json();
  const response = NextResponse.json({ expiresAt: t.expiresAt }, { headers: { "cache-control": "no-store" } });
  response.cookies.set({
    name: PLAY_COOKIE,
    value: t.token,
    path: t.contentPath, // 只送給這門課的檔案，其他課、其他頁面都收不到
    httpOnly: true,
    sameSite: "strict",
    secure: isHttps(request),
    maxAge: Math.max(0, Math.floor((Date.parse(t.expiresAt) - Date.now()) / 1000)),
  });
  return response;
}

/** 本機是 http；正式環境在 ingress 終止 TLS，靠 x-forwarded-proto 判斷。 */
function isHttps(request: NextRequest) {
  return request.nextUrl.protocol === "https:" || request.headers.get("x-forwarded-proto") === "https";
}
