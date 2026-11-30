<?php
declare(strict_types=1);

namespace Kestrel\Sdk;

use InvalidArgumentException;

final class Sanitizer
{
    private const SENSITIVE = [
        'password', 'passwd', 'secret', 'token', 'accesstoken', 'refreshtoken',
        'apikey', 'xapikey', 'authorization', 'cookie', 'setcookie',
        'clientsecret', 'privatekey', 'sessionid', 'jwt',
    ];

    public static function message(string $raw): string
    {
        $masked = preg_replace('/^(authorization|cookie|set-cookie)\s*:\s*.*$/im', '$1: [REDACTED]', $raw) ?? $raw;
        $masked = preg_replace('/\b(password|passwd|token|secret|api[_-]?key|authorization|cookie)\s*[:=]\s*(?:Bearer\s+)?([^\s,;]+)/i', '$1=[REDACTED]', $masked) ?? $masked;
        return preg_replace('/\bBearer\s+[A-Za-z0-9._~+\/-]+={0,2}/i', 'Bearer [REDACTED]', $masked) ?? $masked;
    }

    public static function structured(array $raw): array
    {
        return self::scrub($raw, 0);
    }

    private static function scrub(mixed $value, int $depth): mixed
    {
        if ($depth > 4) {
            throw new InvalidArgumentException('Structured data exceeds maximum depth');
        }
        if ($value === null || is_bool($value) || is_int($value)) {
            return $value;
        }
        if (is_float($value)) {
            if (!is_finite($value)) {
                throw new InvalidArgumentException('Number must be finite');
            }
            return $value;
        }
        if (is_string($value)) {
            if (strlen($value) > 4096) {
                throw new InvalidArgumentException('Structured value is too long');
            }
            return self::message($value);
        }
        if (is_array($value)) {
            if (count($value) > 64) {
                throw new InvalidArgumentException('Structured data is too large');
            }
            if (array_is_list($value)) {
                return array_map(static fn (mixed $item): mixed => self::scrub($item, $depth + 1), $value);
            }
            $clean = [];
            foreach ($value as $key => $item) {
                if (!is_string($key)) {
                    throw new InvalidArgumentException('Structured keys must be strings');
                }
                $normalized = strtolower(preg_replace('/[^A-Za-z0-9]/', '', $key) ?? '');
                if (!in_array($normalized, self::SENSITIVE, true)) {
                    $clean[$key] = self::scrub($item, $depth + 1);
                }
            }
            return $clean;
        }
        throw new InvalidArgumentException('Structured values must be JSON compatible');
    }
}
