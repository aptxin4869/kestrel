"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { FormEvent, useState } from "react";
import { api, json } from "@/lib/api";

type Assignee = { userId: string; displayName: string };
type Comment = { id: string; body: string; authorName: string; createdAt: string };
type History = { action: string; actorName: string | null; before: Record<string, unknown> | null; after: Record<string, unknown> | null; createdAt: string };
export type IssueWorkflowData = { id: string; severity: string; assignee: Assignee | null; affectedUsers: number; comments: Comment[]; history: History[] };

export function IssueWorkflow({ issue, projectId, canEdit }: { issue: IssueWorkflowData; projectId: string; canEdit: boolean }) {
  const client = useQueryClient();
  const [comment, setComment] = useState("");
  const assignees = useQuery({ queryKey: ["issue-assignees", projectId], queryFn: () => api<Assignee[]>(`/issues/assignees?projectId=${projectId}`), enabled: canEdit });
  const refresh = () => {
    client.invalidateQueries({ queryKey: ["issue", projectId, issue.id] });
    client.invalidateQueries({ queryKey: ["issues", projectId] });
  };
  const severity = useMutation({ mutationFn: (value: string) => api(`/issues/${issue.id}/severity?projectId=${projectId}`, json("PATCH", { severity: value })), onSuccess: refresh });
  const assignment = useMutation({
    mutationFn: (userId: string) => userId
      ? api(`/issues/${issue.id}/assignment?projectId=${projectId}`, json("PUT", { userId }))
      : api(`/issues/${issue.id}/assignment?projectId=${projectId}`, { method: "DELETE" }),
    onSuccess: refresh,
  });
  const addComment = useMutation({ mutationFn: (body: string) => api(`/issues/${issue.id}/comments?projectId=${projectId}`, json("POST", { body })), onSuccess: () => { setComment(""); refresh(); } });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (comment.trim()) addComment.mutate(comment.trim());
  }

  return <div className="issue-workflow">
    <p>{issue.affectedUsers} affected users</p>
    <div className="issue-workflow-fields">
      <label>Severity <select value={issue.severity} disabled={!canEdit || severity.isPending} onChange={(event) => severity.mutate(event.target.value)}>{["CRITICAL", "HIGH", "MEDIUM", "LOW"].map((item) => <option key={item}>{item}</option>)}</select></label>
      <label>Assignee <select value={issue.assignee?.userId ?? ""} disabled={!canEdit || assignment.isPending || assignees.isPending} onChange={(event) => assignment.mutate(event.target.value)}><option value="">Unassigned</option>{assignees.data?.map((person) => <option key={person.userId} value={person.userId}>{person.displayName}</option>)}</select></label>
    </div>
    {(severity.error || assignment.error || addComment.error || assignees.error) && <p className="form-error" role="alert">{(severity.error || assignment.error || addComment.error || assignees.error)?.message}</p>}
    <h4>Comments</h4>
    {canEdit && <form className="issue-comment-form" onSubmit={submit}><label htmlFor="issue-comment">Add comment</label><textarea id="issue-comment" value={comment} maxLength={10000} onChange={(event) => setComment(event.target.value)} required /><button className="primary-button" disabled={addComment.isPending || !comment.trim()}>Post comment</button></form>}
    {issue.comments.length === 0 && <p>No comments yet.</p>}
    <ul className="issue-comments">{issue.comments.map((entry) => <li key={entry.id}><strong>{entry.authorName}</strong> · {new Date(entry.createdAt).toLocaleString()}<p>{entry.body}</p></li>)}</ul>
    <h4>History</h4>
    {issue.history.length === 0 && <p>No changes yet.</p>}
    <ul className="issue-history">{issue.history.map((entry, index) => <li key={`${entry.createdAt}-${index}`}><strong>{entry.action.replaceAll(".", " ")}</strong> · {entry.actorName ?? "System"} · {new Date(entry.createdAt).toLocaleString()}</li>)}</ul>
  </div>;
}
