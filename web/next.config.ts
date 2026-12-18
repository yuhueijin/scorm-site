import type { NextConfig } from "next";

// 後端位址。rewrites 在 build 時寫進設定，所以 Docker 映像檔要在 build 時就給 API_URL。
const apiUrl = process.env.API_URL ?? "http://localhost:8081";

const nextConfig: NextConfig = {
  output: "standalone",
  reactStrictMode: true,
  poweredByHeader: false,
  async rewrites() {
    return [
      // 瀏覽器呼叫的 API 由 Next.js 轉給後端，瀏覽器不直接連後端。只轉列出來的這幾支（白名單），
      // 其他後端 API 瀏覽器碰不到。特別是播放憑證（/api/attempts/{id}/play-token）不能轉：
      // 它由 app/api/attempts/[attemptId]/play-token/route.ts 處理，憑證只放進 HttpOnly cookie，
      // 直接轉給後端的話，憑證會出現在回應裡，課程的 JavaScript 也拿得到。
      // （這種 rewrites 比動態路由先比對，用 /api/:path* 會蓋掉上面那個 route handler。）
      // 上傳（POST /api/packages）與課程列表（GET /api/packages）由 app/api/packages/route.ts 串流轉送。
      { source: "/api/packages/:id", destination: `${apiUrl}/api/packages/:id` }, // 刪除課程
      { source: "/api/scos/:scoId/attempt", destination: `${apiUrl}/api/scos/:scoId/attempt` }, // 開始學習
      { source: "/api/attempts/:attemptId/commit", destination: `${apiUrl}/api/attempts/:attemptId/commit` }, // 進度回存
      // 課程檔案必須跟播放頁同網域，課程才找得到上層視窗的 SCORM API（window.API / API_1484_11）
      { source: "/scorm-content/:path*", destination: `${apiUrl}/scorm-content/:path*` },
    ];
  },
};

export default nextConfig;
