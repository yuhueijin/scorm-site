"use client";

import { useState } from "react";
import { useRouter } from "next/navigation";
import { problemMessage } from "@/lib/types";

export default function DeleteButton({ id, title }: { id: number; title: string }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);

  async function onClick() {
    if (!confirm(`確定刪除「${title}」？\nMinIO 裡的課程檔案和所有學員的學習紀錄都會一起刪除。`)) return;
    setBusy(true);
    try {
      const res = await fetch(`/api/packages/${id}`, { method: "DELETE" });
      if (!res.ok) alert(`刪除失敗：${await problemMessage(res)}`);
      router.refresh();
    } finally {
      setBusy(false);
    }
  }

  return (
    <button type="button" className="btn btn-small btn-danger" onClick={onClick} disabled={busy}>
      {busy ? "刪除中…" : "刪除"}
    </button>
  );
}
