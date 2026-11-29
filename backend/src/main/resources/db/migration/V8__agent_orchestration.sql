-- Phase 6: agent setups, task contracts, agent runs, submissions, budgets and run tokens.

CREATE TABLE brain.agent_definitions (
    id                   uuid PRIMARY KEY,
    organization_id      uuid NOT NULL REFERENCES brain.organizations (id),
    key                  text NOT NULL CHECK (
        key IN ('PROJECT_MANAGER', 'ARCHITECT', 'BACKEND', 'FRONTEND', 'QA', 'DEVOPS')
        OR key ~ '^CUSTOM_[A-Z0-9_]{1,40}$'),
    name                 text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 80),
    description          text NOT NULL DEFAULT '' CHECK (char_length(description) <= 500),
    approver_job_role_id uuid NOT NULL,
    is_standard          boolean NOT NULL DEFAULT false,
    active               boolean NOT NULL DEFAULT true,
    current_version_id   uuid,
    created_by           uuid NOT NULL REFERENCES brain.profiles (id),
    created_at           timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_definitions_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT agent_definitions_organization_key_key UNIQUE (organization_id, key),
    CONSTRAINT agent_definitions_job_role_fkey FOREIGN KEY (organization_id, approver_job_role_id)
        REFERENCES brain.job_roles (organization_id, id)
);

-- A version is never changed after it is saved, so old runs keep the exact setup they used.
CREATE TABLE brain.agent_definition_versions (
    id                   uuid PRIMARY KEY,
    organization_id      uuid NOT NULL REFERENCES brain.organizations (id),
    agent_id             uuid NOT NULL,
    version              integer NOT NULL CHECK (version > 0),
    role_prompt          text NOT NULL CHECK (char_length(role_prompt) BETWEEN 1 AND 20000),
    playbook             text NOT NULL DEFAULT '' CHECK (char_length(playbook) <= 50000),
    allowed_tools        text[] NOT NULL CHECK (allowed_tools <@ ARRAY['list_projects', 'search_knowledge',
        'get_architecture', 'list_stories', 'list_tasks', 'list_job_roles', 'list_notes']::text[]),
    provider             text NOT NULL CHECK (char_length(provider) BETWEEN 1 AND 60),
    model                text NOT NULL CHECK (char_length(model) BETWEEN 1 AND 200),
    max_tokens_per_run   integer NOT NULL DEFAULT 60000 CHECK (max_tokens_per_run BETWEEN 1000 AND 500000),
    max_cost_usd_per_run numeric(10, 4) NOT NULL DEFAULT 0.50 CHECK (max_cost_usd_per_run BETWEEN 0 AND 10),
    max_steps            integer NOT NULL DEFAULT 20 CHECK (max_steps BETWEEN 1 AND 50),
    output_kind          text NOT NULL CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES',
        'RELEASE_STEPS', 'TASK_BREAKDOWN', 'DOCUMENT')),
    created_by           uuid NOT NULL REFERENCES brain.profiles (id),
    created_at           timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_definition_versions_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT agent_definition_versions_number_key UNIQUE (organization_id, agent_id, version),
    CONSTRAINT agent_definition_versions_agent_id_key UNIQUE (organization_id, agent_id, id),
    CONSTRAINT agent_definition_versions_agent_fkey FOREIGN KEY (organization_id, agent_id)
        REFERENCES brain.agent_definitions (organization_id, id)
);

-- The current version must belong to the same agent.
ALTER TABLE brain.agent_definitions ADD CONSTRAINT agent_definitions_current_version_fkey
    FOREIGN KEY (organization_id, id, current_version_id)
    REFERENCES brain.agent_definition_versions (organization_id, agent_id, id);

-- task_id is a historical id with no foreign key, so contracts and run records remain after a task is deleted.
CREATE TABLE brain.task_contracts (
    id                  uuid PRIMARY KEY,
    organization_id     uuid NOT NULL REFERENCES brain.organizations (id),
    project_id          uuid NOT NULL,
    task_id             uuid NOT NULL,
    version             integer NOT NULL CHECK (version > 0),
    goal                text NOT NULL CHECK (char_length(goal) BETWEEN 1 AND 2000),
    acceptance_criteria jsonb NOT NULL CHECK (jsonb_typeof(acceptance_criteria) = 'array'
        AND jsonb_array_length(acceptance_criteria) BETWEEN 1 AND 20),
    inputs              jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(inputs) = 'object'),
    output_kind         text NOT NULL CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES',
        'RELEASE_STEPS', 'TASK_BREAKDOWN', 'DOCUMENT')),
    checks              text[] NOT NULL CHECK (checks <@ ARRAY['CRITERIA_ANSWERED', 'SCHEMA_VALID',
        'REQUIRED_SECTIONS', 'SIZE_LIMITS', 'SAFE_PATHS']::text[]),
    created_by          uuid NOT NULL REFERENCES brain.profiles (id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT task_contracts_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT task_contracts_version_key UNIQUE (organization_id, task_id, version),
    CONSTRAINT task_contracts_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);

-- Agent runs and contract drafts are AI runs. Only analysis and story runs belong to a document.
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_run_type_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_run_type_check
    CHECK (run_type IN ('ANALYSIS', 'STORIES', 'ARCHITECTURE', 'AGENT', 'CONTRACT_DRAFT'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_status_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_status_check
    CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'NEEDS_INPUT', 'LIMIT_REACHED'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_document_matches_type;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_document_matches_type
    CHECK ((run_type IN ('ANALYSIS', 'STORIES')) = (document_id IS NOT NULL));
ALTER TABLE brain.ai_runs ADD COLUMN task_id uuid;
ALTER TABLE brain.ai_runs ADD COLUMN agent_version_id uuid;
ALTER TABLE brain.ai_runs ADD COLUMN contract_version integer CHECK (contract_version > 0);
ALTER TABLE brain.ai_runs ADD COLUMN previous_task_status text
    CHECK (previous_task_status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_REVIEW', 'DONE'));
ALTER TABLE brain.ai_runs ADD COLUMN steps_used integer NOT NULL DEFAULT 0 CHECK (steps_used >= 0);
ALTER TABLE brain.ai_runs ADD COLUMN reason text CHECK (char_length(reason) <= 1000);
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_agent_fields CHECK (run_type <> 'AGENT' OR (task_id IS NOT NULL
    AND agent_version_id IS NOT NULL AND contract_version IS NOT NULL AND previous_task_status IS NOT NULL));
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_agent_version_fkey FOREIGN KEY (organization_id, agent_version_id)
    REFERENCES brain.agent_definition_versions (organization_id, id);

CREATE UNIQUE INDEX ai_runs_one_active_agent_per_task
    ON brain.ai_runs (organization_id, task_id)
    WHERE run_type = 'AGENT' AND status IN ('QUEUED', 'RUNNING');
CREATE INDEX ai_runs_task_agent_created_idx
    ON brain.ai_runs (organization_id, task_id, created_at DESC) WHERE run_type = 'AGENT';
CREATE INDEX ai_runs_org_created_idx ON brain.ai_runs (organization_id, created_at DESC);

CREATE TABLE brain.agent_run_steps (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    ai_run_id        uuid NOT NULL,
    step             integer NOT NULL CHECK (step > 0),
    kind             text NOT NULL CHECK (kind IN ('MODEL', 'TOOL')),
    tool_name        text CHECK (char_length(tool_name) <= 100),
    argument_summary text CHECK (char_length(argument_summary) <= 300),
    input_tokens     integer NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens    integer NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    duration_ms      integer NOT NULL DEFAULT 0 CHECK (duration_ms >= 0),
    outcome          text NOT NULL CHECK (outcome IN ('OK', 'ERROR', 'DENIED')),
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_run_steps_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT agent_run_steps_number_key UNIQUE (organization_id, ai_run_id, step),
    CONSTRAINT agent_run_steps_run_fkey FOREIGN KEY (organization_id, ai_run_id)
        REFERENCES brain.ai_runs (organization_id, id)
);

CREATE TABLE brain.agent_submissions (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    project_id       uuid NOT NULL,
    task_id          uuid NOT NULL,
    ai_run_id        uuid NOT NULL,
    contract_version integer NOT NULL CHECK (contract_version > 0),
    output_kind      text NOT NULL CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES',
        'RELEASE_STEPS', 'TASK_BREAKDOWN', 'DOCUMENT')),
    content          jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    criteria_report  jsonb NOT NULL CHECK (jsonb_typeof(criteria_report) = 'array'),
    check_results    jsonb NOT NULL CHECK (jsonb_typeof(check_results) = 'array'),
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT agent_submissions_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT agent_submissions_run_key UNIQUE (organization_id, ai_run_id),
    CONSTRAINT agent_submissions_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT agent_submissions_run_fkey FOREIGN KEY (organization_id, ai_run_id)
        REFERENCES brain.ai_runs (organization_id, id)
);
CREATE INDEX agent_submissions_task_idx ON brain.agent_submissions (organization_id, task_id, created_at DESC);

CREATE TABLE brain.organization_budgets (
    organization_id     uuid PRIMARY KEY REFERENCES brain.organizations (id),
    monthly_limit_usd   numeric(10, 2) NOT NULL DEFAULT 5.00 CHECK (monthly_limit_usd BETWEEN 0 AND 100000),
    monthly_token_limit bigint NOT NULL DEFAULT 2000000 CHECK (monthly_token_limit BETWEEN 0 AND 10000000000),
    warn_percent        integer NOT NULL DEFAULT 80 CHECK (warn_percent BETWEEN 1 AND 100),
    updated_by          uuid REFERENCES brain.profiles (id),
    updated_at          timestamptz NOT NULL DEFAULT now()
);

-- A run token belongs to one agent run, only reads, and carries the tools that run may use.
ALTER TABLE brain.access_tokens ADD COLUMN kind text NOT NULL DEFAULT 'PERSONAL'
    CHECK (kind IN ('PERSONAL', 'AGENT_RUN'));
ALTER TABLE brain.access_tokens ADD COLUMN ai_run_id uuid;
ALTER TABLE brain.access_tokens ADD COLUMN allowed_tools text[];
ALTER TABLE brain.access_tokens ADD CONSTRAINT access_tokens_run_matches_kind
    CHECK ((kind = 'AGENT_RUN') = (ai_run_id IS NOT NULL));
ALTER TABLE brain.access_tokens ADD CONSTRAINT access_tokens_run_limits CHECK (
    (kind = 'PERSONAL' AND allowed_tools IS NULL)
    OR (kind = 'AGENT_RUN' AND scope = 'READ' AND allowed_tools IS NOT NULL AND allowed_tools <@ ARRAY['list_projects',
        'search_knowledge', 'get_architecture', 'list_stories', 'list_tasks', 'list_job_roles', 'list_notes']::text[]));
ALTER TABLE brain.access_tokens ADD CONSTRAINT access_tokens_run_fkey FOREIGN KEY (organization_id, ai_run_id)
    REFERENCES brain.ai_runs (organization_id, id);
CREATE INDEX access_tokens_run_idx ON brain.access_tokens (organization_id, ai_run_id) WHERE ai_run_id IS NOT NULL;

DROP FUNCTION brain.resolve_access_token(text);

-- A run token resolves only while its run is active, even if revoking it was missed.
CREATE FUNCTION brain.resolve_access_token(presented_hash text)
    RETURNS TABLE (token_id uuid, user_id uuid, org_id uuid, scope text, kind text, ai_run_id uuid,
        allowed_tools text[])
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    UPDATE brain.access_tokens t SET last_used_at = now()
    WHERE t.token_hash = presented_hash AND t.revoked_at IS NULL AND t.expires_at > now()
      AND (t.last_used_at IS NULL OR t.last_used_at < now() - interval '1 minute');
    RETURN QUERY
        SELECT t.id, t.user_id, t.organization_id, t.scope, t.kind, t.ai_run_id, t.allowed_tools
        FROM brain.access_tokens t
        WHERE t.token_hash = presented_hash AND t.revoked_at IS NULL AND t.expires_at > now()
          AND (t.kind = 'PERSONAL' OR EXISTS (
              SELECT 1 FROM brain.ai_runs r
              WHERE r.organization_id = t.organization_id AND r.id = t.ai_run_id
                AND r.status IN ('QUEUED', 'RUNNING')));
END;
$$;
REVOKE ALL ON FUNCTION brain.resolve_access_token(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.resolve_access_token(text) TO brain_app;

ALTER TABLE brain.task_reviews ADD COLUMN agent_run_id uuid;
ALTER TABLE brain.task_reviews ADD CONSTRAINT task_reviews_agent_run_fkey FOREIGN KEY (organization_id, agent_run_id)
    REFERENCES brain.ai_runs (organization_id, id);

-- Abandoned agent runs need their task and token restored, so they are returned to the backend instead.
CREATE OR REPLACE FUNCTION brain.fail_abandoned_ai_runs() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    affected integer;
BEGIN
    UPDATE brain.ai_runs
    SET status = 'FAILED', error_code = 'ABANDONED', finished_at = now()
    WHERE status IN ('QUEUED', 'RUNNING') AND run_type <> 'AGENT';
    GET DIAGNOSTICS affected = ROW_COUNT;
    RETURN affected;
END;
$$;

CREATE FUNCTION brain.fail_abandoned_agent_runs()
    RETURNS TABLE (run_id uuid, org_id uuid, task_id uuid, requested_by uuid, previous_task_status text)
    LANGUAGE sql SECURITY DEFINER SET search_path = '' AS $$
    UPDATE brain.ai_runs r
    SET status = 'FAILED', error_code = 'ABANDONED', finished_at = now()
    WHERE r.run_type = 'AGENT' AND r.status IN ('QUEUED', 'RUNNING')
    RETURNING r.id, r.organization_id, r.task_id, r.requested_by, r.previous_task_status
$$;
REVOKE ALL ON FUNCTION brain.fail_abandoned_agent_runs() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.fail_abandoned_agent_runs() TO brain_app;

-- The backend replaces the placeholder prompts at startup. That crosses organizations, so it gets only the ids of
-- standard agents still on their placeholder.
CREATE POLICY agent_definitions_placeholder_select ON brain.agent_definitions FOR SELECT TO brain_migrator
    USING (is_standard);
CREATE POLICY agent_definition_versions_placeholder_select ON brain.agent_definition_versions FOR SELECT TO brain_migrator
    USING (version = 1);

CREATE FUNCTION brain.placeholder_agents()
    RETURNS TABLE (org_id uuid, agent_id uuid, agent_key text, created_by uuid)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT d.organization_id, d.id, d.key, d.created_by
    FROM brain.agent_definitions d
    JOIN brain.agent_definition_versions v ON v.organization_id = d.organization_id AND v.id = d.current_version_id
    WHERE d.is_standard AND v.version = 1 AND v.role_prompt LIKE 'Standard % agent. Prompt version std-1.'
$$;
REVOKE ALL ON FUNCTION brain.placeholder_agents() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.placeholder_agents() TO brain_app;

-- Existing organizations get the standard agents and a budget. The prompts are placeholders that the backend
-- replaces with the repository files. FORCE RLS also applies to the owner, so lift it for this backfill only.
ALTER TABLE brain.organizations NO FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.job_roles NO FORCE ROW LEVEL SECURITY;

INSERT INTO brain.organization_budgets (organization_id)
SELECT id FROM brain.organizations;

INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, is_standard, created_by)
SELECT gen_random_uuid(), o.id, standard.key, standard.name, j.id, true, o.created_by
FROM brain.organizations o
CROSS JOIN (VALUES
    ('PROJECT_MANAGER', 'Project Manager agent', 'Project Manager'),
    ('ARCHITECT', 'Architect agent', 'Architect'),
    ('BACKEND', 'Backend agent', 'Backend'),
    ('FRONTEND', 'Frontend agent', 'Frontend'),
    ('QA', 'QA agent', 'QA'),
    ('DEVOPS', 'DevOps agent', 'DevOps')) AS standard (key, name, role_name)
JOIN brain.job_roles j ON j.organization_id = o.id AND lower(j.name) = lower(standard.role_name) AND j.active;

INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, allowed_tools,
    provider, model, output_kind, created_by)
SELECT gen_random_uuid(), d.organization_id, d.id, 1,
    'Standard ' || replace(d.name, ' agent', '') || ' agent. Prompt version std-1.',
    ARRAY['list_projects', 'search_knowledge', 'get_architecture', 'list_stories', 'list_tasks', 'list_job_roles',
        'list_notes'],
    'groq', 'openai/gpt-oss-120b',
    CASE d.key
        WHEN 'PROJECT_MANAGER' THEN 'TASK_BREAKDOWN'
        WHEN 'ARCHITECT' THEN 'DESIGN_NOTES'
        WHEN 'QA' THEN 'TEST_CASES'
        WHEN 'DEVOPS' THEN 'RELEASE_STEPS'
        ELSE 'DRAFT_CODE'
    END,
    d.created_by
FROM brain.agent_definitions d;

UPDATE brain.agent_definitions d SET current_version_id = v.id
FROM brain.agent_definition_versions v
WHERE v.organization_id = d.organization_id AND v.agent_id = d.id;

ALTER TABLE brain.organizations FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.job_roles FORCE ROW LEVEL SECURITY;

ALTER TABLE brain.agent_definitions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_definitions FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_definition_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_definition_versions FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.task_contracts ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.task_contracts FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_run_steps ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_run_steps FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_submissions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_submissions FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.organization_budgets ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.organization_budgets FORCE ROW LEVEL SECURITY;

CREATE POLICY agent_definitions_tenant ON brain.agent_definitions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY agent_definition_versions_tenant ON brain.agent_definition_versions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY task_contracts_tenant ON brain.task_contracts FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY agent_run_steps_tenant ON brain.agent_run_steps FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY agent_submissions_tenant ON brain.agent_submissions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY organization_budgets_tenant ON brain.organization_budgets FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id())
    WITH CHECK (organization_id = brain.current_org_id());

-- Versions, contracts, steps and submissions are append-only: no UPDATE or DELETE grant.
GRANT SELECT, INSERT, UPDATE ON brain.agent_definitions, brain.organization_budgets TO brain_app;
GRANT SELECT, INSERT ON brain.agent_definition_versions, brain.task_contracts, brain.agent_run_steps,
    brain.agent_submissions TO brain_app;
