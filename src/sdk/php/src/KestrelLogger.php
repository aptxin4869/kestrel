<?php
declare(strict_types=1);

namespace Kestrel\Sdk;

use Closure;
use InvalidArgumentException;
use Throwable;

final class KestrelLogger
{
    private const LEVELS = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'];
    private array $queue = [];
    private int $droppedCount = 0;
    private bool $closed = false;
    private Transport $transport;
    private Closure $sleep;
    private string $url;

    public function __construct(
        string $endpoint,
        private readonly string $apiKey,
        private readonly string $service,
        private readonly string $environment = 'production',
        private readonly int $batchSize = 100,
        private readonly int $maxQueueSize = 10000,
        private readonly int $maxRetries = 3,
        ?Transport $transport = null,
        ?Closure $sleep = null,
    ) {
        $parts = parse_url($endpoint);
        if ($parts === false || !in_array($parts['scheme'] ?? '', ['http', 'https'], true) || empty($parts['host'])) {
            throw new InvalidArgumentException('Endpoint must be an HTTP URL');
        }
        if (!str_starts_with($apiKey, 'kst_')) {
            throw new InvalidArgumentException('Project API key is required');
        }
        if (!preg_match('/^[A-Za-z0-9._-]{1,120}$/', $service)) {
            throw new InvalidArgumentException('Invalid service');
        }
        if ($environment === '' || strlen($environment) > 80) {
            throw new InvalidArgumentException('Invalid environment');
        }
        if ($batchSize < 1 || $batchSize > 500 || $maxQueueSize < $batchSize || $maxRetries < 0 || $maxRetries > 10) {
            throw new InvalidArgumentException('Invalid SDK options');
        }
        $this->url = $parts['scheme'] . '://' . $parts['host']
            . (isset($parts['port']) ? ':' . $parts['port'] : '') . '/api/v1/ingest/logs';
        $this->transport = $transport ?? new CurlTransport();
        $this->sleep = $sleep ?? static fn (int $milliseconds) => usleep($milliseconds * 1000);
    }

    public function log(string $level, string $message, array $attributes = [], array $context = []): ?string
    {
        if ($this->closed || count($this->queue) >= $this->maxQueueSize) {
            return $this->reject();
        }
        try {
            if (!in_array($level, self::LEVELS, true) || trim($message) === '' || strlen($message) > 16384) {
                return $this->reject();
            }
            $allowedContext = ['traceId', 'spanId', 'requestId', 'userId', 'resource'];
            if (array_diff(array_keys($context), $allowedContext) !== []) {
                return $this->reject();
            }
            if (!self::hexOrEmpty($context['traceId'] ?? null, 32)
                || !self::hexOrEmpty($context['spanId'] ?? null, 16)
                || self::tooLong($context['requestId'] ?? null)
                || self::tooLong($context['userId'] ?? null)
                || isset($context['resource']) && !is_array($context['resource'])) {
                return $this->reject();
            }
            $id = self::uuid();
            $event = [
                'id' => $id,
                'timestamp' => gmdate('Y-m-d\TH:i:s\Z'),
                'environment' => $this->environment,
                'service' => $this->service,
                'level' => $level,
                'message' => Sanitizer::message($message),
                'attributes' => (object) Sanitizer::structured($attributes),
                'resource' => (object) Sanitizer::structured($context['resource'] ?? []),
            ];
            foreach (['traceId', 'spanId', 'requestId', 'userId'] as $field) {
                if (isset($context[$field])) {
                    $event[$field] = in_array($field, ['requestId', 'userId'], true)
                        ? Sanitizer::message($context[$field]) : $context[$field];
                }
            }
            if (strlen(json_encode($event, JSON_THROW_ON_ERROR)) > 65536) {
                return $this->reject();
            }
            $this->queue[] = $event;
            return $id;
        } catch (Throwable $exception) {
            return $this->reject();
        }
    }

    public function flush(): bool
    {
        $accepted = true;
        while ($this->queue !== []) {
            $batch = array_slice($this->queue, 0, $this->batchSize);
            $body = self::encode($batch);
            while (strlen($body) > 1048576 && count($batch) > 1) {
                array_pop($batch);
                $body = self::encode($batch);
            }
            $outcome = $this->send($body);
            if ($outcome === 'retry') {
                return false;
            }
            array_splice($this->queue, 0, count($batch));
            if ($outcome === 'rejected') {
                $this->droppedCount += count($batch);
                $accepted = false;
            }
        }
        return $accepted;
    }

    public function close(): bool
    {
        $this->closed = true;
        return $this->flush();
    }

    public function pendingCount(): int { return count($this->queue); }
    public function droppedCount(): int { return $this->droppedCount; }

    private function send(string $body): string
    {
        for ($attempt = 0; $attempt <= $this->maxRetries; $attempt++) {
            try {
                $response = $this->transport->send($this->url, $this->apiKey, $body);
            } catch (Throwable $exception) {
                $response = new TransportResponse(0);
            }
            if ($response->status === 202) {
                return 'accepted';
            }
            if (!in_array($response->status, [0, 429, 503], true)) {
                return 'rejected';
            }
            if ($attempt === $this->maxRetries) {
                return 'retry';
            }
            $delay = $response->retryAfterMilliseconds > 0
                ? min($response->retryAfterMilliseconds, 30000)
                : min(250 * (2 ** $attempt), 4000);
            try { ($this->sleep)($delay); }
            catch (Throwable $exception) { return 'retry'; }
        }
        return 'retry';
    }

    private function reject(): null { $this->droppedCount++; return null; }

    private static function encode(array $events): string
    {
        try { return json_encode(['events' => $events], JSON_THROW_ON_ERROR); }
        catch (\JsonException $exception) { throw new InvalidArgumentException('Validated event serialization failed', 0, $exception); }
    }

    private static function hexOrEmpty(mixed $value, int $length): bool
    {
        return $value === null || is_string($value) && preg_match('/^[0-9a-fA-F]{' . $length . '}$/', $value) === 1;
    }

    private static function tooLong(mixed $value): bool
    {
        return $value !== null && (!is_string($value) || strlen($value) > 256);
    }

    private static function uuid(): string
    {
        $bytes = random_bytes(16);
        $bytes[6] = chr((ord($bytes[6]) & 0x0f) | 0x40);
        $bytes[8] = chr((ord($bytes[8]) & 0x3f) | 0x80);
        $hex = bin2hex($bytes);
        return substr($hex, 0, 8) . '-' . substr($hex, 8, 4) . '-' . substr($hex, 12, 4)
            . '-' . substr($hex, 16, 4) . '-' . substr($hex, 20);
    }
}
