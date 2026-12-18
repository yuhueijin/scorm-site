"use client";

import { useRef, useState, type DragEvent, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { formatBytes } from "@/lib/format";

type State =
  | { phase: "idle" }
  | { phase: "uploading"; percent: number }
  | { phase: "processing" }
  | { phase: "done"; message: string; id: number }
  | { phase: "error"; message: string };

/** 用 XMLHttpRequest 上傳，才拿得到上傳進度（fetch 沒有）。 */
export default function UploadForm() {
  const router = useRouter();
  const inputRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [dragging, setDragging] = useState(false);
  const [state, setState] = useState<State>({ phase: "idle" });
  const busy = state.phase === "uploading" || state.phase === "processing";

  function pick(f: File | undefined | null) {
    if (!f) return;
    setFile(f);
    setState({ phase: "idle" });
  }

  function onDrop(e: DragEvent) {
    e.preventDefault();
    setDragging(false);
    if (!busy) pick(e.dataTransfer.files?.[0]);
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (!file || busy) return;
    const form = new FormData();
    form.append("file", file);
    if (title.trim()) form.append("title", title.trim());

    const xhr = new XMLHttpRequest();
    xhr.open("POST", "/api/packages");
    xhr.upload.onprogress = (ev) => {
      if (!ev.lengthComputable) return;
      if (ev.loaded >= ev.total) setState({ phase: "processing" });
      else setState({ phase: "uploading", percent: Math.floor((ev.loaded / ev.total) * 100) });
    };
    xhr.onload = () => {
      let body: { id?: number; title?: string; detail?: string; scos?: unknown[] } = {};
      try {
        body = JSON.parse(xhr.responseText);
      } catch {
        // 不是 JSON（例如轉送逾時的錯誤頁）
      }
      if (xhr.status === 201 && body.id) {
        const units = body.scos && body.scos.length > 1 ? `，共 ${body.scos.length} 個單元` : "";
        setState({ phase: "done", id: body.id, message: `已上傳「${body.title}」${units}。` });
        setFile(null);
        setTitle("");
        if (inputRef.current) inputRef.current.value = "";
        router.refresh();
      } else {
        setState({ phase: "error", message: body.detail ?? `上傳失敗（HTTP ${xhr.status}）` });
      }
    };
    xhr.onerror = () => setState({ phase: "error", message: "網路錯誤，上傳沒有完成。" });
    setState({ phase: "uploading", percent: 0 });
    xhr.send(form);
  }

  return (
    <form onSubmit={onSubmit} className="upload-form">
      <label
        className={`dropzone${dragging ? " dragging" : ""}${busy ? " disabled" : ""}`}
        onDragOver={(e) => {
          e.preventDefault();
          if (!busy) setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={onDrop}
      >
        <input
          ref={inputRef}
          type="file"
          name="file"
          accept=".zip,application/zip,application/x-zip-compressed"
          disabled={busy}
          onChange={(e) => pick(e.target.files?.[0])}
        />
        {file ? (
          <span>
            <strong>{file.name}</strong>
            <span className="muted">（{formatBytes(file.size)}）</span>
          </span>
        ) : (
          <span>
            把 SCORM zip 拖到這裡，或<span className="link">選擇檔案</span>
          </span>
        )}
      </label>

      <div className="upload-row">
        <input
          type="text"
          className="text-input"
          placeholder="課程名稱（不填就用 manifest 裡的名稱）"
          value={title}
          maxLength={300}
          disabled={busy}
          onChange={(e) => setTitle(e.target.value)}
        />
        <button type="submit" className="btn btn-primary" disabled={!file || busy}>
          {busy ? "上傳中…" : "上傳"}
        </button>
      </div>

      {state.phase === "uploading" && (
        <div className="progress" role="progressbar" aria-valuenow={state.percent} aria-valuemin={0} aria-valuemax={100}>
          <div className="progress-bar" style={{ width: `${state.percent}%` }} />
          <span>上傳中 {state.percent}%</span>
        </div>
      )}
      {state.phase === "processing" && (
        <p className="notice">檔案已送出，伺服器正在解壓並放進 MinIO…</p>
      )}
      {state.phase === "done" && (
        <p className="notice notice-ok">
          {state.message} <a href={`/play/${state.id}`}>馬上播放</a>
        </p>
      )}
      {state.phase === "error" && <p className="notice notice-error">{state.message}</p>}
    </form>
  );
}
