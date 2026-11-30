"use client";

import { useQuery } from "@tanstack/react-query";
import { FormEvent, useEffect, useState } from "react";
import { api, apiEnvelope } from "@/lib/api";

type LogEntry = {
  id: string;
  timestamp: string;
  receivedAt: string;
  environment: string;
  service: string;
  level: string;
  message: string;
  traceId: string;
  spanId: string;
  requestId: string;
  userId: string;
  attributes: Record<string, unknown>;
  resource: Record<string, unknown>;
};

const ranges: Record<string, number> = { "15m": 15 * 60_000, "1h": 60 * 60_000, "24h": 24 * 60 * 60_000, "7d": 7 * 24 * 60 * 60_000 };

export function LogExplorer({ projectId, projectName }: { projectId: string; projectName: string }) {
  const [range, setRange] = useState("1h");
  const [environment, setEnvironment] = useState("");
  const [level, setLevel] = useState("");
  const [service, setService] = useState("");
  const [text, setText] = useState("");
  const [live, setLive] = useState(true);
  const [anchor, setAnchor] = useState(() => Date.now());
  const [cursors, setCursors] = useState<(string | null)[]>([null]);
  const [page, setPage] = useState(0);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [copyState, setCopyState] = useState("");

  useEffect(() => {
    setSelectedId(new URLSearchParams(window.location.search).get("log"));
  }, []);
  useEffect(() => {
    if (!live || page !== 0) return;
    const timer = window.setInterval(() => setAnchor(Date.now()), 5_000);
    return () => window.clearInterval(timer);
  }, [live, page]);

  const cursor = cursors[page];
  const logs = useQuery({
    queryKey: ["logs", projectId, range, environment, level, service, text, cursor, anchor],
    queryFn: () => {
      const now = new Date(anchor);
      const params = new URLSearchParams({
        projectId,
        from: new Date(now.getTime() - ranges[range]).toISOString(),
        to: now.toISOString(),
        limit: "50",
      });
      if (environment) params.set("environment", environment);
      if (level) params.set("level", level);
      if (service) params.set("service", service);
      if (text) params.set("text", text);
      if (cursor) params.set("cursor", cursor);
      return apiEnvelope<LogEntry[]>(`/logs?${params}`);
    },
    retry: 1,
  });
  const detail = useQuery({
    queryKey: ["log", projectId, selectedId],
    queryFn: () => api<LogEntry>(`/logs/${selectedId}?projectId=${projectId}`),
    enabled: Boolean(selectedId),
    retry: false,
  });

  function resetPages() {
    setCursors([null]);
    setPage(0);
    setAnchor(Date.now());
  }

  function selectLog(id: string | null) {
    setSelectedId(id);
    setCopyState("");
    const url = new URL(window.location.href);
    if (id) url.searchParams.set("log", id);
    else url.searchParams.delete("log");
    window.history.replaceState({}, "", url);
  }

  function applySearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const values = new FormData(event.currentTarget);
    setService(String(values.get("service") ?? "").trim());
    setText(String(values.get("text") ?? "").trim());
    resetPages();
  }

  async function copyLog() {
    if (!detail.data) return;
    try { await navigator.clipboard.writeText(JSON.stringify(detail.data, null, 2)); setCopyState("Copied"); }
    catch { setCopyState("Copy failed"); }
  }

  return (
    <div className="workspace-content">
      <div className="page-intro log-intro"><div><p className="eyebrow">APPLICATION / LOGS</p><h1>Log explorer</h1><p>Search events from {projectName} by time, service, level, and message.</p></div><div className={`live-status ${live ? "is-live" : ""}`}><span className="connection-dot" /> {live ? "Live · 5s refresh" : "Paused"}</div></div>
      <section className="content-section log-section">
        <div className="log-toolbar">
          <label>ENVIRONMENT<select value={environment} onChange={(event) => { setEnvironment(event.target.value); resetPages(); }}><option value="">All environments</option><option value="production">Production</option><option value="staging">Staging</option><option value="development">Development</option></select></label>
          <label>LEVEL<select value={level} onChange={(event) => { setLevel(event.target.value); resetPages(); }}><option value="">All levels</option>{["TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL"].map((item) => <option value={item} key={item}>{item}</option>)}</select></label>
          <label>TIME RANGE<select value={range} onChange={(event) => { setRange(event.target.value); resetPages(); }}>{Object.keys(ranges).map((item) => <option key={item} value={item}>Last {item}</option>)}</select></label>
          <button className="secondary-button" onClick={() => { setLive(!live); setAnchor(Date.now()); }}>{live ? "Pause" : "Resume"}</button>
        </div>
        <form className="log-search" onSubmit={applySearch}><label>SEARCH MESSAGE<input name="text" defaultValue={text} placeholder="Search log text" maxLength={200} /></label><label>SERVICE<input name="service" defaultValue={service} placeholder="checkout-api" maxLength={120} /></label><button className="primary-button">Apply filters</button></form>
        <div className="log-results-heading"><span>{logs.isFetching ? "Refreshing…" : `${logs.data?.data.length ?? 0} results`}</span><span>Newest first</span></div>
        {logs.isPending && <div className="empty-state">Loading logs…</div>}
        {logs.isError && <div className="empty-state form-error" role="alert">{logs.error.message} <button className="text-button" onClick={() => logs.refetch()}>Retry</button></div>}
        {logs.data?.data.length === 0 && <div className="empty-state"><strong>No logs in this view</strong><p>Adjust the filters or send a log with a project API key.</p></div>}
        {logs.data && logs.data.data.length > 0 && <div className="table-wrap"><table className="log-table"><thead><tr><th>Time</th><th>Level</th><th>Service</th><th>Message</th></tr></thead><tbody>{logs.data.data.map((log) => <tr key={log.id} className={selectedId === log.id ? "selected" : ""} onClick={() => selectLog(log.id)}><td><button className="row-button" onClick={() => selectLog(log.id)}>{new Date(log.timestamp).toLocaleTimeString()}</button></td><td><span className={`level-badge level-${log.level.toLowerCase()}`}>{log.level}</span></td><td>{log.service}</td><td className="log-message" title={log.message}>{log.message}</td></tr>)}</tbody></table></div>}
        {logs.data && <div className="log-pagination"><button className="text-button" disabled={page === 0} onClick={() => setPage(page - 1)}>← Previous</button><span>Page {page + 1}</span><button className="text-button" disabled={!logs.data.page?.nextCursor} onClick={() => { const next = logs.data?.page?.nextCursor; if (!next) return; setCursors((current) => [...current.slice(0, page + 1), next]); setPage(page + 1); }}>Next →</button></div>}
      </section>

      {selectedId && <div className="detail-backdrop" onClick={() => selectLog(null)}><aside className="log-detail" aria-label="Log detail" onClick={(event) => event.stopPropagation()}><div className="detail-header"><div><p className="eyebrow">LOG DETAIL</p><h2>Event context</h2></div><button className="text-button" onClick={() => selectLog(null)} aria-label="Close log detail">Close ×</button></div>{detail.isPending && <p className="muted">Loading event…</p>}{detail.isError && <p className="form-error" role="alert">{detail.error.message}</p>}{detail.data && <><div className="detail-summary"><span className={`level-badge level-${detail.data.level.toLowerCase()}`}>{detail.data.level}</span><span>{new Date(detail.data.timestamp).toLocaleString()}</span><p>{detail.data.message}</p></div><dl className="detail-grid"><div><dt>Service</dt><dd>{detail.data.service}</dd></div><div><dt>Environment</dt><dd>{detail.data.environment}</dd></div><div><dt>Trace ID</dt><dd><code>{detail.data.traceId || "—"}</code></dd></div><div><dt>Request ID</dt><dd><code>{detail.data.requestId || "—"}</code></dd></div></dl><div className="detail-code-head"><h3>Attributes</h3><button className="secondary-button" onClick={copyLog}>Copy log</button></div><pre className="json-viewer">{JSON.stringify(detail.data.attributes, null, 2)}</pre><h3>Resource</h3><pre className="json-viewer">{JSON.stringify(detail.data.resource, null, 2)}</pre><span className="muted" aria-live="polite">{copyState}</span></>}</aside></div>}
    </div>
  );
}
