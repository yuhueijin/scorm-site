"use client";

export default function ErrorPage({ error, reset }: { error: Error; reset: () => void }) {
  return (
    <main className="container">
      <section className="panel">
        <h1>出了點問題</h1>
        <p className="notice notice-error">{error.message || "無法連到後端服務。"}</p>
        <button type="button" className="btn" onClick={reset}>
          重試
        </button>
      </section>
    </main>
  );
}
