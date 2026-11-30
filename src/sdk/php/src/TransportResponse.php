<?php
declare(strict_types=1);

namespace Kestrel\Sdk;

final readonly class TransportResponse
{
    public function __construct(public int $status, public int $retryAfterMilliseconds = 0)
    {
    }
}
