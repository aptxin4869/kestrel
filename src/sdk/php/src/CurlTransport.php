<?php
declare(strict_types=1);

namespace Kestrel\Sdk;

final class CurlTransport implements Transport
{
    public function send(string $url, string $apiKey, string $body): TransportResponse
    {
        $handle = curl_init($url);
        if ($handle === false) {
            return new TransportResponse(0);
        }
        $retryAfter = 0;
        curl_setopt_array($handle, [
            CURLOPT_POST => true,
            CURLOPT_POSTFIELDS => $body,
            CURLOPT_HTTPHEADER => ['Content-Type: application/json', 'Authorization: Kestrel ' . $apiKey],
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_CONNECTTIMEOUT_MS => 3000,
            CURLOPT_TIMEOUT_MS => 10000,
            CURLOPT_HEADERFUNCTION => static function ($handle, string $header) use (&$retryAfter): int {
                if (stripos($header, 'Retry-After:') === 0) {
                    $seconds = trim(substr($header, strlen('Retry-After:')));
                    if (ctype_digit($seconds)) {
                        $retryAfter = min((int) $seconds * 1000, 30000);
                    }
                }
                return strlen($header);
            },
        ]);
        curl_exec($handle);
        $status = curl_errno($handle) === 0 ? (int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE) : 0;
        return new TransportResponse($status, $retryAfter);
    }
}
