<?php
declare(strict_types=1);

spl_autoload_register(static function (string $class): void {
    $prefix = 'Kestrel\\Sdk\\';
    if (str_starts_with($class, $prefix)) {
        require dirname(__DIR__) . '/src/' . str_replace('\\', '/', substr($class, strlen($prefix))) . '.php';
    }
});

use Kestrel\Sdk\KestrelLogger;
use Kestrel\Sdk\Transport;
use Kestrel\Sdk\TransportResponse;

function check(bool $condition, string $message): void
{
    if (!$condition) {
        throw new RuntimeException($message);
    }
}

final class FakeTransport implements Transport
{
    public array $requests = [];
    public function __construct(private array $statuses) {}
    public function send(string $url, string $apiKey, string $body): TransportResponse
    {
        $this->requests[] = ['url' => $url, 'key' => $apiKey, 'body' => $body];
        return new TransportResponse(array_shift($this->statuses) ?? 202);
    }
}

$transport = new FakeTransport([202]);
$logger = new KestrelLogger('http://127.0.0.1:18081', 'kst_test-only', 'checkout-api',
    batchSize: 10, transport: $transport, sleep: static fn (int $milliseconds) => null);
$id = $logger->log('ERROR', 'Authorization: Bearer private-secret', [
    'password' => 'private-secret', 'nested' => ['token' => 'private-secret', 'order_id' => '42'],
]);
check(is_string($id), 'event was not queued');
check($logger->close(), 'batch was not accepted');
check(count($transport->requests) === 1, 'expected one batch');
check($transport->requests[0]['key'] === 'kst_test-only', 'project key was not sent');
check(str_ends_with($transport->requests[0]['url'], '/api/v1/ingest/logs'), 'wrong ingestion path');
$event = json_decode($transport->requests[0]['body'], true, flags: JSON_THROW_ON_ERROR)['events'][0];
check($event['id'] === $id, 'event ID changed');
check(!str_contains($transport->requests[0]['body'], 'private-secret'), 'secret was not scrubbed');
check(!isset($event['attributes']['password'], $event['attributes']['nested']['token']), 'sensitive keys remain');
check($event['attributes']['nested']['order_id'] === '42', 'safe attribute was removed');

$transport = new FakeTransport([503, 503, 202]);
$waits = [];
$logger = new KestrelLogger('http://127.0.0.1:18081', 'kst_test-only', 'checkout-api',
    batchSize: 10, maxRetries: 1, transport: $transport,
    sleep: static function (int $milliseconds) use (&$waits): void { $waits[] = $milliseconds; });
$logger->log('WARN', 'Retry me');
check(!$logger->flush(), 'exhausted transient failures should retain the event');
check($logger->pendingCount() === 1, 'event was lost on transient failure');
check($logger->flush(), 'second flush did not retry');
check(count($transport->requests) === 3, 'unexpected retry count');
check($transport->requests[0]['body'] === $transport->requests[2]['body'], 'replay changed the event ID');
check($waits === [250], 'unexpected retry delay');

$transport = new FakeTransport([400]);
$logger = new KestrelLogger('http://127.0.0.1:18081', 'kst_test-only', 'checkout-api',
    maxRetries: 0, transport: $transport);
$logger->log('ERROR', 'Permanent rejection');
check(!$logger->flush(), 'permanent rejection should be reported');
check($logger->pendingCount() === 0 && $logger->droppedCount() === 1, 'permanent rejection was not dropped');

$transport = new FakeTransport([503]);
$logger = new KestrelLogger('http://127.0.0.1:18081', 'kst_test-only', 'checkout-api',
    batchSize: 2, maxQueueSize: 2, maxRetries: 0, transport: $transport);
check($logger->log('INFO', 'First') !== null, 'first event rejected');
check($logger->log('INFO', 'Second') !== null, 'second event rejected');
check($logger->log('INFO', 'Third') === null, 'full queue accepted an event');
check($logger->log('INFO', 'Bad trace', context: ['traceId' => 'not-hex']) === null, 'invalid context accepted');
check($logger->pendingCount() === 2 && $logger->droppedCount() === 2, 'queue counters are incorrect');

fwrite(STDOUT, "PHP SDK checks passed: batching, scrubbing, retry, replay, permanent failure, bounds, validation.\n");
