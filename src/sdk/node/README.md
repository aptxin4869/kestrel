# KESTREL Node.js SDK

Requires Node.js 22 or newer. No runtime dependencies. The SDK sends logs to KESTREL's ingestion API with bounded memory buffering, batches, retry for `429`/`503` and transport errors, and local masking of common secret fields. It buffers in memory only; call `close()` before your process exits.

```js
import { KestrelLogger } from "@kestrel/node";

const logger = new KestrelLogger({
  endpoint: process.env.KESTREL_INGEST_URL,
  apiKey: process.env.KESTREL_API_KEY,
  service: "checkout-api",
  environment: "production",
  resource: { service_version: "1.0.0" },
});

logger.log("INFO", "Checkout started", { attributes: { order_id: "123" } });
await logger.close();
```

For local development within this repository, import `./src/sdk/node/index.js` from the repository root or install the package by local path. `log()` returns the event UUID when queued locally, or `null` when rejected by SDK validation or a full queue. `flush()` and `close()` return `true` only when all queued batches were accepted by the ingestion API. An HTTP `202` means queued for processing, not yet visible in ClickHouse. Permanent HTTP rejections drop the affected batch; transient failures keep it in memory for later retry. Use `onError` to receive status codes without payloads or secrets.

Run deterministic unit tests from the repository root:

```sh
npm test --prefix src/sdk/node
```

After `bash scripts/check-logs.sh` has started the local services, run the integration check:

```sh
node scripts/check-node-sdk.mjs
```
