CREATE DATABASE IF NOT EXISTS kestrel;

CREATE TABLE IF NOT EXISTS kestrel.logs
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    environment LowCardinality(String),
    service LowCardinality(String),
    observed_at DateTime64(3, 'UTC'),
    received_at DateTime64(3, 'UTC'),
    level Enum8('TRACE' = 1, 'DEBUG' = 2, 'INFO' = 3, 'WARN' = 4, 'ERROR' = 5, 'FATAL' = 6),
    message String,
    trace_id String,
    span_id String,
    request_id String,
    user_id String,
    attributes_json String,
    resource_json String,
    INDEX message_token message TYPE tokenbf_v1(32768, 3, 0) GRANULARITY 4,
    INDEX service_set service TYPE set(100) GRANULARITY 4,
    INDEX trace_bloom trace_id TYPE bloom_filter(0.01) GRANULARITY 4
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(observed_at)
ORDER BY (organization_id, project_id, environment, observed_at, id)
TTL observed_at + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS kestrel.error_events
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    issue_id UUID,
    environment LowCardinality(String),
    service LowCardinality(String),
    observed_at DateTime64(3, 'UTC'),
    exception_type String,
    message String,
    stacktrace_json String,
    trace_id String,
    user_id String,
    release String,
    attributes_json String
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(observed_at)
ORDER BY (organization_id, project_id, issue_id, observed_at, id)
TTL observed_at + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS kestrel.spans
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    environment LowCardinality(String),
    service LowCardinality(String),
    trace_id String,
    span_id String,
    parent_span_id String,
    operation String,
    started_at DateTime64(3, 'UTC'),
    duration_ns UInt64,
    status LowCardinality(String),
    attributes_json String
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(started_at)
ORDER BY (organization_id, project_id, trace_id, started_at, id)
TTL started_at + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS kestrel.traces
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    environment LowCardinality(String),
    trace_id String,
    root_service LowCardinality(String),
    started_at DateTime64(3, 'UTC'),
    duration_ns UInt64,
    span_count UInt32,
    has_error Bool
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(started_at)
ORDER BY (organization_id, project_id, started_at, trace_id, id)
TTL started_at + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS kestrel.transactions
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    environment LowCardinality(String),
    service LowCardinality(String),
    operation String,
    trace_id String,
    observed_at DateTime64(3, 'UTC'),
    duration_ns UInt64,
    status_code UInt16,
    has_error Bool,
    attributes_json String
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(observed_at)
ORDER BY (organization_id, project_id, service, observed_at, id)
TTL observed_at + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS kestrel.metrics
(
    id UUID,
    organization_id UUID,
    project_id UUID,
    environment LowCardinality(String),
    service LowCardinality(String),
    observed_at DateTime64(3, 'UTC'),
    name String,
    kind Enum8('COUNTER' = 1, 'GAUGE' = 2, 'HISTOGRAM' = 3),
    value Float64,
    attributes_json String
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(observed_at)
ORDER BY (organization_id, project_id, name, observed_at, id)
TTL observed_at + INTERVAL 30 DAY DELETE;
