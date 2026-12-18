import type { NextConfig } from "next";

// 後端位址。rewrites 在 build 時寫進設定，所以 Docker 映像檔要在 build 時就給 API_URL。
const apiUrl = process.env.API_URL ?? "http://localhost:8081";

const nextConfig: NextConfig = {
  output: "standalone",
  reactStrictMode: true,
  poweredByHeader: false,
  async rewrites() {
    return [
      // 瀏覽器呼叫的 API（刪除、開始學習、進度回存）由 Next.js 轉給後端，瀏覽器不直接連後端。
      // 上傳例外：rewrites 會把請求內容讀進記憶體且上限 10 MB，改由 app/api/packages/route.ts 串流轉送。
      { source: "/api/:path*", destination: `${apiUrl}/api/:path*` },
      // 課程檔案必須跟播放頁同網域，課程才找得到上層視窗的 SCORM API（window.API / API_1484_11）
      { source: "/scorm-content/:path*", destination: `${apiUrl}/scorm-content/:path*` },
    ];
  },
};

export default nextConfig;
