import type { Metadata } from "next";

export const metadata: Metadata = { title: "已登出｜SCORM 課程播放" };

export default function LoggedOutPage() {
  return (
    <main className="container">
      <section className="panel">
        <h1>已登出</h1>
        <p className="muted">網站與登入服務的登入狀態都已清除。</p>
        <a href="/auth/login" className="btn btn-primary">
          重新登入
        </a>
      </section>
    </main>
  );
}
