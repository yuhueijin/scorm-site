import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { currentLearner, getPackage } from "@/lib/api";
import Player from "./Player";

type Props = { params: Promise<{ id: string }> };

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const pkg = await getPackage((await params).id);
  return { title: pkg ? `${pkg.title}｜SCORM 課程播放` : "找不到課程" };
}

export default async function PlayPage({ params }: Props) {
  const { id } = await params;
  const [pkg, learner] = await Promise.all([getPackage(id), currentLearner()]);
  if (!pkg) notFound();
  // 切換學員時整個播放器重新建立，不會沿用上一個人的 SCORM API
  return <Player key={learner} pkg={pkg} learner={learner} />;
}
