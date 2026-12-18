"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { statusLabel } from "@/lib/format";
import { problemMessage, type Launch, type PackageDetail, type Progress } from "@/lib/types";

/** scorm-again 的 API 物件裡，播放頁用到的部分。 */
type ScormApi = {
  loadFromJSON(json: Record<string, unknown>): void;
  on(event: string, callback: (element: string, value: unknown) => void): void;
  isInitialized(): boolean;
  isTerminated(): boolean;
  renderCommitCMI(terminateCommit: boolean): { cmi?: unknown };
};

/** 播放憑證 30 分鐘到期；播放中每 5 分鐘更新一次。 */
const PLAY_TOKEN_RENEW_MS = 5 * 60 * 1000;

/** 課程這次寫入的狀態與分數；scoId 標明是哪個單元的，切換單元後舊的不會套到新單元上。 */
type Live = { scoId?: number; status?: string; success?: string; score?: string };

/**
 * 播放器：
 * 1. 向後端取得這個 SCO 的學習紀錄與初始 cmi
 * 2. 取得播放憑證（Next.js 設成這門課路徑的 HttpOnly cookie），課程檔案才讀得到；之後定期更新
 * 3. 建立 scorm-again（1.2 掛在 window.API、2004 掛在 window.API_1484_11），載入上次的進度
 * 4. 把課程放進同網域的 iframe；課程往上層找到 API，呼叫 SetValue / Commit，scorm-again 把 cmi 回存到後端
 */
export default function Player({ pkg, learner }: { pkg: PackageDetail; learner: string }) {
  const firstUnfinished = pkg.scos.find((s) => !s.progress?.completedAt) ?? pkg.scos[0];
  const [scoId, setScoId] = useState(firstUnfinished.id);
  const [launch, setLaunch] = useState<Launch | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [live, setLive] = useState<Live>({});
  const [progress, setProgress] = useState<Record<number, Progress | null>>(() =>
    Object.fromEntries(pkg.scos.map((s) => [s.id, s.progress])),
  );
  // 「重新開啟」時加一，讓播放器重新建立；ended 記錄哪一次播放（單元:次數）被課程結束了
  const [run, setRun] = useState(0);
  const [ended, setEnded] = useState<string | null>(null);
  const current = pkg.scos.find((s) => s.id === scoId)!;
  const currentIndex = pkg.scos.indexOf(current);
  const next = pkg.scos[currentIndex + 1];
  const is12 = pkg.version === "1.2";
  const isEnded = ended === `${scoId}:${run}`;

  useEffect(() => {
    let cancelled = false;
    let api: ScormApi | null = null;
    let seq = 0;
    let commitUrl = "";
    let attemptId = 0;
    let renewedAt = 0;
    const globalName = is12 ? "API" : "API_1484_11";
    const w = window as unknown as Record<string, unknown>;

    // 播放中定期更新播放憑證；更新失敗就等下一輪再試（憑證 30 分鐘才到期，有好幾次機會）
    const renew = () => {
      if (!attemptId || cancelled) return;
      renewedAt = Date.now();
      renewPlayToken(attemptId).catch(() => {
        renewedAt = 0;
      });
    };
    // 分頁在背景時瀏覽器會放慢計時器，電腦睡眠時也不會跑；回到前景時超過 5 分鐘就馬上更新
    const onVisible = () => {
      if (document.visibilityState === "visible" && Date.now() - renewedAt >= PLAY_TOKEN_RENEW_MS) renew();
    };
    const renewTimer = window.setInterval(renew, PLAY_TOKEN_RENEW_MS);

    // 課程沒呼叫 Finish / Terminate 就被關掉（關分頁、切單元、回列表）時，用 sendBeacon 補送最後的 cmi。
    // 課程之後才在自己的 unload 呼叫 Terminate 的話，那一筆序號比較大，後端以它為準。
    const fallbackCommit = () => {
      try {
        if (!api || !api.isInitialized() || api.isTerminated()) return;
        const body = JSON.stringify({ seq: ++seq, kind: "fallback", cmi: api.renderCommitCMI(true).cmi });
        navigator.sendBeacon(commitUrl, new Blob([body], { type: "text/plain;charset=UTF-8" }));
      } catch {
        // 關頁中，沒辦法處理
      }
    };

    (async () => {
      const res = await fetch(`/api/scos/${scoId}/attempt`, { cache: "no-store" });
      if (!res.ok) throw new Error(await problemMessage(res));
      const l: Launch = await res.json();
      // 先拿到播放憑證，iframe 才能載入課程檔案
      await renewPlayToken(l.attemptId);
      if (cancelled) return;
      attemptId = l.attemptId;
      renewedAt = Date.now();
      const settings = {
        lmsCommitUrl: `/api/attempts/${l.attemptId}/commit`,
        // 課程設值後 15 秒沒再變動就自動回存，課程自己不呼叫 Commit 也不會丟進度
        autocommit: true,
        autocommitSeconds: 15,
        // 同步回存（SCORM 規範的行為）；課程呼叫 Terminate 時 scorm-again 會改用 sendBeacon
        useAsynchronousCommits: false,
        // 學習時間用實際經過的時間算（很多課程不回報 session_time），
        // 每次回存都帶 total_time（上次累計 + 這次經過的時間），中途關掉也不會歸零
        selfReportSessionTime: true,
        alwaysSendTotalTime: true,
        logLevel: 4,
        // 每次送出前包成 {seq, kind, cmi}；同步 XHR 與 sendBeacon 都會經過這裡
        requestHandler: (payload: { cmi?: unknown }, meta?: { isTerminateCommit?: boolean }) => ({
          seq: ++seq,
          kind: meta?.isTerminateCommit ? "terminate" : "commit",
          cmi: payload.cmi,
        }),
      };
      let created: ScormApi;
      if (l.version === "1.2") {
        const { Scorm12API } = await import("scorm-again/scorm12");
        created = new Scorm12API(settings as ConstructorParameters<typeof Scorm12API>[0]) as unknown as ScormApi;
      } else {
        const { Scorm2004API } = await import("scorm-again/scorm2004");
        created = new Scorm2004API(settings as ConstructorParameters<typeof Scorm2004API>[0]) as unknown as ScormApi;
      }
      if (cancelled) return;
      seq = l.commitSeq;
      commitUrl = settings.lmsCommitUrl;
      created.loadFromJSON(l.cmi);
      watch(created, is12, (change) => {
        setLive((prev) => (prev.scoId === scoId ? { ...prev, ...change } : { scoId, ...change }));
      });
      // 課程自己呼叫 LMSFinish / Terminate（例如按課程裡的「離開」）後，SCORM 連線就結束了，
      // 再操作課程也不會存。跟一般 LMS 一樣收起課程、顯示已結束。
      // 切換單元或離開頁面時課程也會呼叫，那時 scoId 或 run 已經變了，畫面不受影響。
      const key = `${scoId}:${run}`;
      created.on(is12 ? "LMSFinish" : "Terminate", () => {
        if (!cancelled) setEnded(key);
      });
      api = created;
      w[globalName] = created;
      setLaunch(l);
    })().catch((e: unknown) => {
      if (!cancelled) setError(e instanceof Error ? e.message : String(e));
    });

    window.addEventListener("pagehide", fallbackCommit);
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      cancelled = true;
      window.clearInterval(renewTimer);
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener("pagehide", fallbackCommit);
      fallbackCommit();
      if (w[globalName] === api) delete w[globalName];
    };
  }, [scoId, is12, run]);

  // 課程回報的狀態同步到單元列表（完成後打勾）
  // 完成的判斷跟後端一樣：1.2 是 completed / passed；2004 是 completed 且沒有回報 failed
  useEffect(() => {
    const id = live.scoId;
    if (id === undefined || (!live.status && !live.score)) return;
    setProgress((prev) => {
      const old = prev[id];
      const success = live.success ?? old?.successStatus;
      const done = is12
        ? live.status === "completed" || live.status === "passed"
        : live.status === "completed" && success !== "failed";
      return {
        ...prev,
        [id]: {
          completionStatus: live.status ?? old?.completionStatus ?? null,
          successStatus: success ?? null,
          scoreRaw: live.score ? Number(live.score) : (old?.scoreRaw ?? null),
          scoreScaled: old?.scoreScaled ?? null,
          totalTime: old?.totalTime ?? null,
          completedAt: old?.completedAt ?? (done ? new Date().toISOString() : null),
          updatedAt: new Date().toISOString(),
        },
      };
    });
  }, [live, is12]);

  function selectSco(id: number) {
    if (id === scoId) return;
    // 先拿掉 iframe（課程在 unload 時呼叫 Finish / Terminate，API 還在），再換單元
    setLaunch(null);
    setError(null);
    setScoId(id);
  }

  function reopen() {
    setLaunch(null);
    setError(null);
    setRun((r) => r + 1);
  }

  const shown = progress[scoId];
  const now = live.scoId === scoId ? live : {};
  const status = now.status ?? shown?.completionStatus ?? null;
  const score = now.score ?? (shown?.scoreRaw != null ? String(shown.scoreRaw) : null);

  return (
    <div className="player">
      <div className="player-bar">
        <Link href="/" className="btn btn-small">
          ← 課程列表
        </Link>
        <div className="player-title">
          <strong>{pkg.title}</strong>
          {pkg.scos.length > 1 && <span className="muted"> · {current.title}</span>}
        </div>
        <div className="player-status">
          <span className="badge">SCORM {pkg.version}</span>
          <span className={`status ${statusClass(status)}`}>{statusLabel(status)}</span>
          {score && <span className="muted">分數 {score}</span>}
          <span className="muted">學員 {learner}</span>
        </div>
      </div>
      <div className="player-body">
        {pkg.scos.length > 1 && (
          <nav className="sco-menu" aria-label="課程單元">
            <ol>
              {pkg.scos.map((s) => {
                const p = progress[s.id];
                const done = !!p?.completedAt;
                return (
                  <li key={s.id}>
                    <button
                      type="button"
                      className={s.id === scoId ? "active" : ""}
                      aria-current={s.id === scoId ? "true" : undefined}
                      onClick={() => selectSco(s.id)}
                    >
                      <span className={`dot ${done ? "dot-done" : p ? "dot-progress" : ""}`} aria-hidden />
                      <span>{s.title}</span>
                      <span className="sr-only">（{statusLabel(p?.completionStatus)}）</span>
                    </button>
                  </li>
                );
              })}
            </ol>
          </nav>
        )}
        <div className="stage">
          {error ? (
            <div className="stage-message notice notice-error">無法開始課程：{error}</div>
          ) : isEnded ? (
            <div className="ended">
              <h2>這次學習已結束</h2>
              <p>
                進度已經儲存：<span className={`status ${statusClass(status)}`}>{statusLabel(status)}</span>
                {score && <span className="muted">　分數 {score}</span>}
              </p>
              <div className="ended-actions">
                {next && (
                  <button type="button" className="btn btn-primary" onClick={() => selectSco(next.id)}>
                    下一個單元：{next.title}
                  </button>
                )}
                <button type="button" className={`btn${next ? "" : " btn-primary"}`} onClick={reopen}>
                  重新開啟
                </button>
                <Link href="/" className="btn">
                  回課程列表
                </Link>
              </div>
            </div>
          ) : launch ? (
            <iframe
              key={`${launch.attemptId}:${run}`}
              src={launch.launchUrl}
              title={current.title}
              allow="fullscreen; autoplay"
            />
          ) : (
            <div className="stage-message muted">載入課程中…</div>
          )}
        </div>
      </div>
    </div>
  );
}

/**
 * 取得（或更新）播放憑證。Next.js 把憑證設成只在 /scorm-content/{課程 id}/ 生效的 HttpOnly cookie，
 * 這裡拿不到憑證本身；後端讀課程檔案時每次都會檢查。
 */
async function renewPlayToken(attemptId: number) {
  const res = await fetch(`/api/attempts/${attemptId}/play-token`, { method: "POST", cache: "no-store" });
  if (!res.ok) throw new Error(await problemMessage(res));
}

/** 監聽課程寫入的狀態與分數，顯示在上方。 */
function watch(api: ScormApi, is12: boolean, onChange: (c: Live) => void) {
  if (is12) {
    api.on("LMSSetValue.cmi.core.lesson_status", (_e, v) => onChange({ status: String(v) }));
    api.on("LMSSetValue.cmi.core.score.raw", (_e, v) => onChange({ score: String(v) }));
  } else {
    api.on("SetValue.cmi.completion_status", (_e, v) => onChange({ status: String(v) }));
    api.on("SetValue.cmi.success_status", (_e, v) => onChange({ success: String(v) }));
    api.on("SetValue.cmi.score.raw", (_e, v) => onChange({ score: String(v) }));
  }
}

function statusClass(status: string | null) {
  if (status === "completed" || status === "passed") return "status-done";
  if (status === "failed") return "status-failed";
  if (status && status !== "not attempted") return "status-progress";
  return "";
}
