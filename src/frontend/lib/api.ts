export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
  }
}

export type Envelope<T> = { data: T; requestId: string; page?: { nextCursor: string | null } };
let refreshInFlight: Promise<boolean> | null = null;

async function read<T>(response: Response): Promise<Envelope<T>> {
  const payload = await response.json();
  if (!response.ok) {
    throw new ApiError(response.status, payload.error?.code ?? "REQUEST_FAILED", payload.error?.message ?? "Request failed");
  }
  return payload as Envelope<T>;
}

export async function apiEnvelope<T>(path: string, init: RequestInit = {}): Promise<Envelope<T>> {
  const options: RequestInit = { ...init, credentials: "same-origin" };
  const send = () => fetch(`/api${path}`, options);
  let response = await send();
  if (response.status === 401 && !path.startsWith("/auth/")) {
    if (!refreshInFlight) {
      refreshInFlight = fetch("/api/auth/refresh", { method: "POST", credentials: "same-origin" })
        .then((result) => result.ok)
        .finally(() => { refreshInFlight = null; });
    }
    if (await refreshInFlight) response = await send();
  }
  if (response.status === 204) return { data: undefined as T, requestId: "" };
  return read<T>(response);
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  return (await apiEnvelope<T>(path, init)).data;
}

export function json(method: "POST" | "PATCH" | "PUT", body: unknown): RequestInit {
  return { method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) };
}
