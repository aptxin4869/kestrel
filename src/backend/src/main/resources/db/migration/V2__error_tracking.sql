ALTER TABLE api_keys
    ALTER COLUMN scopes SET DEFAULT ARRAY['ingest:logs', 'ingest:events']::TEXT[];

UPDATE api_keys SET scopes = array_append(scopes, 'ingest:events')
WHERE NOT ('ingest:events' = ANY(scopes));

CREATE TABLE processed_error_events (
    organization_id UUID NOT NULL,
    project_id UUID NOT NULL,
    event_id UUID NOT NULL,
    issue_id UUID NOT NULL,
    payload_json JSONB NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    stored_at TIMESTAMPTZ,
    PRIMARY KEY (project_id, event_id),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects(organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, issue_id) REFERENCES issues(organization_id, id) ON DELETE CASCADE
);
CREATE INDEX processed_error_events_issue_idx ON processed_error_events (issue_id, processed_at DESC);
