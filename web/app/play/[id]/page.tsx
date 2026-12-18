import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { getMe, getPackage } from "@/lib/api";
import Player from "./Player";

type Props = { params: Promise<{ id: string }> };

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const pkg = await getPackage((await params).id);
  return { title: pkg ? `${pkg.title}｜SCORM 課程播放` : "找不到課程" };
}

export default async function PlayPage({ params }: Props) {
  const { id } = await params;
  const [pkg, me] = await Promise.all([getPackage(id), getMe()]);
  if (!me) redirect(`/auth/login?returnTo=${encodeURIComponent(`/play/${id}`)}`);
  if (!pkg) notFound();
  // 換人時整個播放器重新建立，不會沿用上一個人的 SCORM API
  return <Player key={me.learnerId} pkg={pkg} learner={me.name} />;
}
