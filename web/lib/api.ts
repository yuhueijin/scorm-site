// 伺服器端（Server Component、Server Action）呼叫後端用。瀏覽器端的呼叫走 next.config.ts 的 rewrites。
import { cookies } from "next/headers";
import type { PackageDetail, PackageSummary } from "./types";

export const API_URL = process.env.API_URL ?? "http://localhost:8081";

export const LEARNER_COOKIE = "learner";
/** 播放憑證的 cookie 名稱；後端 PlayTokens.COOKIE 讀的就是它。 */
export const PLAY_COOKIE = "scorm_play";
export const DEFAULT_LEARNER = "demo";
export const LEARNER_PATTERN = /^[A-Za-z0-9._@-]{1,64}$/;

export async function currentLearner(): Promise<string> {
  const value = (await cookies()).get(LEARNER_COOKIE)?.value;
  return value && LEARNER_PATTERN.test(value) ? value : DEFAULT_LEARNER;
}

async function backend(path: string): Promise<Response> {
  const learner = await currentLearner();
  return fetch(API_URL + path, {
    cache: "no-store",
    headers: { cookie: `${LEARNER_COOKIE}=${learner}` },
  });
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
