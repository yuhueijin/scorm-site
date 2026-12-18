// 上傳 SCORM 套件：不走 next.config.ts 的 rewrites。
// Next.js 轉送 rewrites 時會把請求內容整個讀進記憶體，超過 10 MB 就截斷，大套件會傳不上去。
// 這裡把瀏覽器送來的串流直接轉給後端，不佔記憶體。接 Keycloak 之後，在這裡加上 access token。
import { currentLearner, LEARNER_COOKIE } from "@/lib/api";

const API_URL = process.env.API_URL ?? "http://localhost:8081";

export const dynamic = "force-dynamic";

export async function POST(request: Request) {
  const learner = await currentLearner();
  const headers: Record<string, string> = {
    "content-type": request.headers.get("content-type") ?? "",
    cookie: `${LEARNER_COOKIE}=${learner}`,
  };
  // 讓後端照樣檢查是不是跨站送來的
  const site = request.headers.get("sec-fetch-site");
  if (site) headers["sec-fetch-site"] = site;

  const res = await fetch(`${API_URL}/api/packages`, {
    method: "POST",
    headers,
    body: request.body,
    duplex: "half", // 串流的 request body 必須設定
    cache: "no-store",
  } as RequestInit & { duplex: "half" });
  return passThrough(res);
}

export async function GET() {
  const learner = await currentLearner();
  const res = await fetch(`${API_URL}/api/packages`, {
    headers: { cookie: `${LEARNER_COOKIE}=${learner}` },
    cache: "no-store",
  });
  return passThrough(res);
}

function passThrough(res: Response) {
  const headers = new Headers();
  for (const name of ["content-type", "location"]) {
    const value = res.headers.get(name);
    if (value) headers.set(name, value);
  }
  return new Response(res.body, { status: res.status, headers });
}
