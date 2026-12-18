// Server Component 讀後端資料用。
import { cache } from "react";
import { authEnabled } from "./auth/config";
import { serverFetch } from "./backend";
import type { Me, PackageDetail, PackageSummary } from "./types";

/** 播放憑證的 cookie 名稱；後端 PlayTokens.COOKIE 讀的就是它。 */
export const PLAY_COOKIE = "scorm_play";

/**
 * 目前的使用者。沒登入回 null（頁面由 proxy.ts 先導去登入，通常不會遇到）。
 * 同一次請求裡只問後端一次。
 */
export const getMe = cache(async (): Promise<Me | null> => {
  const res = await serverFetch("/api/me");
  if (!res) return null;
  if (res.status === 401) {
    if (!authEnabled()) {
      throw new Error("後端開啟了登入驗證，網站沒有：前後端的 AUTH_ENABLED 要設成一樣");
    }
    return null;
  }
  if (!res.ok) throw new Error(`讀取使用者失敗（HTTP ${res.status}）`);
  const me: Me = await res.json();
  if (me.authEnabled !== authEnabled()) {
    // 網站開了、後端沒開：後端會相信 cookie 裡的學員代號，誰都能冒用別人，不能繼續
    throw new Error("網站與後端的登入設定不一致：前後端的 AUTH_ENABLED 要設成一樣");
  }
  return me;
});

async function backend(path: string): Promise<Response> {
  const res = await serverFetch(path);
  if (!res) throw new Error("登入已過期，請重新整理頁面");
  return res;
}

export async function listPackages(): Promise<PackageSummary[]> {
  const res = await backend("/api/packages");
  if (!res.ok) throw new Error(`讀取課程列表失敗（HTTP ${res.status}）`);
  return res.json();
}

export async function getPackage(id: string): Promise<PackageDetail | null> {
  if (!/^\d+$/.test(id)) return null;
  const res = await backend(`/api/packages/${id}`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`讀取課程失敗（HTTP ${res.status}）`);
  return res.json();
}
