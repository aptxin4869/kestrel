"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { FormEvent, useEffect, useState } from "react";
import { api, ApiError, json } from "@/lib/api";
import { useScope } from "@/lib/scope";
import { LogExplorer } from "@/components/log-explorer";
import { IssueExplorer } from "@/components/issue-explorer";
import { OverviewDashboard } from "@/components/overview-dashboard";
import { AlertManager } from "@/components/alert-manager";

type Organization = { id: string; slug: string; name: string; role: string };
type Project = { id: string; slug: string; name: string };
type Key = { id: string; prefix: string; name: string; createdAt: string; expiresAt: string | null; revokedAt: string | null };
type IssuedKey = { id: string; prefix: string; name: string; key: string };

export default function Home() {
  const queryClient = useQueryClient();
  const organizations = useQuery({ queryKey: ["organizations"], queryFn: () => api<Organization[]>("/organizations"), retry: false });

  if (organizations.isPending) return <div className="boot-state">Connecting to KESTREL…</div>;
  if (organizations.error instanceof ApiError && organizations.error.status === 401) {
    return <AuthPanel onAuthenticated={() => queryClient.invalidateQueries()} />;
  }
  if (organizations.isError) {
    return <div className="boot-state error-state">{organizations.error.message} <button onClick={() => organizations.refetch()}>Retry</button></div>;
  }
  return <Workspace organizations={organizations.data} />;
}

function AuthPanel({ onAuthenticated }: { onAuthenticated: () => void }) {
  const [mode, setMode] = useState<"login" | "register">("login");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError("");
    const values = Object.fromEntries(new FormData(event.currentTarget).entries());
    try {
      await api(`/auth/${mode}`, json("POST", values));
      onAuthenticated();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Request failed");
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="auth-screen">
      <div className="auth-brand"><span className="brand-mark">K</span><span>KESTREL<small>EVERY SIGNAL MATTERS.</small></span></div>
      <div className="auth-layout">
        <section className="auth-story">
          <p className="eyebrow">APPLICATION OBSERVABILITY</p>
          <h1>See the signal.<br /><em>Find the cause.</em></h1>
          <p>A precise workspace for the logs and errors that matter to your engineering team.</p>
          <div className="auth-rule"><span>01</span> Collect <span>→</span> Investigate <span>→</span> Resolve</div>
        </section>
        <section className="auth-form-panel" aria-label={mode === "login" ? "Sign in" : "Create workspace"}>
          <div className="mode-switch" aria-label="Account action">
            <button type="button" aria-pressed={mode === "login"} className={mode === "login" ? "active" : ""} onClick={() => { setMode("login"); setError(""); }}>Sign in</button>
            <button type="button" aria-pressed={mode === "register"} className={mode === "register" ? "active" : ""} onClick={() => { setMode("register"); setError(""); }}>Create workspace</button>
          </div>
          <h2>{mode === "login" ? "Welcome back" : "Start observing"}</h2>
          <p className="muted">{mode === "login" ? "Sign in to your KESTREL workspace." : "Create your account and first organization."}</p>
          <form onSubmit={submit} className="form-stack">
            {mode === "register" && <>
              <label>Display name<input name="displayName" required maxLength={160} autoComplete="name" /></label>
              <label>Organization name<input name="organizationName" required maxLength={160} /></label>
              <label>Organization slug<input name="organizationSlug" required maxLength={80} pattern="[a-z0-9]+(-[a-z0-9]+)*" placeholder="my-team" /></label>
            </>}
            <label>Email address<input name="email" type="email" required autoComplete="email" /></label>
            <label>Password<input name="password" type="password" required minLength={mode === "register" ? 12 : undefined} autoComplete={mode === "login" ? "current-password" : "new-password"} /></label>
            {error && <p className="form-error" role="alert">{error}</p>}
            <button className="primary-button" disabled={busy}>{busy ? "Please wait…" : mode === "login" ? "Sign in" : "Create workspace"}<span>→</span></button>
          </form>
        </section>
      </div>
    </main>
  );
}

function Workspace({ organizations }: { organizations: Organization[] }) {
  const queryClient = useQueryClient();
  const { organizationId, projectId, selectOrganization, selectProject, clear } = useScope();
  const [error, setError] = useState("");
  const [issuedKey, setIssuedKey] = useState<IssuedKey | null>(null);
  const [copyState, setCopyState] = useState("");
  const [view, setView] = useState<"overview" | "projects" | "logs" | "issues" | "alerts">("overview");
  const currentOrganization = organizations.find((item) => item.id === organizationId) ?? organizations[0];
  const currentOrganizationId = currentOrganization?.id;
  const projects = useQuery({
    queryKey: ["projects", currentOrganizationId],
    queryFn: () => api<Project[]>(`/organizations/${currentOrganizationId}/projects`),
    enabled: Boolean(currentOrganizationId),
  });
  const currentProject = projects.data?.find((item) => item.id === projectId) ?? projects.data?.[0];
  const keys = useQuery({
    queryKey: ["keys", currentProject?.id],
    queryFn: () => api<Key[]>(`/projects/${currentProject?.id}/keys`),
    enabled: Boolean(currentProject?.id) && ["OWNER", "ADMIN"].includes(currentOrganization?.role ?? ""),
  });
  const canManage = ["OWNER", "ADMIN"].includes(currentOrganization?.role ?? "");

  useEffect(() => {
    if (currentOrganizationId && organizationId !== currentOrganizationId) selectOrganization(currentOrganizationId);
  }, [currentOrganizationId, organizationId, selectOrganization]);
  useEffect(() => {
    if (currentProject?.id && projectId !== currentProject.id) selectProject(currentProject.id);
  }, [currentProject?.id, projectId, selectProject]);
  useEffect(() => {
    setIssuedKey(null);
    setCopyState("");
  }, [currentProject?.id]);
  useEffect(() => {
    const initial = new URLSearchParams(window.location.search).get("view");
    if (initial === "logs" || initial === "issues" || initial === "projects" || initial === "alerts") setView(initial);
  }, []);

  function selectView(next: "overview" | "projects" | "logs" | "issues" | "alerts") {
    setView(next);
    const url = new URL(window.location.href);
    if (next !== "overview") url.searchParams.set("view", next);
    else { url.searchParams.delete("view"); url.searchParams.delete("log"); }
    window.history.replaceState({}, "", url);
  }

  const createProject = useMutation({
    mutationFn: (payload: { slug: string; name: string }) => api<Project>(`/organizations/${currentOrganizationId}/projects`, json("POST", payload)),
    onSuccess: (project) => { queryClient.invalidateQueries({ queryKey: ["projects", currentOrganizationId] }); selectProject(project.id); setError(""); },
    onError: (cause) => setError(cause instanceof Error ? cause.message : "Project creation failed"),
  });
  const createKey = useMutation({
    mutationFn: (name: string) => api<IssuedKey>(`/projects/${currentProject?.id}/keys`, json("POST", { name })),
    onSuccess: (key) => { setIssuedKey(key); setError(""); queryClient.invalidateQueries({ queryKey: ["keys", currentProject?.id] }); },
    onError: (cause) => setError(cause instanceof Error ? cause.message : "Key creation failed"),
  });
  const rotateKey = useMutation({
    mutationFn: (keyId: string) => api<IssuedKey>(`/projects/${currentProject?.id}/keys/${keyId}/rotate`, { method: "POST" }),
    onSuccess: (key) => { setIssuedKey(key); setError(""); queryClient.invalidateQueries({ queryKey: ["keys", currentProject?.id] }); },
    onError: (cause) => setError(cause instanceof Error ? cause.message : "Key rotation failed"),
  });

  async function logout() {
    try { await api("/auth/logout", { method: "POST" }); } finally { clear(); queryClient.clear(); window.location.reload(); }
  }

  async function copyKey() {
    if (!issuedKey) return;
    try { await navigator.clipboard.writeText(issuedKey.key); setCopyState("Copied"); }
    catch { setCopyState("Copy failed; select the key text instead"); }
  }

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="sidebar-brand"><span className="brand-mark">K</span><span>KESTREL<small>OBSERVABILITY</small></span></div>
        <div className="sidebar-section-label">APPLICATION</div>
        <button className={`sidebar-link ${view === "overview" ? "active" : ""}`} aria-current={view === "overview" ? "page" : undefined} onClick={() => selectView("overview")}><span className="nav-glyph">▤</span> Overview</button>
        <button className={`sidebar-link ${view === "logs" ? "active" : ""}`} aria-current={view === "logs" ? "page" : undefined} onClick={() => selectView("logs")}><span className="nav-glyph">≡</span> Logs</button>
        <button className={`sidebar-link ${view === "issues" ? "active" : ""}`} aria-current={view === "issues" ? "page" : undefined} onClick={() => selectView("issues")}><span className="nav-glyph">!</span> Issues</button>
        <button className={`sidebar-link ${view === "alerts" ? "active" : ""}`} aria-current={view === "alerts" ? "page" : undefined} onClick={() => selectView("alerts")}><span className="nav-glyph">◉</span> Alerts</button>
        <div className="sidebar-section-label">MANAGEMENT</div>
        <button className={`sidebar-link ${view === "projects" ? "active" : ""}`} aria-current={view === "projects" ? "page" : undefined} onClick={() => selectView("projects")}><span className="nav-glyph">◫</span> Projects</button>
        <div className="sidebar-foot"><span className="connection-dot" /> Backend connected</div>
      </aside>
      <main className="workspace">
        <header className="topbar">
          <div className="scope-controls">
            <label>ORGANIZATION<select value={currentOrganizationId ?? ""} onChange={(event) => selectOrganization(event.target.value)}>
              {organizations.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
            </select></label>
            <span className="scope-divider">/</span>
            <label>PROJECT<select value={currentProject?.id ?? ""} onChange={(event) => selectProject(event.target.value)} disabled={!projects.data?.length}>
              {projects.data?.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
            </select></label>
          </div>
          <button className="text-button" onClick={logout}>Sign out</button>
        </header>

        {view === "overview" ? (currentProject ? <OverviewDashboard key={currentProject.id} projectId={currentProject.id} projectName={currentProject.name} onOpenIssues={() => selectView("issues")} /> : <div className="workspace-content"><div className="empty-state"><strong>No project selected</strong><p>Create a project before viewing telemetry.</p><button className="text-button" onClick={() => selectView("projects")}>Open Projects →</button></div></div>) : view === "logs" ? (currentProject ? <LogExplorer key={currentProject.id} projectId={currentProject.id} projectName={currentProject.name} /> : <div className="workspace-content"><div className="empty-state"><strong>No project selected</strong><p>Create a project before exploring logs.</p></div></div>) : view === "issues" ? (currentProject ? <IssueExplorer key={currentProject.id} projectId={currentProject.id} projectName={currentProject.name} canEdit={currentOrganization?.role !== "VIEWER"} /> : <div className="workspace-content"><div className="empty-state"><strong>No project selected</strong><p>Create a project before exploring issues.</p></div></div>) : view === "alerts" ? (currentProject ? <AlertManager key={currentProject.id} projectId={currentProject.id} projectName={currentProject.name} canManage={canManage} canAcknowledge={currentOrganization?.role !== "VIEWER"} /> : <div className="workspace-content"><div className="empty-state"><strong>No project selected</strong><p>Create a project before managing alerts.</p></div></div>) : <div className="workspace-content">
          <div className="page-intro"><p className="eyebrow">MANAGEMENT / PROJECTS</p><h1>Projects</h1><p>Define what KESTREL observes and issue credentials to your applications.</p></div>
          {error && <div className="form-error inline-error" role="alert">{error}</div>}
          <section className="content-section">
            <div className="section-heading"><div><h2>Workspace</h2><p>{currentOrganization?.name} · {currentOrganization?.role.toLowerCase()}</p></div><span className="section-count">{projects.data?.length ?? 0} PROJECTS</span></div>
            {projects.isPending && <p className="muted">Loading projects…</p>}
            {projects.isError && <p className="form-error">{projects.error.message}</p>}
            {projects.data?.length === 0 && <div className="empty-state"><strong>No projects yet</strong><p>Create one to start receiving application signals.</p></div>}
            {projects.data && projects.data.length > 0 && <div className="project-list">{projects.data.map((project) => <button key={project.id} className={`project-row ${currentProject?.id === project.id ? "selected" : ""}`} onClick={() => selectProject(project.id)}><span className="project-icon">{project.name.slice(0, 1).toUpperCase()}</span><span className="project-name"><strong>{project.name}</strong><small>{project.slug}</small></span><span className="project-id">{project.id.slice(0, 8)}</span><span>→</span></button>)}</div>}
            {canManage && <form className="inline-form" onSubmit={(event) => { event.preventDefault(); const form = event.currentTarget; const data = new FormData(form); createProject.mutate({ name: String(data.get("name")), slug: String(data.get("slug")) }, { onSuccess: () => form.reset() }); }}>
              <label>NEW PROJECT <input name="name" required maxLength={160} placeholder="Checkout API" /></label>
              <label>SLUG <input name="slug" required maxLength={80} pattern="[a-z0-9]+(-[a-z0-9]+)*" placeholder="checkout-api" /></label>
              <button className="primary-button" disabled={createProject.isPending}>Create project</button>
            </form>}
          </section>

          {currentProject && canManage && <section className="content-section">
            <div className="section-heading"><div><h2>Ingestion keys</h2><p>Keys grant applications permission to send logs to {currentProject.name}.</p></div><span className="section-count">{keys.data?.length ?? 0} KEYS</span></div>
            {issuedKey && <div className="issued-key" role="status"><div><strong>Save this key now</strong><p>It will not be shown again.</p></div><code>{issuedKey.key}</code><div className="key-actions"><button className="secondary-button" onClick={copyKey}>Copy key</button><button className="text-button" onClick={() => { setIssuedKey(null); setCopyState(""); }}>Done</button><span aria-live="polite">{copyState}</span></div></div>}
            {keys.isPending && <p className="muted">Loading keys…</p>}
            {keys.isError && <p className="form-error">{keys.error.message}</p>}
            {keys.data?.length === 0 && <div className="empty-state"><strong>No keys issued</strong><p>Issue a key for your first application.</p></div>}
            {keys.data && keys.data.length > 0 && <div className="table-wrap"><table><thead><tr><th>Name</th><th>Prefix</th><th>Created</th><th>Status</th><th><span className="visually-hidden">Action</span></th></tr></thead><tbody>{keys.data.map((key) => <tr key={key.id}><td>{key.name}</td><td><code>{key.prefix}…</code></td><td>{new Date(key.createdAt).toLocaleDateString()}</td><td>{key.revokedAt ? "Revoked" : key.expiresAt ? "Expiring" : "Active"}</td><td><button className="text-button" disabled={rotateKey.isPending || Boolean(key.revokedAt)} onClick={() => rotateKey.mutate(key.id)}>Rotate</button></td></tr>)}</tbody></table></div>}
            <form className="inline-form" onSubmit={(event) => { event.preventDefault(); const form = event.currentTarget; createKey.mutate(String(new FormData(form).get("name")), { onSuccess: () => form.reset() }); }}><label>KEY NAME <input name="name" required maxLength={120} placeholder="Production SDK" /></label><button className="primary-button" disabled={createKey.isPending}>Issue key</button></form>
          </section>}
        </div>}
      </main>
    </div>
  );
}
