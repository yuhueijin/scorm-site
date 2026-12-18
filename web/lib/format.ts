const dateFormat = new Intl.DateTimeFormat("zh-TW", {
  timeZone: "Asia/Taipei",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
});

export function formatDate(iso: string | null): string {
  return iso ? dateFormat.format(new Date(iso)) : "";
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  return `${(bytes / 1024 / 1024 / 1024).toFixed(2)} GB`;
}

const STATUS: Record<string, string> = {
  "not attempted": "未開始",
  incomplete: "進行中",
  completed: "已完成",
  passed: "通過",
  failed: "未通過",
  browsed: "已瀏覽",
  unknown: "進行中",
};

export function statusLabel(status: string | null | undefined): string {
  if (!status) return "未開始";
  return STATUS[status] ?? status;
}
