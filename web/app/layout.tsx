import type { Metadata } from "next";
import type { ReactNode } from "react";
import Link from "next/link";
import { currentLearner } from "@/lib/api";
import { switchLearner } from "./actions";
import "./globals.css";

export const metadata: Metadata = { title: "SCORM 課程播放" };

export default async function RootLayout({ children }: { children: ReactNode }) {
  const learner = await currentLearner();
  return (
    <html lang="zh-Hant">
      <body>
        <header className="site-header">
          <Link href="/" className="brand">
            SCORM 課程播放
          </Link>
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
        </header>
        {children}
      </body>
    </html>
  );
}
