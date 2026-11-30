import assert from "node:assert/strict";
import test from "node:test";
import { KestrelLogger } from "../index.js";

const options = { endpoint: "http://127.0.0.1:18081", apiKey: "kst_test-only", service: "checkout-api", flushIntervalMs: 0 };
const accepted = { status: 202, headers: { get: () => null } };

test("batches log events and sends the project key", async () => {
  const calls = [];
  const logger = new KestrelLogger({ ...options, batchSize: 2, fetchImpl: async (url, init) => {
    calls.push({ url, init });
    return accepted;
  } });
  const firstId = logger.log("INFO", "started");
  logger.log("WARN", "slow request");
  logger.log("ERROR", "failed request");
  assert.equal(await logger.close(), true);
  assert.equal(calls.length, 2);
  assert.equal(calls[0].url, "http://127.0.0.1:18081/api/v1/ingest/logs");
  assert.equal(calls[0].init.headers.Authorization, "Kestrel kst_test-only");
  assert.equal(JSON.parse(calls[0].init.body).events.length, 2);
  assert.equal(JSON.parse(calls[1].init.body).events.length, 1);
  assert.equal(JSON.parse(calls[0].init.body).events[0].id, firstId);
  assert.equal(logger.pendingCount, 0);
});

test("scrubs nested secrets before buffering or sending", async () => {
  let body;
  const logger = new KestrelLogger({ ...options, fetchImpl: async (_url, init) => {
    body = JSON.parse(init.body);
    return accepted;
  } });
  logger.log("ERROR", "Authorization: Bearer abc123 password=secret-value", {
    attributes: { Authorization: "Bearer private", nested: { api_key: "key-value", safe: "kept" } },
    resource: { cookie: "session=private", service_version: "1.0" },
  });
  await logger.close();
  const event = body.events[0];
  assert.doesNotMatch(event.message, /abc123|secret-value/);
  assert.deepEqual(event.attributes, { nested: { safe: "kept" } });
  assert.deepEqual(event.resource, { service_version: "1.0" });
});

test("retries a transient 503 and keeps events after repeated failures", async () => {
  const waits = [];
  let attempts = 0;
  const logger = new KestrelLogger({ ...options, maxRetries: 1, wait: async (ms) => { waits.push(ms); },
    fetchImpl: async () => {
      attempts += 1;
      return attempts === 1 ? { status: 503, headers: { get: () => "1" } } : accepted;
    } });
  logger.log("INFO", "retry me");
  assert.equal(await logger.flush(), true);
  assert.equal(attempts, 2);
  assert.deepEqual(waits, [1000]);
  assert.equal(logger.pendingCount, 0);
  await logger.close();

  const unavailable = new KestrelLogger({ ...options, maxRetries: 0, fetchImpl: async () => ({ status: 503 }) });
  unavailable.log("INFO", "keep me");
  assert.equal(await unavailable.close(), false);
  assert.equal(unavailable.pendingCount, 1);
});

test("drops permanent rejections and bounds the local queue", async () => {
  const errors = [];
  const logger = new KestrelLogger({ ...options, batchSize: 2, maxQueueSize: 2,
    fetchImpl: async () => ({ status: 401 }), onError: (error) => errors.push(error) });
  assert.ok(logger.log("INFO", "one"));
  assert.ok(logger.log("INFO", "two"));
  assert.equal(logger.log("INFO", "three"), null);
  assert.equal(await logger.close(), false);
  assert.equal(logger.pendingCount, 0);
  assert.equal(logger.droppedCount, 1);
  assert.equal(errors[0].code, "HTTP_401");
});

test("rejects malformed correlation context before sending", async () => {
  let sends = 0;
  const logger = new KestrelLogger({ ...options, fetchImpl: async () => { sends += 1; return accepted; } });
  assert.equal(logger.log("INFO", "invalid trace", { traceId: "not-a-trace" }), null);
  assert.equal(logger.log("INFO", "invalid span", { spanId: "short" }), null);
  assert.equal(logger.log("INFO", "valid trace", { traceId: "4bf92f3577b34da6a3ce929d0e0e4736" }) !== null, true);
  await logger.close();
  assert.equal(logger.droppedCount, 2);
  assert.equal(sends, 1);
});
