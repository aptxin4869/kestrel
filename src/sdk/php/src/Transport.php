<?php
declare(strict_types=1);

namespace Kestrel\Sdk;

interface Transport
{
    public function send(string $url, string $apiKey, string $body): TransportResponse;
}
