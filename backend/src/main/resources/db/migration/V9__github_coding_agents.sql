-- Phase 7: GitHub repositories, pull requests, workers, approval at a commit, and Jira.

-- Each GitHub App installation belongs to the first organization that links it, so no other organization can reach
-- its repositories by guessing its number.
CREATE TABLE brain.github_installations (
    installation_id bigint PRIMARY KEY CHECK (installation_id > 0),
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    claimed_at      timestamptz NOT NULL DEFAULT now()
);

-- One linked GitHub repository per project.
CREATE TABLE brain.project_repositories (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    github_owner    text NOT NULL CHECK (char_length(github_owner) BETWEEN 1 AND 100),
    github_repo     text NOT NULL CHECK (char_length(github_repo) BETWEEN 1 AND 100),
    github_repo_id  bigint NOT NULL CHECK (github_repo_id > 0),
    installation_id bigint NOT NULL CHECK (installation_id > 0),
    default_branch  text NOT NULL CHECK (char_length(default_branch) BETWEEN 1 AND 255),
    linked_by       uuid NOT NULL REFERENCES brain.profiles (id),
    linked_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT project_repositories_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT project_repositories_project_key UNIQUE (organization_id, project_id),
    CONSTRAINT project_repositories_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);

-- task_id is a historical id with no foreign key, like contracts and runs. repository_id has none either, so the
-- history stays after a repository is unlinked.
CREATE TABLE brain.task_pull_requests (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    task_id         uuid NOT NULL,
    repository_id   uuid NOT NULL,
    branch          text NOT NULL CHECK (char_length(branch) BETWEEN 1 AND 255),
    number          integer NOT NULL CHECK (number > 0),
    url             text NOT NULL CHECK (url LIKE 'https://github.com/%' AND char_length(url) <= 500),
    state           text NOT NULL CHECK (state IN ('OPEN', 'MERGED', 'CLOSED')),
    head_sha        text NOT NULL CHECK (char_length(head_sha) BETWEEN 1 AND 64),
    approved_sha    text CHECK (char_length(approved_sha) BETWEEN 1 AND 64),
    merged_sha      text CHECK (char_length(merged_sha) BETWEEN 1 AND 64),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT task_pull_requests_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT task_pull_requests_branch_key UNIQUE (organization_id, repository_id, branch),
    CONSTRAINT task_pull_requests_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE UNIQUE INDEX task_pull_requests_one_open_per_task
    ON brain.task_pull_requests (organization_id, task_id) WHERE state = 'OPEN';
CREATE INDEX task_pull_requests_open_idx ON brain.task_pull_requests (organization_id) WHERE state = 'OPEN';

-- A one-time ticket a worker exchanges for its run's credentials.
CREATE TABLE brain.worker_tickets (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    ai_run_id       uuid NOT NULL,
    ticket_hash     bytea NOT NULL,
    expires_at      timestamptz NOT NULL,
    used_at         timestamptz,
    CONSTRAINT worker_tickets_run_key UNIQUE (organization_id, ai_run_id),
    CONSTRAINT worker_tickets_hash_key UNIQUE (ticket_hash),
    CONSTRAINT worker_tickets_run_fkey FOREIGN KEY (organization_id, ai_run_id)
        REFERENCES brain.ai_runs (organization_id, id)
);

-- A worker has no session, so it redeems its ticket through this function. It works once, before expiry, while the
-- run is still queued.
-- Redeeming (whose RETURNING checks the updated row) and the watchdog both read tickets across organizations. Only
-- hashes of single-use, short-lived values are stored, so nothing here can be reused.
CREATE POLICY worker_tickets_redeem_select ON brain.worker_tickets FOR SELECT TO brain_migrator
    USING (true);
CREATE POLICY worker_tickets_redeem_update ON brain.worker_tickets FOR UPDATE TO brain_migrator
    USING (used_at IS NULL) WITH CHECK (used_at IS NOT NULL);

CREATE FUNCTION brain.redeem_worker_ticket(presented bytea)
    RETURNS TABLE (org_id uuid, run_id uuid, requested_by uuid)
    LANGUAGE sql SECURITY DEFINER SET search_path = '' AS $$
    UPDATE brain.worker_tickets t SET used_at = now()
    FROM brain.ai_runs r
    WHERE t.ticket_hash = presented AND t.used_at IS NULL AND t.expires_at > now()
      AND r.organization_id = t.organization_id AND r.id = t.ai_run_id AND r.status = 'QUEUED'
    RETURNING t.organization_id, t.ai_run_id, r.requested_by
$$;
REVOKE ALL ON FUNCTION brain.redeem_worker_ticket(bytea) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.redeem_worker_ticket(bytea) TO brain_app;

ALTER TABLE brain.ai_runs ADD COLUMN worker_handle text CHECK (char_length(worker_handle) <= 200);
ALTER TABLE brain.ai_runs ADD COLUMN last_heartbeat_at timestamptz;
ALTER TABLE brain.ai_runs ADD COLUMN worker_seconds integer NOT NULL DEFAULT 0 CHECK (worker_seconds >= 0);

-- The watchdog crosses organizations, so it gets only the coding runs whose worker went silent, ran past its time,
-- or never claimed its ticket. Only coding runs have tickets. It changes nothing itself.
CREATE FUNCTION brain.stale_coding_runs(heartbeat_seconds integer, time_seconds integer)
    RETURNS TABLE (run_id uuid, org_id uuid, requested_by uuid, worker_handle text, reason text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT r.id, r.organization_id, r.requested_by, r.worker_handle,
        CASE
            WHEN r.status = 'QUEUED' THEN 'WORKER_START_FAILED'
            WHEN r.started_at < now() - make_interval(secs => time_seconds) THEN 'TIME_CAP'
            ELSE 'HEARTBEAT_LOST'
        END
    FROM brain.ai_runs r
    JOIN brain.worker_tickets t ON t.organization_id = r.organization_id AND t.ai_run_id = r.id
    WHERE r.run_type = 'AGENT' AND (
        (r.status = 'QUEUED' AND t.used_at IS NULL AND t.expires_at < now())
        OR (r.status = 'RUNNING' AND (r.started_at < now() - make_interval(secs => time_seconds)
            OR COALESCE(r.last_heartbeat_at, r.started_at) < now() - make_interval(secs => heartbeat_seconds))))
$$;
REVOKE ALL ON FUNCTION brain.stale_coding_runs(integer, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.stale_coding_runs(integer, integer) TO brain_app;


-- Output kinds: CODE_CHANGE is a pull request. An agent version may produce a set of kinds; output_kind stays as
-- its default and must be in the set.
ALTER TABLE brain.agent_definition_versions DROP CONSTRAINT agent_definition_versions_output_kind_check;
ALTER TABLE brain.agent_definition_versions ADD CONSTRAINT agent_definition_versions_output_kind_check
    CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES', 'RELEASE_STEPS', 'TASK_BREAKDOWN',
        'DOCUMENT', 'CODE_CHANGE'));
ALTER TABLE brain.task_contracts DROP CONSTRAINT task_contracts_output_kind_check;
ALTER TABLE brain.task_contracts ADD CONSTRAINT task_contracts_output_kind_check
    CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES', 'RELEASE_STEPS', 'TASK_BREAKDOWN',
        'DOCUMENT', 'CODE_CHANGE'));
ALTER TABLE brain.agent_submissions DROP CONSTRAINT agent_submissions_output_kind_check;
ALTER TABLE brain.agent_submissions ADD CONSTRAINT agent_submissions_output_kind_check
    CHECK (output_kind IN ('PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES', 'RELEASE_STEPS', 'TASK_BREAKDOWN',
        'DOCUMENT', 'CODE_CHANGE'));

ALTER TABLE brain.agent_definition_versions ADD COLUMN output_kinds text[];
-- FORCE RLS also applies to the table owner, so lift it for the backfills in this migration only.
ALTER TABLE brain.agent_definitions NO FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_definition_versions NO FORCE ROW LEVEL SECURITY;
UPDATE brain.agent_definition_versions SET output_kinds = ARRAY[output_kind];
ALTER TABLE brain.agent_definition_versions ALTER COLUMN output_kinds SET NOT NULL;
ALTER TABLE brain.agent_definition_versions ADD CONSTRAINT agent_definition_versions_output_kinds_check CHECK (
    cardinality(output_kinds) BETWEEN 1 AND 8
    AND output_kinds <@ ARRAY['PLAN', 'DRAFT_CODE', 'TEST_CASES', 'DESIGN_NOTES', 'RELEASE_STEPS', 'TASK_BREAKDOWN',
        'DOCUMENT', 'CODE_CHANGE']::text[]
    AND output_kind = ANY (output_kinds));

-- Writers that only know the default kind get a set of that one kind.
CREATE FUNCTION brain.default_output_kinds() RETURNS trigger
    LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF NEW.output_kinds IS NULL THEN
        NEW.output_kinds := ARRAY[NEW.output_kind];
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER agent_definition_versions_default_output_kinds
    BEFORE INSERT ON brain.agent_definition_versions
    FOR EACH ROW EXECUTE FUNCTION brain.default_output_kinds();

-- Coding steps carry a short summary written from facts and an optional link to GitHub.
ALTER TABLE brain.agent_run_steps DROP CONSTRAINT agent_run_steps_kind_check;
ALTER TABLE brain.agent_run_steps ADD CONSTRAINT agent_run_steps_kind_check
    CHECK (kind IN ('MODEL', 'TOOL', 'FILE_WRITE', 'FILE_DELETE', 'COMMAND', 'COMMIT', 'CHECK'));
ALTER TABLE brain.agent_run_steps ADD COLUMN summary text CHECK (char_length(summary) <= 300);
ALTER TABLE brain.agent_run_steps ADD COLUMN link text
    CHECK (link LIKE 'https://github.com/%' AND char_length(link) <= 500);

-- APPROVED: approved in Project Brain, waiting for the merge on GitHub.
ALTER TABLE brain.tasks DROP CONSTRAINT tasks_status_check;
ALTER TABLE brain.tasks ADD CONSTRAINT tasks_status_check
    CHECK (status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_REVIEW', 'APPROVED', 'DONE'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_previous_task_status_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_previous_task_status_check
    CHECK (previous_task_status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_REVIEW', 'APPROVED', 'DONE'));

ALTER TABLE brain.tasks ADD COLUMN jira_issue_key text CHECK (jira_issue_key ~ '^[A-Z][A-Z0-9_]{0,19}-[0-9]{1,10}$');
CREATE UNIQUE INDEX tasks_jira_issue_key_idx ON brain.tasks (organization_id, project_id, jira_issue_key)
    WHERE jira_issue_key IS NOT NULL;

-- STALE: an approval stopped counting because new commits arrived after it.
ALTER TABLE brain.task_reviews DROP CONSTRAINT task_reviews_action_check;
ALTER TABLE brain.task_reviews ADD CONSTRAINT task_reviews_action_check
    CHECK (action IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'REOPENED', 'STALE'));
ALTER TABLE brain.task_reviews ADD COLUMN approved_sha text CHECK (char_length(approved_sha) BETWEEN 1 AND 64);

-- Jira. The token is encrypted by the backend and is not readable through ordinary queries.
CREATE TABLE brain.jira_connections (
    organization_id  uuid PRIMARY KEY REFERENCES brain.organizations (id),
    site_url         text NOT NULL CHECK (site_url ~ '^https://[a-z0-9-]+\.atlassian\.net$'),
    account_email    text NOT NULL CHECK (char_length(account_email) BETWEEN 3 AND 320),
    token_ciphertext bytea NOT NULL,
    token_nonce      bytea NOT NULL,
    connected_by     uuid NOT NULL REFERENCES brain.profiles (id),
    connected_at     timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE brain.project_jira_links (
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    project_id       uuid NOT NULL,
    jira_project_key text NOT NULL CHECK (jira_project_key ~ '^[A-Z][A-Z0-9_]{0,19}$'),
    linked_by        uuid NOT NULL REFERENCES brain.profiles (id),
    linked_at        timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, project_id),
    CONSTRAINT project_jira_links_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);

CREATE TABLE brain.task_jira_sync (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    task_id         uuid NOT NULL,
    last_error      text CHECK (char_length(last_error) <= 500),
    last_attempt_at timestamptz,
    pr_linked_at    timestamptz,
    done_synced_at  timestamptz,
    PRIMARY KEY (organization_id, task_id)
);

CREATE POLICY jira_connections_token_select ON brain.jira_connections FOR SELECT TO brain_migrator
    USING (organization_id = brain.current_org_id());

CREATE FUNCTION brain.jira_token(org uuid)
    RETURNS TABLE (ciphertext bytea, nonce bytea)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT c.token_ciphertext, c.token_nonce FROM brain.jira_connections c
    WHERE c.organization_id = org AND org = brain.current_org_id()
$$;
REVOKE ALL ON FUNCTION brain.jira_token(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.jira_token(uuid) TO brain_app;

CREATE POLICY github_installations_claim_select ON brain.github_installations FOR SELECT TO brain_migrator
    USING (true);
CREATE POLICY github_installations_claim_insert ON brain.github_installations FOR INSERT TO brain_migrator
    WITH CHECK (organization_id = brain.current_org_id());

-- True when the installation is, or now becomes, the current organization's.
CREATE FUNCTION brain.claim_github_installation(installation bigint) RETURNS boolean
    LANGUAGE sql SECURITY DEFINER SET search_path = '' AS $$
    INSERT INTO brain.github_installations (installation_id, organization_id)
    VALUES (installation, brain.current_org_id())
    ON CONFLICT (installation_id) DO NOTHING;
    SELECT EXISTS (SELECT 1 FROM brain.github_installations
                   WHERE installation_id = installation AND organization_id = brain.current_org_id());
$$;
REVOKE ALL ON FUNCTION brain.claim_github_installation(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.claim_github_installation(bigint) TO brain_app;

-- Abandoned agent runs also return their worker, so the backend can stop it.
DROP FUNCTION brain.fail_abandoned_agent_runs();
CREATE FUNCTION brain.fail_abandoned_agent_runs()
    RETURNS TABLE (run_id uuid, org_id uuid, task_id uuid, requested_by uuid, previous_task_status text,
        worker_handle text)
    LANGUAGE sql SECURITY DEFINER SET search_path = '' AS $$
    UPDATE brain.ai_runs r
    SET status = 'FAILED', error_code = 'ABANDONED', finished_at = now()
    WHERE r.run_type = 'AGENT' AND r.status IN ('QUEUED', 'RUNNING')
    RETURNING r.id, r.organization_id, r.task_id, r.requested_by, r.previous_task_status, r.worker_handle
$$;
REVOKE ALL ON FUNCTION brain.fail_abandoned_agent_runs() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.fail_abandoned_agent_runs() TO brain_app;

-- The merge watcher crosses organizations, so it reads only open pull requests and where their repositories are.
CREATE POLICY task_pull_requests_watch_select ON brain.task_pull_requests FOR SELECT TO brain_migrator
    USING (state = 'OPEN');
CREATE POLICY project_repositories_watch_select ON brain.project_repositories FOR SELECT TO brain_migrator
    USING (true);

CREATE FUNCTION brain.open_pull_requests()
    RETURNS TABLE (org_id uuid, task_id uuid, pull_request_id uuid, number integer, head_sha text, approved_sha text,
        github_owner text, github_repo text, github_repo_id bigint, installation_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT p.organization_id, p.task_id, p.id, p.number, p.head_sha, p.approved_sha, r.github_owner, r.github_repo,
        r.github_repo_id, r.installation_id
    FROM brain.task_pull_requests p
    JOIN brain.project_repositories r ON r.organization_id = p.organization_id AND r.id = p.repository_id
    WHERE p.state = 'OPEN'
    ORDER BY p.organization_id, p.created_at
$$;
REVOKE ALL ON FUNCTION brain.open_pull_requests() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.open_pull_requests() TO brain_app;

-- Standard coding agents already on a repository prompt get a new version that can also open pull requests.
-- Agents still on the V8 placeholder are left alone: the backend replaces them at startup with a version that
-- already includes CODE_CHANGE.

CREATE TEMPORARY TABLE coding_agent_upgrades ON COMMIT DROP AS
SELECT d.organization_id, d.id AS agent_id, v.id AS old_version_id, gen_random_uuid() AS new_version_id,
    (SELECT max(x.version) + 1 FROM brain.agent_definition_versions x
     WHERE x.organization_id = d.organization_id AND x.agent_id = d.id) AS new_version
FROM brain.agent_definitions d
JOIN brain.agent_definition_versions v ON v.organization_id = d.organization_id AND v.id = d.current_version_id
WHERE d.is_standard AND d.key IN ('BACKEND', 'FRONTEND', 'QA', 'DEVOPS')
  AND NOT (v.version = 1 AND v.role_prompt LIKE 'Standard % agent. Prompt version std-1.')
  AND NOT ('CODE_CHANGE' = ANY (v.output_kinds));

INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, playbook,
    allowed_tools, provider, model, max_tokens_per_run, max_cost_usd_per_run, max_steps, output_kind, output_kinds,
    created_by)
SELECT u.new_version_id, v.organization_id, v.agent_id, u.new_version, v.role_prompt, v.playbook, v.allowed_tools,
    v.provider, v.model, v.max_tokens_per_run, v.max_cost_usd_per_run, v.max_steps, v.output_kind,
    v.output_kinds || 'CODE_CHANGE'::text, v.created_by
FROM coding_agent_upgrades u
JOIN brain.agent_definition_versions v ON v.organization_id = u.organization_id AND v.id = u.old_version_id;

UPDATE brain.agent_definitions d SET current_version_id = u.new_version_id
FROM coding_agent_upgrades u
WHERE d.organization_id = u.organization_id AND d.id = u.agent_id;

ALTER TABLE brain.agent_definitions FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.agent_definition_versions FORCE ROW LEVEL SECURITY;

ALTER TABLE brain.github_installations ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.github_installations FORCE ROW LEVEL SECURITY;
CREATE POLICY github_installations_tenant ON brain.github_installations FOR SELECT TO brain_app
    USING (organization_id = brain.current_org_id());
GRANT SELECT ON brain.github_installations TO brain_app;
ALTER TABLE brain.project_repositories ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.project_repositories FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.task_pull_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.task_pull_requests FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.worker_tickets ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.worker_tickets FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.jira_connections ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.jira_connections FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.project_jira_links ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.project_jira_links FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.task_jira_sync ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.task_jira_sync FORCE ROW LEVEL SECURITY;

CREATE POLICY project_repositories_tenant ON brain.project_repositories FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY task_pull_requests_tenant ON brain.task_pull_requests FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY worker_tickets_tenant ON brain.worker_tickets FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY jira_connections_tenant ON brain.jira_connections FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY project_jira_links_tenant ON brain.project_jira_links FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY task_jira_sync_tenant ON brain.task_jira_sync FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON brain.project_repositories, brain.project_jira_links TO brain_app;
GRANT SELECT, INSERT, UPDATE ON brain.task_pull_requests, brain.worker_tickets, brain.task_jira_sync TO brain_app;
-- The token columns can be written but not read back; reading goes through brain.jira_token().
GRANT SELECT (organization_id, site_url, account_email, connected_by, connected_at) ON brain.jira_connections TO brain_app;
GRANT INSERT, UPDATE, DELETE ON brain.jira_connections TO brain_app;
