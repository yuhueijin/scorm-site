// 進度回存（scorm-again 的同步 XHR 與關頁時的 sendBeacon）。body 原樣轉給後端：
// sendBeacon 送的是 text/plain，後端自己讀原始內容。
import { callBackend, passThrough, problem } from "@/lib/backend";

export const dynamic = "force-dynamic";

type Params = { params: Promise<{ attemptId: string }> };

export async function POST(request: Request, { params }: Params) {
  const { attemptId } = await params;
  if (!/^\d+$/.test(attemptId)) return problem(404, "找不到這筆學習紀錄");
  return passThrough(await callBackend(request, `/api/attempts/${attemptId}/commit`, { method: "POST", body: true }));
}
