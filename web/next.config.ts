import type { NextConfig } from "next";

// 後端位址。rewrites 在 build 時寫進設定，所以 Docker 映像檔要在 build 時就給 API_URL。
// 登入設定（AUTH_*）不在這裡，執行時才讀，同一個映像檔可以開關登入。
const apiUrl = process.env.API_URL ?? "http://localhost:8081";

const nextConfig: NextConfig = {
  output: "standalone",
  reactStrictMode: true,
  poweredByHeader: false,
  async rewrites() {
    return [
      // 瀏覽器呼叫的 API 都由 app/api/**/route.ts 轉給後端，由它們加上登入身分（access token）。
      // 不要在這裡加 /api 的 rewrites：rewrites 帶不了 token，而且這種 rewrites 比動態路由先比對，
      // 會蓋掉 route handler（例如播放憑證的 route handler，憑證就會直接出現在回應裡）。
      // 課程檔案必須跟播放頁同網域，課程才找得到上層視窗的 SCORM API（window.API / API_1484_11）
      { source: "/scorm-content/:path*", destination: `${apiUrl}/scorm-content/:path*` },
    ];
  },
};

export default nextConfig;
