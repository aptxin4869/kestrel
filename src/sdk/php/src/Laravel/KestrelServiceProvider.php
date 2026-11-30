<?php
declare(strict_types=1);

namespace Kestrel\Sdk\Laravel;

use Illuminate\Support\ServiceProvider;
use Kestrel\Sdk\KestrelLogger;

final class KestrelServiceProvider extends ServiceProvider
{
    public function register(): void
    {
        $this->app->singleton(KestrelLogger::class, function ($app): KestrelLogger {
            $settings = $app['config']->get('services.kestrel', []);
            return new KestrelLogger(
                endpoint: (string) ($settings['endpoint'] ?? ''),
                apiKey: (string) ($settings['api_key'] ?? ''),
                service: (string) ($settings['service'] ?? ''),
                environment: (string) ($settings['environment'] ?? 'production'),
            );
        });
    }

    public function boot(): void
    {
        $this->app->terminating(function (): void {
            if ($this->app->resolved(KestrelLogger::class)) {
                try {
                    $this->app->make(KestrelLogger::class)->close();
                } catch (\Throwable) {
                    // Telemetry failures must not fail the application response.
                }
            }
        });
    }
}
