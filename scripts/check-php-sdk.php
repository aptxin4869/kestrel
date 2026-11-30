<?php
declare(strict_types=1);

spl_autoload_register(static function (string $class): void {
    $prefix = 'Kestrel\\Sdk\\';
    if (str_starts_with($class, $prefix)) {
        require dirname(__DIR__) . '/src/sdk/php/src/' . str_replace('\\', '/', substr($class, strlen($prefix))) . '.php';
    }
});

use Kestrel\Sdk\KestrelLogger;

$queryUrl = rtrim(getenv('KESTREL_QUERY_URL') ?: 'http://127.0.0.1:18080', '/');
$ingestUrl = rtrim(getenv('KESTREL_INGEST_URL') ?: 'http://127.0.0.1:18081', '/');

function callApi(string $method, string $url, ?array $body = null, ?string $token = null): array
{
    $handle = curl_init($url);
    $headers = ['Accept: application/json'];
    if ($body !== null) {
        $headers[] = 'Content-Type: application/json';
        curl_setopt($handle, CURLOPT_POSTFIELDS, json_encode($body, JSON_THROW_ON_ERROR));
    }
    if ($token !== null) {
        $headers[] = 'Authorization: Bearer ' . $token;
    }
    curl_setopt_array($handle, [
        CURLOPT_CUSTOMREQUEST => $method,
        CURLOPT_HTTPHEADER => $headers,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_CONNECTTIMEOUT_MS => 3000,
        CURLOPT_TIMEOUT_MS => 10000,
    ]);
    $raw = curl_exec($handle);
    $status = (int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE);
    if ($raw === false || $status < 200 || $status >= 300) {
        throw new RuntimeException("$method $url returned HTTP $status");
    }
    $decoded = json_decode($raw, true, flags: JSON_THROW_ON_ERROR);
    return $decoded['data'] ?? [];
}

$suffix = bin2hex(random_bytes(5));
$session = callApi('POST', "$queryUrl/api/v1/auth/register", [
    'email' => "php-sdk-$suffix@example.test",
    'password' => 'Test-only-password-123456',
    'displayName' => 'PHP SDK Test',
    'organizationName' => 'PHP SDK Org',
    'organizationSlug' => "php-sdk-$suffix",
]);
$project = callApi('POST', "$queryUrl/api/v1/organizations/{$session['organizationId']}/projects",
    ['slug' => 'sample-api', 'name' => 'Sample API'], $session['accessToken']);
$key = callApi('POST', "$queryUrl/api/v1/projects/{$project['id']}/keys",
    ['name' => 'PHP SDK integration'], $session['accessToken']);

$logger = new KestrelLogger($ingestUrl, $key['key'], 'php-sdk-test', 'production');
$eventId = $logger->log('ERROR', 'password=private-test', [
    'token' => 'private-test', 'http_status' => 504,
]);
if ($eventId === null || !$logger->close()) {
    throw new RuntimeException('PHP SDK did not send its batch');
}

$found = false;
for ($attempt = 0; $attempt < 60; $attempt++) {
    $logs = callApi('GET', "$queryUrl/api/v1/logs?projectId={$project['id']}", token: $session['accessToken']);
    foreach ($logs as $log) {
        if (($log['id'] ?? null) !== $eventId) {
            continue;
        }
        if (str_contains($log['message'], 'private-test') || isset($log['attributes']['token'])) {
            throw new RuntimeException('Sensitive data was not scrubbed');
        }
        $found = true;
        break;
    }
    if ($found) {
        break;
    }
    sleep(2);
}
if (!$found) {
    throw new RuntimeException('PHP SDK log did not become queryable');
}
fwrite(STDOUT, "PHP SDK integration check passed.\n");
