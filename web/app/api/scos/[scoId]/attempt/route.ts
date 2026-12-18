// 開始學習（播放頁）：取得學習紀錄與初始 cmi。
import { callBackend, passThrough, problem } from "@/lib/backend";

export const dynamic = "force-dynamic";

type Params = { params: Promise<{ scoId: string }> };

export async function GET(request: Request, { params }: Params) {
  const { scoId } = await params;
  if (!/^\d+$/.test(scoId)) return problem(404, "找不到這個單元");
  return passThrough(await callBackend(request, `/api/scos/${scoId}/attempt`, { method: "GET" }));
}
