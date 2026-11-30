# KESTREL Java SDK

Requires Java 21. The SDK sends application logs to KESTREL's ingestion API with a bounded in-memory queue, batching, local secret scrubbing, and retry for transport failures, HTTP `429`, and HTTP `503`. Call `close()` during shutdown to flush remaining logs.

```java
import dev.kestrel.sdk.KestrelClient;
import java.net.URI;
import java.util.Map;

try (var kestrel = new KestrelClient(
        URI.create("http://127.0.0.1:18081"),
        System.getenv("KESTREL_API_KEY"), "checkout-api", "production")) {
    kestrel.log(KestrelClient.Level.INFO, "Checkout started", Map.of("order_id", "123"));
}
```

`log()` returns an event UUID when accepted into the local queue, or `null` when validation fails or the queue is full. `flush()` returns `true` when every queued batch receives HTTP `202`; transient failures keep events in memory for later retry. Permanent HTTP errors discard the affected batch. The default queue holds 10,000 events, sends batches of 100, and flushes every two seconds. An HTTP `202` means KESTREL queued the batch, not yet that ClickHouse stored it.

Run tests from the repository root with `bash scripts/check-java-sdk.sh`. Maven can also run `mvn test` from `src/sdk/java` when Java 21 and Maven 3.9 are installed locally.

Run `bash scripts/check-java-sdk-integration.sh` to create an isolated test project, send a scrubbed log through the SDK, and read it back from ClickHouse. The script starts the local log services through `check-logs.sh` first.
