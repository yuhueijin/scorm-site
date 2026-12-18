"use server";

import { cookies } from "next/headers";
import { revalidatePath } from "next/cache";
import { LEARNER_COOKIE, LEARNER_PATTERN } from "@/lib/api";

/** 切換目前學員（還沒接登入前的替代做法；接 Keycloak 後拿掉）。 */
export async function switchLearner(formData: FormData) {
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
