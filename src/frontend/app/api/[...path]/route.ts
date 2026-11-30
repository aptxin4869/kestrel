import { NextRequest, NextResponse } from "next/server";

type RouteContext = { params: Promise<{ path: string[] }> };
const allowedRoots = new Set(["auth", "organizations", "projects", "logs", "issues", "overview", "alerts"]);

async function handler(request: NextRequest, context: RouteContext) {
  const { path } = await context.params;
  if (!path.length || !allowedRoots.has(path[0]) || path.some((part) => !/^[a-zA-Z0-9_-]+$/.test(part))) {
    return NextResponse.json({ error: { code: "NOT_FOUND", message: "Not found" } }, { status: 404 });
  }

  if (!["GET", "HEAD"].includes(request.method)) {
    const origin = request.headers.get("origin");
    const publicOrigin = process.env.FRONTEND_PUBLIC_ORIGIN
      ?? `${request.nextUrl.protocol}//${request.headers.get("host") ?? ""}`;
    if (origin && origin !== publicOrigin) {
      return NextResponse.json({ error: { code: "ORIGIN_DENIED", message: "Origin denied" } }, { status: 403 });
    }
  }

  const authAction = path[0] === "auth" ? path[1] : undefined;
  const backendBase = process.env.BACKEND_INTERNAL_URL ?? "http://127.0.0.1:18080";
  const backendUrl = `${backendBase}/api/v1/${path.join("/")}${request.nextUrl.search}`;
  const headers = new Headers();
  headers.set("accept", "application/json");
  if (request.headers.get("content-type")) headers.set("content-type", request.headers.get("content-type")!);
  const accessToken = request.cookies.get("kestrel_access")?.value;
  if (accessToken && !["register", "login", "refresh"].includes(authAction ?? "")) {
    headers.set("authorization", `Bearer ${accessToken}`);
  }

  let body: string | undefined;
  if (authAction === "refresh" || authAction === "logout") {
    const refreshToken = request.cookies.get("kestrel_refresh")?.value;
    if (!refreshToken) return NextResponse.json({ error: { code: "NO_SESSION", message: "No session" } }, { status: 401 });
    body = JSON.stringify({ refreshToken });
    headers.set("content-type", "application/json");
  } else if (!["GET", "HEAD"].includes(request.method)) {
    body = await request.text();
  }

  let backendResponse: Response;
  try {
    backendResponse = await fetch(backendUrl, { method: request.method, headers, body, cache: "no-store" });
  } catch {
    return NextResponse.json({ error: { code: "BACKEND_UNAVAILABLE", message: "Service unavailable" } }, { status: 503 });
  }

  if (authAction === "logout") {
    const response = new NextResponse(null, { status: 204 });
    response.cookies.delete("kestrel_access");
    response.cookies.delete("kestrel_refresh");
    return response;
  }

  if (backendResponse.status === 204) return new NextResponse(null, { status: 204 });
  const raw = await backendResponse.text();
  let payload: Record<string, any>;
  try {
    payload = JSON.parse(raw);
  } catch {
    payload = {
      error: {
        code: backendResponse.status === 401 ? "UNAUTHENTICATED" : "REQUEST_FAILED",
        message: backendResponse.status === 401 ? "Sign in required" : "Request failed",
      },
    };
  }
  const response = NextResponse.json(
    backendResponse.ok && ["register", "login", "refresh"].includes(authAction ?? "")
      ? { data: { userId: payload.data.userId, organizationId: payload.data.organizationId, expiresIn: payload.data.expiresIn }, requestId: payload.requestId }
      : payload,
    { status: backendResponse.status },
  );
  if (backendResponse.ok && ["register", "login", "refresh"].includes(authAction ?? "")) {
    const publicOrigin = process.env.FRONTEND_PUBLIC_ORIGIN
      ?? `${request.nextUrl.protocol}//${request.headers.get("host") ?? ""}`;
    const cookieBase = { httpOnly: true, secure: publicOrigin.startsWith("https://"), sameSite: "strict" as const, path: "/" };
    response.cookies.set("kestrel_access", payload.data.accessToken, { ...cookieBase, maxAge: 900 });
    response.cookies.set("kestrel_refresh", payload.data.refreshToken, { ...cookieBase, maxAge: 30 * 24 * 60 * 60 });
  }
  return response;
}

export const GET = handler;
export const POST = handler;
export const PATCH = handler;
export const PUT = handler;
export const DELETE = handler;
