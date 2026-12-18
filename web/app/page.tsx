import Link from "next/link";
import { redirect } from "next/navigation";
import { getMe, listPackages } from "@/lib/api";
import { formatBytes, formatDate } from "@/lib/format";
import type { PackageSummary } from "@/lib/types";
import UploadForm from "./UploadForm";
import DeleteButton from "./DeleteButton";

export default async function HomePage() {
  const [packages, me] = await Promise.all([listPackages(), getMe()]);
  if (!me) redirect("/auth/login");
  return (
    <main className="container">
      {me.canManage && (
        <section className="panel">
          <h1>上傳 SCORM 課程</h1>
          <p className="muted">支援 SCORM 1.2 與 2004 的 zip 套件。上傳後檔案會解開放進 MinIO，馬上可以播放。</p>
          <UploadForm />
        </section>
      )}

      <section className="panel">
        <div className="panel-head">
          <h2>課程（{packages.length}）</h2>
          <span className="muted">進度顯示的是 {me.name}</span>
        </div>
        {packages.length === 0 ? (
          <p className="empty">{me.canManage ? "還沒有課程，先上傳一個 SCORM zip。" : "還沒有課程。"}</p>
        ) : (
          <div className="table-wrap">
            <table className="course-table">
              <thead>
                <tr>
                  <th>課程</th>
                  <th>版本</th>
                  <th>大小</th>
                  <th>上傳時間</th>
                  <th>我的進度</th>
                  <th aria-label="操作" />
                </tr>
              </thead>
              <tbody>
                {packages.map((p) => (
                  <tr key={p.id}>
                    <td>
                      <Link href={`/play/${p.id}`} className="course-title">
                        {p.title}
                      </Link>
                      {p.scoCount > 1 && <span className="muted"> · {p.scoCount} 個單元</span>}
                    </td>
                    <td>
                      <span className="badge">SCORM {p.version}</span>
                    </td>
                    <td className="num">
                      {formatBytes(p.totalBytes)}
                      <span className="muted"> · {p.fileCount} 個檔案</span>
                    </td>
                    <td>{formatDate(p.createdAt)}</td>
                    <td>
                      <ProgressCell p={p} />
                    </td>
                    <td className="actions">
                      <Link href={`/play/${p.id}`} className="btn btn-primary btn-small">
                        播放
                      </Link>
                      {me.canManage && <DeleteButton id={p.id} title={p.title} />}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </main>
  );
}

function ProgressCell({ p }: { p: PackageSummary }) {
  if (p.completedCount === p.scoCount) return <span className="status status-done">已完成</span>;
  if (p.startedCount === 0) return <span className="status">未開始</span>;
  return (
    <span className="status status-progress">
      進行中{p.scoCount > 1 && `（${p.completedCount}/${p.scoCount}）`}
    </span>
  );
}
