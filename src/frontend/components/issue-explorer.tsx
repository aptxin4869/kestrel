"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api, json } from "@/lib/api";
import { IssueWorkflow } from "@/components/issue-workflow";
import type { IssueWorkflowData } from "@/components/issue-workflow";

type Issue = IssueWorkflowData & {
  id: string; title: string; environment: string; exceptionType: string; status: string;
  severity: string; occurrenceCount: number; firstSeenAt: string; lastSeenAt: string;
  occurrences?: { id: string; timestamp: string; event: { service: string; message: string; frames: { file: string; function: string; line?: number }[]; traceId: string; release: string } }[];
};

export function IssueExplorer({ projectId, projectName, canEdit }: { projectId: string; projectName: string; canEdit: boolean }) {
  const client = useQueryClient();
  const [status, setStatus] = useState("");
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const list = useQuery({ queryKey: ["issues", projectId, status], queryFn: () => api<Issue[]>(`/issues?${new URLSearchParams({ projectId, ...(status ? { status } : {}) })}`), refetchInterval: 10000 });
  const detail = useQuery({ queryKey: ["issue", projectId, selectedId], queryFn: () => api<Issue>(`/issues/${selectedId}?projectId=${projectId}`), enabled: !!selectedId });
  const update = useMutation({
    mutationFn: (next: string) => api<Issue>(`/issues/${selectedId}?projectId=${projectId}`, json("PATCH", { status: next })),
    onSuccess: () => { client.invalidateQueries({ queryKey: ["issues", projectId] }); client.invalidateQueries({ queryKey: ["issue", projectId, selectedId] }); },
  });
  return <div className="workspace-content">
    <div className="page-intro"><p className="eyebrow">APPLICATION / ERRORS</p><h1>Issues</h1><p>Grouped exceptions from {projectName}.</p></div>
    <div className="issue-toolbar"><label>Status <select value={status} onChange={(event) => setStatus(event.target.value)}><option value="">All</option><option>NEW</option><option>ONGOING</option><option>RESOLVED</option><option>IGNORED</option></select></label><button className="text-button" onClick={() => list.refetch()}>Refresh</button></div>
    {list.isPending && <p className="muted">Loading issues…</p>}
    {list.isError && <p className="form-error" role="alert">{list.error.message}</p>}
    {list.data?.length === 0 && <div className="empty-state"><strong>No issues found</strong><p>Errors sent by an application will appear here.</p></div>}
    <div className="issue-list">{list.data?.map((issue) => <button key={issue.id} className={`issue-row ${selectedId === issue.id ? "selected" : ""}`} onClick={() => setSelectedId(issue.id)}><span className="issue-status">{issue.status}</span><span className="issue-title">{issue.title}<small>{issue.environment} · {issue.exceptionType}</small></span><span>{issue.occurrenceCount} events</span><time>{new Date(issue.lastSeenAt).toLocaleString()}</time></button>)}</div>
    {selectedId && <section className="issue-detail"><div className="section-heading"><h2>Issue detail</h2><button className="text-button" onClick={() => setSelectedId(null)}>Close</button></div>
      {detail.isPending && <p className="muted">Loading issue…</p>}{detail.isError && <p className="form-error" role="alert">{detail.error.message}</p>}
      {detail.data && <><h3>{detail.data.title}</h3><p>{detail.data.status} · {detail.data.severity} · {detail.data.environment}</p><p>First seen {new Date(detail.data.firstSeenAt).toLocaleString()} · Last seen {new Date(detail.data.lastSeenAt).toLocaleString()}</p>{canEdit && <div className="issue-actions">{["NEW", "ONGOING", "RESOLVED", "IGNORED"].filter((next) => next !== detail.data.status).map((next) => <button key={next} className="text-button" disabled={update.isPending} onClick={() => update.mutate(next)}>{next}</button>)}</div>}{update.isError && <p className="form-error">{update.error.message}</p>}<IssueWorkflow issue={detail.data} projectId={projectId} canEdit={canEdit} /><h4>Recent occurrences</h4><ul>{detail.data.occurrences?.map((event) => <li key={event.id}><strong>{new Date(event.timestamp).toLocaleString()} · {event.event.service}</strong><p>{event.event.message}</p>{event.event.traceId && <p>Trace: <code>{event.event.traceId}</code></p>}{event.event.release && <p>Release: {event.event.release}</p>}<pre>{event.event.frames.map((frame) => `${frame.function} (${frame.file}:${frame.line ?? "?"})`).join("\n")}</pre></li>)}</ul></>}
    </section>}
  </div>;
}
