"use client";

import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api } from "@/lib/api";

type Overview = {
  from: string; to: string;
  metrics: { logEvents: number; errorEvents: number; affectedUsers: number };
  issues: { unresolved: number; critical: number };
  trend: { timestamp: string; logs: number; errors: number }[];
  recentIssues: { id: string; title: string; status: string; severity: string; environment: string; occurrenceCount: number; lastSeenAt: string }[];
};

const ranges: Record<string, number> = { "1h": 3_600_000, "24h": 86_400_000, "7d": 604_800_000, "30d": 2_592_000_000 };

export function OverviewDashboard({ projectId, projectName, onOpenIssues }: { projectId: string; projectName: string; onOpenIssues: () => void }) {
  const [range, setRange] = useState("24h");
  const [environment, setEnvironment] = useState("");
  const [service, setService] = useState("");
  const [anchor, setAnchor] = useState(() => Date.now());
  useEffect(() => { const timer = window.setInterval(() => setAnchor(Date.now()), 15_000); return () => window.clearInterval(timer); }, []);
  const overview = useQuery({
    queryKey: ["overview", projectId, range, environment, service, anchor],
    queryFn: () => {
      const params = new URLSearchParams({ projectId, from: new Date(anchor - ranges[range]).toISOString(), to: new Date(anchor).toISOString() });
      if (environment) params.set("environment", environment);
      if (service) params.set("service", service);
      return api<Overview>(`/overview?${params}`);
    },
    retry: 1,
  });
  const data = overview.data;
  const maxBucket = Math.max(1, ...(data?.trend.map((bucket) => bucket.logs + bucket.errors) ?? []));
  return <div className="workspace-content overview-page">
    <div className="page-intro"><p className="eyebrow">APPLICATION / OVERVIEW</p><h1>Overview</h1><p>Live telemetry for {projectName}.</p></div>
    <div className="overview-filters">
      <label>TIME RANGE<select value={range} onChange={(event) => setRange(event.target.value)}><option value="1h">Last hour</option><option value="24h">Last 24 hours</option><option value="7d">Last 7 days</option><option value="30d">Last 30 days</option></select></label>
      <label>ENVIRONMENT<select value={environment} onChange={(event) => setEnvironment(event.target.value)}><option value="">All environments</option><option value="development">Development</option><option value="staging">Staging</option><option value="production">Production</option></select></label>
      <label>SERVICE<input value={service} onChange={(event) => setService(event.target.value)} placeholder="All services" maxLength={120} /></label>
      <button className="text-button" onClick={() => setAnchor(Date.now())}>Refresh</button>
    </div>
    {overview.isPending && <p className="muted">Loading overview…</p>}
    {overview.isError && <p className="form-error" role="alert">{overview.error.message}</p>}
    {data && <>
      <div className="overview-metrics">
        <Metric label="Log events" value={data.metrics.logEvents} />
        <Metric label="Errors" value={data.metrics.errorEvents} />
        <Metric label="Unresolved issues" value={data.issues.unresolved} />
        <Metric label="Critical issues" value={data.issues.critical} />
        <Metric label="Affected users" value={data.metrics.affectedUsers} />
      </div>
      <section className="content-section overview-trend"><div className="section-heading"><div><h2>Event volume</h2><p>Logs and exceptions over the selected period</p></div><span className="section-count">LIVE · 15 SEC</span></div>
        {data.trend.length === 0 ? <div className="empty-state"><strong>No telemetry in this range</strong><p>Send logs or errors to see activity here.</p></div> : <div className="overview-chart" aria-label="Event volume by time interval">{data.trend.map((bucket) => <div key={bucket.timestamp} className="overview-bar-slot" title={`${new Date(bucket.timestamp).toLocaleString()} · ${bucket.logs} logs · ${bucket.errors} errors`}><div className="overview-bar" style={{ height: `${Math.max(2, (bucket.logs + bucket.errors) / maxBucket * 100)}%` }}><span className="overview-error-segment" style={{ height: `${bucket.logs + bucket.errors ? bucket.errors / (bucket.logs + bucket.errors) * 100 : 0}%` }} /></div></div>)}</div>}
        <div className="overview-legend"><span>● Logs</span><span>● Errors</span></div>
      </section>
      <section className="content-section"><div className="section-heading"><div><h2>Recent issues</h2><p>Most recently observed in this range</p></div><button className="text-button" onClick={onOpenIssues}>View all issues →</button></div>
        {data.recentIssues.length === 0 ? <div className="empty-state"><strong>No issues in this range</strong><p>Captured exceptions will appear here.</p></div> : data.recentIssues.map((issue) => <button key={issue.id} className="overview-issue" onClick={onOpenIssues}><span className="issue-status">{issue.severity}</span><span className="issue-title">{issue.title}<small>{issue.environment} · {issue.status}</small></span><span>{issue.occurrenceCount} events</span></button>)}
      </section>
    </>}
  </div>;
}

function Metric({ label, value }: { label: string; value: number }) {
  return <div className="overview-metric"><span>{label}</span><strong>{value.toLocaleString()}</strong></div>;
}
