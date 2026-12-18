// 後端 API 的資料型別（對應 api 的 Views.java、AttemptService.Launch）

export type PackageSummary = {
  id: number;
  title: string;
  version: "1.2" | "2004";
  scoCount: number;
  fileCount: number;
  totalBytes: number;
  createdAt: string;
  startedCount: number;
  completedCount: number;
};

export type Progress = {
  completionStatus: string | null;
  successStatus: string | null;
  scoreRaw: number | null;
  scoreScaled: number | null;
  totalTime: string | null;
  completedAt: string | null;
  updatedAt: string | null;
};

export type ScoView = {
  id: number;
  identifier: string;
  title: string;
  launchHref: string;
  progress: Progress | null;
};

export type PackageDetail = {
  id: number;
  title: string;
  version: "1.2" | "2004";
  originalFilename: string;
  fileCount: number;
  totalBytes: number;
  createdAt: string;
  scos: ScoView[];
};

export type Launch = {
  attemptId: number;
  packageId: number;
  scoId: number;
  version: "1.2" | "2004";
  launchUrl: string;
  commitSeq: number;
  cmi: Record<string, unknown>;
};

/** 目前的使用者（GET /api/me）。 */
export type Me = {
  learnerId: string;
  name: string;
  /** 能不能上傳、刪除課程 */
  canManage: boolean;
  /** 後端有沒有開啟登入驗證 */
  authEnabled: boolean;
};

/** 後端錯誤是 ProblemDetail（RFC 9457）；取出給使用者看的說明。 */
export async function problemMessage(res: Response): Promise<string> {
  try {
    const body = await res.json();
    if (body && typeof body.detail === "string") return body.detail;
  } catch {
    // 不是 JSON
  }
  return `伺服器回應 HTTP ${res.status}`;
}
