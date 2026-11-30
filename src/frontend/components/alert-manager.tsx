"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { FormEvent, useState } from "react";
import { api, json } from "@/lib/api";

type Rule = { id: string; name: string; type: string; threshold: number; windowMinutes: number; cooldownSeconds: number; telegramChatId: string; enabled: boolean; createdAt: string };
type Alert = { id: string; ruleId: string; ruleName: string; status: string; triggeredAt: string; deliveryStatus: string | null; deliveryAttempts: number; deliveryError: string | null };

export function AlertManager({ projectId, projectName, canManage, canAcknowledge }: { projectId: string; projectName: string; canManage: boolean; canAcknowledge: boolean }) {
  const client = useQueryClient();
  const [error, setError] = useState("");
  const rules = useQuery({ queryKey: ["alert-rules", projectId], queryFn: () => api<Rule[]>(`/alerts/rules?projectId=${projectId}`) });
  const history = useQuery({ queryKey: ["alert-history", projectId], queryFn: () => api<Alert[]>(`/alerts/history?projectId=${projectId}`), refetchInterval: 10_000 });
  const refresh = () => { client.invalidateQueries({ queryKey: ["alert-rules", projectId] }); client.invalidateQueries({ queryKey: ["alert-history", projectId] }); };
  const create = useMutation({ mutationFn: (input: Omit<Rule, "id" | "type" | "createdAt">) => api<Rule>(`/alerts/rules?projectId=${projectId}`, json("POST", input)), onSuccess: refresh });
  const update = useMutation({ mutationFn: (rule: Rule) => api<Rule>(`/alerts/rules/${rule.id}?projectId=${projectId}`, json("PATCH", { name: rule.name, threshold: rule.threshold, windowMinutes: rule.windowMinutes, cooldownSeconds: rule.cooldownSeconds, telegramChatId: rule.telegramChatId, enabled: !rule.enabled })), onSuccess: refresh });
  const acknowledge = useMutation({ mutationFn: (id: string) => api<Alert>(`/alerts/history/${id}/acknowledge?projectId=${projectId}`, { method: "POST" }), onSuccess: refresh });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    create.mutate({ name: String(values.get("name")), threshold: Number(values.get("threshold")), windowMinutes: Number(values.get("windowMinutes")), cooldownSeconds: Number(values.get("cooldownSeconds")), telegramChatId: String(values.get("telegramChatId")), enabled: true }, {
      onSuccess: () => { form.reset(); setError(""); },
      onError: (cause) => setError(cause instanceof Error ? cause.message : "Could not create alert rule"),
    });
  }

  return <div className="workspace-content">
    <div className="page-intro"><p className="eyebrow">APPLICATION / ALERTS</p><h1>Alerts</h1><p>Watch error volume for {projectName} and notify your team.</p></div>
    <section className="content-section"><div className="section-heading"><div><h2>Rules</h2><p>Each rule checks the number of errors in a rolling window.</p></div><span className="section-count">{rules.data?.length ?? 0} RULES</span></div>
      {rules.isPending && <p className="muted">Loading rules…</p>}{rules.isError && <p className="form-error" role="alert">{rules.error.message}</p>}
      {rules.data?.length === 0 && <div className="empty-state"><strong>No rules yet</strong><p>Create a rule to watch error volume.</p></div>}
      {rules.data?.map((rule) => <div className="alert-rule" key={rule.id}><div><strong>{rule.name}</strong><p>{rule.threshold} errors in {rule.windowMinutes} min · {rule.cooldownSeconds} sec cooldown · Telegram chat {rule.telegramChatId}</p></div><span className="issue-status">{rule.enabled ? "ENABLED" : "PAUSED"}</span>{canManage && <button className="text-button" disabled={update.isPending} onClick={() => update.mutate(rule)}>{rule.enabled ? "Pause" : "Enable"}</button>}</div>)}
      {canManage && <form className="alert-rule-form" onSubmit={submit}><h3>New error count rule</h3><div className="alert-form-grid"><label>NAME<input name="name" required maxLength={160} placeholder="Checkout error spike" /></label><label>ERROR THRESHOLD<input name="threshold" type="number" min={1} max={100000} defaultValue={5} required /></label><label>WINDOW (MINUTES)<input name="windowMinutes" type="number" min={1} max={60} defaultValue={5} required /></label><label>COOLDOWN (SECONDS)<input name="cooldownSeconds" type="number" min={0} max={86400} defaultValue={300} required /></label><label>TELEGRAM CHAT ID<input name="telegramChatId" pattern="-?[0-9]{1,20}" required placeholder="-1001234567890" /></label></div>{(error || update.error) && <p className="form-error" role="alert">{error || update.error?.message}</p>}<button className="primary-button" disabled={create.isPending}>Create rule</button><p className="muted">Telegram delivery requires a bot token configured on the server.</p></form>}
    </section>
    <section className="content-section"><div className="section-heading"><div><h2>History</h2><p>Recent triggers and delivery results</p></div><span className="section-count">LAST 100</span></div>
      {history.isPending && <p className="muted">Loading history…</p>}{history.isError && <p className="form-error" role="alert">{history.error.message}</p>}
      {history.data?.length === 0 && <div className="empty-state"><strong>No alerts triggered</strong><p>Matching error activity will appear here.</p></div>}
      {history.data?.map((alert) => <div className="alert-history-row" key={alert.id}><div><strong>{alert.ruleName}</strong><p>{new Date(alert.triggeredAt).toLocaleString()} · Delivery {alert.deliveryStatus?.toLowerCase() ?? "pending"}{alert.deliveryError ? ` (${alert.deliveryError})` : ""}</p></div><span className="issue-status">{alert.status}</span>{canAcknowledge && alert.status === "TRIGGERED" && <button className="text-button" disabled={acknowledge.isPending} onClick={() => acknowledge.mutate(alert.id)}>Acknowledge</button>}</div>)}
      {acknowledge.error && <p className="form-error" role="alert">{acknowledge.error.message}</p>}
    </section>
  </div>;
}
