import type { Metadata } from "next";
import type { ReactNode } from "react";
import Link from "next/link";
import { getMe } from "@/lib/api";
import { authEnabled } from "@/lib/auth/config";
import { currentLearner } from "@/lib/backend";
import { switchLearner } from "./actions";
import "./globals.css";

export const metadata: Metadata = { title: "SCORM 課程播放" };

export default async function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="zh-Hant">
      <body>
        <header className="site-header">
          <Link href="/" className="brand">
            SCORM 課程播放
          </Link>
          {authEnabled() ? <SignedIn /> : <LearnerSwitcher learner={await currentLearner()} />}
        </header>
        {children}
      </body>
    </html>
  );
}

/** 登入開啟：顯示名稱與登出。讀不到使用者（沒登入、後端連不上）就不顯示，錯誤交給頁面處理。 */
async function SignedIn() {
  const me = await getMe().catch(() => null);
  if (!me) return null;
  return (
    <form action="/auth/logout" method="post" className="learner-form">
      <span title={`學員代號 ${me.learnerId}`}>{me.name}</span>
      <button type="submit" className="btn btn-small">
        登出
      </button>
    </form>
  );
}

/** 登入關閉（測試階段）：用學員代號切換身分。 */
function LearnerSwitcher({ learner }: { learner: string }) {
  return (
    <form action={switchLearner} className="learner-form">
      <label htmlFor="learner">學員</label>
      <input
        id="learner"
        name="learner"
        defaultValue={learner}
        key={learner}
        pattern="[A-Za-z0-9._@\-]{1,64}"
        title="英數字與 . _ @ -，最多 64 字"
        required
        size={10}
      />
      <button type="submit" className="btn btn-small">
        切換
      </button>
    </form>
  );
}
