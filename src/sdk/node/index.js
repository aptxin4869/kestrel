import { randomUUID } from "node:crypto";

const LEVELS = new Set(["TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL"]);
const SENSITIVE_KEYS = new Set([
  "password", "passwd", "secret", "token", "accesstoken", "refreshtoken", "apikey",
  "xapikey", "authorization", "cookie", "setcookie", "clientsecret", "privatekey", "sessionid", "jwt",
]);
const HEADER = /^(authorization|cookie|set-cookie)\s*:\s*.*$/gim;
const KEY_VALUE = /\b(password|passwd|token|secret|api[_-]?key|authorization|cookie)\s*[:=]\s*(?:Bearer\s+)?([^\s,;]+)/gi;
const BEARER = /\bBearer\s+[A-Za-z0-9._~+/-]+={0,2}/gi;

function maskMessage(raw) {
  return raw.replace(HEADER, "$1: [REDACTED]")
    .replace(KEY_VALUE, "$1=[REDACTED]")
    .replace(BEARER, "Bearer [REDACTED]");
}

function scrub(value, depth = 0) {
  if (depth > 4) throw new Error("attributes exceed maximum depth");
  if (value === null || typeof value === "boolean" || typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string") {
    if (value.length > 4096) throw new Error("attribute value is too long");
    return maskMessage(value);
  }
  if (Array.isArray(value)) {
    if (value.length > 64) throw new Error("attribute array is too large");
    return value.map((item) => scrub(item, depth + 1));
  }
  if (typeof value === "object" && Object.getPrototypeOf(value) === Object.prototype) {
    const entries = Object.entries(value);
    if (entries.length > 64) throw new Error("attribute object is too large");
    return Object.fromEntries(entries
      .filter(([key]) => !SENSITIVE_KEYS.has(key.replace(/[^A-Za-z0-9]/g, "").toLowerCase()))
      .map(([key, item]) => [key, scrub(item, depth + 1)]));
  }
  throw new Error("attribute value must be JSON compatible");
}

const defaultWait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export class KestrelLogger {
  #queue = [];
  #flushPromise = null;
  #timer = null;
  #closed = false;
  #dropped = 0;

  constructor({ endpoint, apiKey, service, environment = "production", resource = {},
    batchSize = 100, flushIntervalMs = 2000, maxQueueSize = 10_000, maxRetries = 3,
    fetchImpl = globalThis.fetch, wait = defaultWait, onError = () => {} }) {
    const url = new URL(endpoint);
    if (!['http:', 'https:'].includes(url.protocol)) throw new Error("endpoint must use HTTP or HTTPS");
    if (typeof apiKey !== "string" || !apiKey.startsWith("kst_")) throw new Error("project API key is required");
    if (typeof service !== "string" || !/^[A-Za-z0-9._-]{1,120}$/.test(service)) throw new Error("invalid service name");
    if (typeof environment !== "string" || !environment || environment.length > 80) throw new Error("invalid environment");
    if (!Number.isInteger(batchSize) || batchSize < 1 || batchSize > 500) throw new Error("batchSize must be 1 to 500");
    if (!Number.isInteger(maxQueueSize) || maxQueueSize < batchSize) throw new Error("maxQueueSize must be at least batchSize");
    if (!Number.isInteger(flushIntervalMs) || flushIntervalMs < 0) throw new Error("invalid flushIntervalMs");
    if (!Number.isInteger(maxRetries) || maxRetries < 0 || maxRetries > 10) throw new Error("invalid maxRetries");
    if (typeof fetchImpl !== "function" || typeof wait !== "function" || typeof onError !== "function") throw new Error("invalid callbacks");
    this.endpoint = new URL("/api/v1/ingest/logs", url).toString();
    this.apiKey = apiKey;
    this.service = service;
    this.environment = environment;
    this.resource = scrub(resource);
    this.batchSize = batchSize;
    this.maxQueueSize = maxQueueSize;
    this.maxRetries = maxRetries;
    this.fetchImpl = fetchImpl;
    this.wait = wait;
    this.onError = onError;
    if (flushIntervalMs > 0) {
      this.#timer = setInterval(() => { void this.flush().catch(() => {}); }, flushIntervalMs);
      this.#timer.unref?.();
    }
  }

  get pendingCount() { return this.#queue.length; }
  get droppedCount() { return this.#dropped; }

  #reject() {
    this.#dropped += 1;
    return null;
  }

  log(level, message, { attributes = {}, resource = {}, traceId, spanId, requestId, userId } = {}) {
    if (this.#closed || this.#queue.length >= this.maxQueueSize) return this.#reject();
    try {
      if (!LEVELS.has(level) || typeof message !== "string" || !message.trim() || message.length > 16_384
        || traceId !== undefined && !/^[0-9a-fA-F]{32}$/.test(traceId)
        || spanId !== undefined && !/^[0-9a-fA-F]{16}$/.test(spanId)
        || requestId !== undefined && (typeof requestId !== "string" || requestId.length > 256)
        || userId !== undefined && (typeof userId !== "string" || userId.length > 256)) return this.#reject();
      const event = {
        id: randomUUID(),
        timestamp: new Date().toISOString(),
        environment: this.environment,
        service: this.service,
        level,
        message: maskMessage(message),
        attributes: scrub(attributes),
        resource: scrub({ ...this.resource, ...resource }),
      };
      for (const [field, value] of Object.entries({ traceId, spanId, requestId, userId })) {
        if (value !== undefined) event[field] = value;
      }
      if (Buffer.byteLength(JSON.stringify(event)) > 65_536) return this.#reject();
      this.#queue.push(event);
      if (this.#queue.length >= this.batchSize) void this.flush().catch(() => {});
      return event.id;
    } catch {
      return this.#reject();
    }
  }

  async flush() {
    if (this.#flushPromise) return this.#flushPromise;
    this.#flushPromise = this.#drain();
    try { return await this.#flushPromise; }
    finally { this.#flushPromise = null; }
  }

  async close() {
    this.#closed = true;
    if (this.#timer) clearInterval(this.#timer);
    return this.flush();
  }

  async #drain() {
    let allAccepted = true;
    while (this.#queue.length > 0) {
      const batch = this.#queue.slice(0, this.batchSize);
      let body = JSON.stringify({ events: batch });
      while (Buffer.byteLength(body) > 1_048_576 && batch.length > 1) {
        batch.pop();
        body = JSON.stringify({ events: batch });
      }
      const outcome = await this.#send(body);
      if (outcome === "retry") return false;
      this.#queue.splice(0, batch.length);
      if (outcome !== "accepted") allAccepted = false;
    }
    return allAccepted;
  }

  async #send(body) {
    for (let attempt = 0; attempt <= this.maxRetries; attempt += 1) {
      let response;
      try {
        response = await this.fetchImpl(this.endpoint, {
          method: "POST",
          headers: { "Content-Type": "application/json", Authorization: `Kestrel ${this.apiKey}` },
          body,
          signal: AbortSignal.timeout(10_000),
        });
      } catch {
        if (attempt === this.maxRetries) {
          this.#report("TRANSPORT_FAILED");
          return "retry";
        }
        await this.wait(Math.min(250 * 2 ** attempt, 4_000));
        continue;
      }
      if (response.status === 202) return "accepted";
      if (response.status !== 429 && response.status !== 503) {
        this.#report(`HTTP_${response.status}`);
        return "rejected";
      }
      if (attempt === this.maxRetries) {
        this.#report(`HTTP_${response.status}`);
        return "retry";
      }
      const retryAfter = Number(response.headers?.get?.("Retry-After"));
      const delay = Number.isFinite(retryAfter) && retryAfter > 0
        ? Math.min(retryAfter * 1000, 30_000) : Math.min(250 * 2 ** attempt, 4_000);
      await this.wait(delay);
    }
    return "retry";
  }

  #report(code) {
    try { this.onError({ code, pendingCount: this.#queue.length }); }
    catch { /* telemetry reporting must not interrupt the application */ }
  }
}
