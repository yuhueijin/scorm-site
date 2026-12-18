// 課程列表與上傳。上傳不走 rewrites，也不經過 Proxy：兩者都會把請求內容讀進記憶體，超過 10 MB 就截斷，
// 大套件會傳不上去。這裡把瀏覽器送來的串流直接轉給後端，不佔記憶體。
import { callBackend, passThrough } from "@/lib/backend";

export const dynamic = "force-dynamic";

export async function GET(request: Request) {
  return passThrough(await callBackend(request, "/api/packages", { method: "GET" }));
}

export async function POST(request: Request) {
  return passThrough(await callBackend(request, "/api/packages", { method: "POST", body: true }));
}
