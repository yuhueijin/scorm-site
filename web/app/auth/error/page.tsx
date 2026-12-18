import type { Metadata } from "next";
import { authSettings, AuthConfigError } from "@/lib/auth/config";

export const metadata: Metadata = { title: "無法登入｜SCORM 課程播放" };
export const dynamic = "force-dynamic";

const MESSAGES: Record<string, string> = {
  unavailable: "登入服務（OIDC）暫時連不上，請稍後再試。",
  expired: "登入花太久時間（超過 10 分鐘）或瀏覽器擋掉了 cookie，請重新登入。",
  denied: "登入服務沒有完成這次登入（可能按了取消，或帳號沒有權限使用這個網站）。",
  failed: "登入沒有完成，請重新登入。如果一直發生，請通知系統管理者查看網站的紀錄。",
};

type Props = { searchParams: Promise<{ reason?: string }> };

export default async function AuthErrorPage({ searchParams }: Props) {
  const { reason = "" } = await searchParams;
  let message = MESSAGES[reason] ?? MESSAGES.failed;
  if (reason === "config") {
    try {
      authSettings();
      message = MESSAGES.failed;
    } catch (e) {
      message = `登入設定不完整：${e instanceof AuthConfigError ? e.message : "請查看網站的紀錄"}。`;
    }
  }
  return (
    <main className="container">
      <section className="panel">
        <h1>無法登入</h1>
        <p className="notice notice-error">{message}</p>
        {(reason === "unavailable" || reason === "config") && (
          <p className="muted">
            系統管理者：測試階段可以先把網站與後端的 <code>AUTH_ENABLED</code> 都設成 <code>false</code>{" "}
            關閉登入，網站會改用「學員」欄位切換身分。
          </p>
        )}
        {/* 一般的連結：/auth/login 是 Route Handler，要整頁導過去 */}
        <a href="/auth/login" className="btn btn-primary">
          重新登入
        </a>
      </section>
    </main>
  );
}
