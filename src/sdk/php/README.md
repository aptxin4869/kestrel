# KESTREL PHP/Laravel SDK

Requires PHP 8.2 or newer with cURL and JSON extensions. The SDK sends logs to KESTREL with local secret masking, a bounded in-memory queue, batches, and retry for HTTP `429`/`503` and network failures. It does not persist events across process restarts.

```php
use Kestrel\Sdk\KestrelLogger;

$logger = new KestrelLogger(
    endpoint: 'http://127.0.0.1:18081',
    apiKey: getenv('KESTREL_API_KEY'),
    service: 'checkout-api',
    environment: 'production',
);
$logger->log('ERROR', 'Payment failed', ['order_id' => '123']);
$logger->close();
```

`log()` returns a UUID when locally queued, or `null` for an invalid event or full queue. `flush()` and `close()` return `true` only when all queued batches received HTTP `202`. Transient failures retain events in memory; permanent HTTP rejections drop the affected batch. Call `close()` at the end of CLI jobs or requests. Laravel's provider calls it at application termination.

For Laravel, install this package through Composer and add to `config/services.php`:

```php
'kestrel' => [
    'endpoint' => env('KESTREL_INGEST_URL', 'http://127.0.0.1:18081'),
    'api_key' => env('KESTREL_API_KEY'),
    'service' => env('KESTREL_SERVICE', 'laravel-app'),
    'environment' => env('APP_ENV', 'production'),
],
```

The service provider is discovered automatically. Inject `KestrelLogger` where needed, then call `log()`. The provider flushes a resolved client after the response is sent. Configuring the service does not automatically forward Laravel's existing log channels.

Run `php src/sdk/php/tests/run.php` from the repository root for deterministic tests. Run `bash scripts/check-php-sdk.sh` for a live ingestion and ClickHouse readback check.
