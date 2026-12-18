"use server";

import { cookies } from "next/headers";
import { revalidatePath } from "next/cache";
import { authEnabled } from "@/lib/auth/config";
import { LEARNER_COOKIE, LEARNER_PATTERN } from "@/lib/backend";

/** 切換目前學員（登入關閉時用；登入開啟時身分來自 token，這裡不做事）。 */
export async function switchLearner(formData: FormData) {
  if (authEnabled()) return;
  const learner = String(formData.get("learner") ?? "").trim();
  if (!LEARNER_PATTERN.test(learner)) return;
  (await cookies()).set(LEARNER_COOKIE, learner, {
    httpOnly: true,
    sameSite: "lax",
    path: "/",
    maxAge: 60 * 60 * 24 * 30,
  });
  revalidatePath("/", "layout");
}
