import { randomUUID } from "node:crypto";
import { setTimeout as wait } from "node:timers/promises";
import { KestrelLogger } from "../src/sdk/node/index.js";

const queryUrl = process.env.KESTREL_QUERY_URL ?? "http://127.0.0.1:18080";
const ingestUrl = process.env.KESTREL_INGEST_URL ?? "http://127.0.0.1:18081";

async function post(path, body, token) {
  const response = await fetch(`${queryUrl}/api/v1${path}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  });
  if (!response.ok) throw new Error(`${path} returned HTTP ${response.status}`);
  return (await response.json()).data;
}

const id = randomUUID().slice(0, 8);
const session = await post("/auth/register", {
  email: `node-sdk-${id}@example.test`, password: "Test-only-password-123456",
  displayName: "Node SDK Test", organizationName: "Node SDK Test", organizationSlug: `node-sdk-${id}`,
});
const project = await post(`/organizations/${session.organizationId}/projects`,
  { slug: "sample-api", name: "Sample API" }, session.accessToken);
const key = await post(`/projects/${project.id}/keys`, { name: "SDK integration test" }, session.accessToken);

const logger = new KestrelLogger({ endpoint: ingestUrl, apiKey: key.key,
  service: "sample-api", environment: "production", flushIntervalMs: 0 });
const eventId = logger.log("ERROR", "Authorization: Bearer test-secret request failed", {
  attributes: { password: "private", http_status: 504 },
});
if (!eventId || !await logger.close()) throw new Error("SDK did not send its batch");

let found = false;
for (let attempt = 0; attempt < 60; attempt += 1) {
  const url = new URL("/api/v1/logs", queryUrl);
  url.searchParams.set("projectId", project.id);
  const response = await fetch(url, { headers: { Authorization: `Bearer ${session.accessToken}` } });
  if (!response.ok) throw new Error(`log query returned HTTP ${response.status}`);
  const logs = (await response.json()).data;
  const event = logs.find((log) => log.id === eventId);
  if (event) {
    if (event.message.includes("test-secret") || Object.hasOwn(event.attributes, "password")) {
      throw new Error("sensitive data was not redacted");
    }
    found = true;
    break;
  }
  await wait(2_000);
}
if (!found) throw new Error("SDK event did not appear in ClickHouse");
process.stdout.write("Node SDK integration check passed.\n");
