// 刪除課程（瀏覽器的刪除按鈕）。
import { callBackend, passThrough, problem } from "@/lib/backend";

export const dynamic = "force-dynamic";

type Params = { params: Promise<{ id: string }> };

export async function DELETE(request: Request, { params }: Params) {
  const { id } = await params;
  if (!/^\d+$/.test(id)) return problem(404, "找不到課程");
  return passThrough(await callBackend(request, `/api/packages/${id}`, { method: "DELETE" }));
}
