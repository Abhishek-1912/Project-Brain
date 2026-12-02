-- Phase 10: plans, subscriptions and the platform console.
-- Plans are data. Every organization has a subscription (plan and status). An organization with NO subscription row is
-- treated as unlimited and writable, so organizations seeded by plain SQL keep working. The platform tables (operators,
-- settings, audit) have no grant to brain_app: only the SECURITY DEFINER functions below and in later sections read them.

CREATE TABLE brain.plans (
    key                   text PRIMARY KEY CHECK (key ~ '^[A-Z_]{2,30}$'),
    name                  text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 60),
    active                boolean NOT NULL DEFAULT true,
    price_monthly         numeric(14, 2) CHECK (price_monthly >= 0),
    price_yearly          numeric(14, 2) CHECK (price_yearly >= 0),
    members               integer CHECK (members >= 0),
    projects              integer CHECK (projects >= 0),
    ai_monthly_usd        numeric(10, 2) CHECK (ai_monthly_usd >= 0),
    ai_monthly_tokens     bigint CHECK (ai_monthly_tokens >= 0),
    agent_runs_per_month  integer CHECK (agent_runs_per_month >= 0),
    storage_mb            integer CHECK (storage_mb >= 0),
    integrations          integer CHECK (integrations >= 0),
    concurrent_coding_runs integer CHECK (concurrent_coding_runs >= 0),
    updated_at            timestamptz NOT NULL DEFAULT now(),
    version               bigint NOT NULL DEFAULT 0
);

INSERT INTO brain.plans (key, name, price_monthly, members, projects, ai_monthly_usd, ai_monthly_tokens,
    agent_runs_per_month, storage_mb, integrations, concurrent_coding_runs) VALUES
    ('INTERNAL', 'Internal', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
    ('STARTER', 'Starter', 999, 3, 3, 5.00, 2000000, 50, 500, 1, 1),
    ('TEAM', 'Team', 4999, 10, 15, 25.00, 10000000, 500, 5000, 3, 2),
    ('BUSINESS', 'Business', 19999, 50, NULL, 100.00, 50000000, 5000, 50000, 10, 5),
    ('ENTERPRISE', 'Enterprise', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL);

GRANT SELECT ON brain.plans TO brain_app;

CREATE TABLE brain.organization_subscriptions (
    organization_id        uuid PRIMARY KEY REFERENCES brain.organizations (id),
    plan_key               text NOT NULL REFERENCES brain.plans (key),
    status                 text NOT NULL CHECK (status IN ('TRIAL', 'ACTIVE', 'SUSPENDED', 'CANCELLED')),
    trial_ends_at          timestamptz,
    current_period_ends_at timestamptz,
    limit_overrides        jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(limit_overrides) = 'object'),
    note                   text CHECK (char_length(note) <= 500),
    updated_by             uuid REFERENCES brain.profiles (id),
    updated_at             timestamptz NOT NULL DEFAULT now(),
    version                bigint NOT NULL DEFAULT 0
);

-- Every existing organization becomes INTERNAL and ACTIVE. The owner role reads organizations here, so forced row-level
-- security is switched off for the statement and back on, as V3 and V8 did.
ALTER TABLE brain.organizations NO FORCE ROW LEVEL SECURITY;
INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status)
SELECT id, 'INTERNAL', 'ACTIVE' FROM brain.organizations;
ALTER TABLE brain.organizations FORCE ROW LEVEL SECURITY;

ALTER TABLE brain.organization_subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.organization_subscriptions FORCE ROW LEVEL SECURITY;
CREATE POLICY organization_subscriptions_tenant ON brain.organization_subscriptions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
GRANT SELECT, INSERT, UPDATE ON brain.organization_subscriptions TO brain_app;

-- Platform tables: no grant to brain_app.
CREATE TABLE brain.platform_operators (
    user_id  uuid PRIMARY KEY REFERENCES brain.profiles (id),
    added_at timestamptz NOT NULL DEFAULT now(),
    note     text CHECK (char_length(note) <= 200)
);

CREATE TABLE brain.platform_settings (
    singleton               boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    organizations_open      boolean NOT NULL DEFAULT true,
    trial_days              integer NOT NULL DEFAULT 14 CHECK (trial_days BETWEEN 1 AND 365),
    max_trial_orgs_per_user integer NOT NULL DEFAULT 1 CHECK (max_trial_orgs_per_user >= 1),
    updated_by              uuid REFERENCES brain.profiles (id),
    updated_at              timestamptz NOT NULL DEFAULT now(),
    version                 bigint NOT NULL DEFAULT 0
);
INSERT INTO brain.platform_settings (singleton) VALUES (true);

CREATE TABLE brain.platform_audit_events (
    id                     uuid PRIMARY KEY,
    actor_id               uuid NOT NULL REFERENCES brain.profiles (id),
    action                 text NOT NULL CHECK (char_length(action) BETWEEN 1 AND 60),
    target_organization_id uuid REFERENCES brain.organizations (id),
    metadata               jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at             timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX platform_audit_events_created_idx ON brain.platform_audit_events (created_at DESC);

-- The functions below run as brain_migrator, which has no BYPASSRLS, so it needs a policy to read subscriptions.
CREATE POLICY organization_subscriptions_migrator_select ON brain.organization_subscriptions FOR SELECT
    TO brain_migrator USING (true);

-- True when the organization may be changed: no subscription row, ACTIVE, or a TRIAL that has not ended.
CREATE FUNCTION brain.organization_writable(p_org uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT COALESCE((
        SELECT s.status = 'ACTIVE' OR (s.status = 'TRIAL' AND (s.trial_ends_at IS NULL OR s.trial_ends_at > now()))
        FROM brain.organization_subscriptions s WHERE s.organization_id = p_org
    ), true)
$$;

CREATE FUNCTION brain.platform_is_operator() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT EXISTS (SELECT 1 FROM brain.platform_operators o WHERE o.user_id = brain.current_user_id())
$$;

-- The three settings are not sensitive, so any signed-in user may read them.
CREATE FUNCTION brain.platform_public_settings()
    RETURNS TABLE (organizations_open boolean, trial_days integer, max_trial_orgs_per_user integer)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT s.organizations_open, s.trial_days, s.max_trial_orgs_per_user FROM brain.platform_settings s
$$;

-- The onboarding count reads only the signed-in person's own organizations.
CREATE POLICY organizations_creator_select ON brain.organizations FOR SELECT TO brain_migrator
    USING (created_by = brain.current_user_id());

-- How many trial organizations a person created (ended trials still count). Used by onboarding.
CREATE FUNCTION brain.trial_organizations_created_by(p_user uuid) RETURNS integer
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT count(*)::integer
    FROM brain.organization_subscriptions s
    JOIN brain.organizations o ON o.id = s.organization_id
    WHERE o.created_by = p_user AND s.status IN ('TRIAL', 'SUSPENDED', 'CANCELLED')
$$;

REVOKE ALL ON FUNCTION brain.organization_writable(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_is_operator() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_public_settings() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.organization_writable(uuid) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_is_operator() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_public_settings() TO brain_app;
REVOKE ALL ON FUNCTION brain.trial_organizations_created_by(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.trial_organizations_created_by(uuid) TO brain_app;

-- For portal writes: the name of the signed-in portal client's organization when it is read-only, else null.
CREATE FUNCTION brain.portal_read_only_org() RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT o.name FROM brain.clients c JOIN brain.organizations o ON o.id = c.organization_id
    WHERE c.id = brain.current_client_id() AND NOT brain.organization_writable(o.id)
$$;
REVOKE ALL ON FUNCTION brain.portal_read_only_org() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.portal_read_only_org() TO brain_app;

-- ===== Platform console =====
-- The console functions run as brain_migrator, so each table they count needs a read policy, limited to operators.
CREATE POLICY organization_members_operator_select ON brain.organization_members FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY organization_invites_operator_select ON brain.organization_invites FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY projects_operator_select ON brain.projects FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY ai_runs_operator_select ON brain.ai_runs FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY requirement_documents_operator_select ON brain.requirement_documents FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY jira_connections_operator_select ON brain.jira_connections FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY project_repositories_operator_select ON brain.project_repositories FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY organizations_operator_select ON brain.organizations FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
CREATE POLICY profiles_operator_select ON brain.profiles FOR SELECT TO brain_migrator
    USING (brain.platform_is_operator());
-- An operator changes a subscription, and the change is written into the customer's own audit log.
CREATE POLICY organization_subscriptions_operator_write ON brain.organization_subscriptions FOR UPDATE TO brain_migrator
    USING (brain.platform_is_operator()) WITH CHECK (brain.platform_is_operator());
CREATE POLICY organization_subscriptions_operator_insert ON brain.organization_subscriptions FOR INSERT TO brain_migrator
    WITH CHECK (brain.platform_is_operator());
CREATE POLICY audit_events_operator_insert ON brain.audit_events FOR INSERT TO brain_migrator
    WITH CHECK (actor_id = brain.current_user_id() AND metadata ->> 'source' = 'PLATFORM' AND brain.platform_is_operator());

-- Refuses anyone who is not a platform operator.
CREATE FUNCTION brain.platform_require_operator() RETURNS void
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    IF NOT brain.platform_is_operator() THEN
        RAISE EXCEPTION 'not a platform operator' USING ERRCODE = '42501';
    END IF;
END
$$;

CREATE FUNCTION brain.platform_write_audit(p_action text, p_org uuid, p_metadata jsonb) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path = '' AS $$
    INSERT INTO brain.platform_audit_events (id, actor_id, action, target_organization_id, metadata)
    VALUES (gen_random_uuid(), brain.current_user_id(), p_action, p_org, COALESCE(p_metadata, '{}'::jsonb))
$$;

-- One row per organization with its plan and usage. Opening it is audited.
CREATE FUNCTION brain.platform_organizations(p_status text DEFAULT NULL, p_plan text DEFAULT NULL)
    RETURNS TABLE (organization_id uuid, name text, slug text, created_at timestamptz, owners jsonb, plan_key text,
        status text, trial_ends_at timestamptz, limit_overrides jsonb, version bigint, members integer,
        pending_invites integer, projects integer, agent_runs_this_month integer, storage_mb numeric,
        integrations integer, ai_cost_usd_this_month numeric)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    month_start timestamptz := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata') AT TIME ZONE 'Asia/Kolkata';
BEGIN
    PERFORM brain.platform_require_operator();
    PERFORM brain.platform_write_audit('PLATFORM_ORGANIZATIONS_VIEWED', NULL,
        jsonb_build_object('status', p_status, 'plan', p_plan));
    RETURN QUERY
    SELECT o.id, o.name, o.slug, o.created_at,
        COALESCE((SELECT jsonb_agg(jsonb_build_object('name', p.display_name, 'email', p.email) ORDER BY p.email)
                  FROM brain.organization_members m JOIN brain.profiles p ON p.id = m.user_id
                  WHERE m.organization_id = o.id AND m.role = 'OWNER'), '[]'::jsonb),
        COALESCE(s.plan_key, 'INTERNAL'), COALESCE(s.status, 'ACTIVE'), s.trial_ends_at,
        COALESCE(s.limit_overrides, '{}'::jsonb), COALESCE(s.version, 0),
        (SELECT count(*)::integer FROM brain.organization_members m WHERE m.organization_id = o.id),
        (SELECT count(*)::integer FROM brain.organization_invites i WHERE i.organization_id = o.id
            AND i.accepted_at IS NULL AND i.cancelled_at IS NULL AND i.expires_at > now()),
        (SELECT count(*)::integer FROM brain.projects pr WHERE pr.organization_id = o.id AND pr.status = 'ACTIVE'),
        (SELECT count(*)::integer FROM brain.ai_runs r WHERE r.organization_id = o.id AND r.run_type = 'AGENT'
            AND r.created_at >= month_start),
        COALESCE((SELECT sum(d.size_bytes) FROM brain.requirement_documents d WHERE d.organization_id = o.id), 0)
            / 1048576.0,
        (SELECT count(*)::integer FROM brain.jira_connections j WHERE j.organization_id = o.id)
            + (SELECT count(*)::integer FROM brain.project_repositories pr2 WHERE pr2.organization_id = o.id),
        COALESCE((SELECT sum(r2.cost_usd) FROM brain.ai_runs r2 WHERE r2.organization_id = o.id
            AND r2.created_at >= month_start), 0)
    FROM brain.organizations o
    LEFT JOIN brain.organization_subscriptions s ON s.organization_id = o.id
    WHERE (p_status IS NULL OR COALESCE(s.status, 'ACTIVE') = p_status)
      AND (p_plan IS NULL OR COALESCE(s.plan_key, 'INTERNAL') = p_plan)
    ORDER BY o.created_at DESC;
END
$$;

-- Changes an organization's plan, status, trial end, limit overrides and note. Returns OK, NOT_FOUND, STALE,
-- INVALID_PLAN, INVALID_STATUS or INVALID_OVERRIDES.
CREATE FUNCTION brain.platform_update_subscription(p_org uuid, p_plan_key text, p_status text,
        p_trial_ends_at timestamptz, p_overrides jsonb, p_note text, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    old record;
    rows integer;
    allowed text[] := ARRAY['members', 'projects', 'aiMonthlyUsd', 'aiMonthlyTokens', 'agentRunsPerMonth', 'storageMb',
        'integrations', 'concurrentCodingRuns'];
    k text;
    top numeric;
BEGIN
    PERFORM brain.platform_require_operator();
    IF NOT EXISTS (SELECT 1 FROM brain.organizations o WHERE o.id = p_org) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM brain.plans p WHERE p.key = p_plan_key AND p.active) THEN
        RETURN 'INVALID_PLAN';
    END IF;
    IF p_status IS NULL OR p_status NOT IN ('TRIAL', 'ACTIVE', 'SUSPENDED', 'CANCELLED')
            OR (p_status = 'TRIAL' AND p_trial_ends_at IS NULL) THEN
        RETURN 'INVALID_STATUS';
    END IF;
    IF p_overrides IS NULL OR jsonb_typeof(p_overrides) <> 'object' THEN
        RETURN 'INVALID_OVERRIDES';
    END IF;
    FOR k IN SELECT jsonb_object_keys(p_overrides) LOOP
        IF NOT k = ANY (allowed) THEN
            RETURN 'INVALID_OVERRIDES';
        END IF;
        IF jsonb_typeof(p_overrides -> k) = 'number' THEN
            IF (p_overrides ->> k)::numeric < 0 THEN
                RETURN 'INVALID_OVERRIDES';
            END IF;
            IF k = 'aiMonthlyUsd' THEN
                IF (p_overrides ->> k)::numeric > 99999999.99 THEN
                    RETURN 'INVALID_OVERRIDES';
                END IF;
            ELSE
                top := CASE WHEN k = 'aiMonthlyTokens' THEN 9000000000000000000::numeric ELSE 2000000000::numeric END;
                IF (p_overrides ->> k)::numeric <> trunc((p_overrides ->> k)::numeric)
                        OR (p_overrides ->> k)::numeric > top THEN
                    RETURN 'INVALID_OVERRIDES';
                END IF;
            END IF;
        ELSIF jsonb_typeof(p_overrides -> k) <> 'null' THEN
            RETURN 'INVALID_OVERRIDES';
        END IF;
    END LOOP;
    SELECT s.* INTO old FROM brain.organization_subscriptions s WHERE s.organization_id = p_org FOR UPDATE;
    IF old.organization_id IS NULL THEN
        INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status, trial_ends_at, limit_overrides,
            note, updated_by, version)
        VALUES (p_org, p_plan_key, p_status, p_trial_ends_at, p_overrides, NULLIF(btrim(p_note), ''),
            brain.current_user_id(), 1)
        ON CONFLICT (organization_id) DO NOTHING;
        GET DIAGNOSTICS rows = ROW_COUNT;
        IF rows = 0 THEN
            RETURN 'STALE';
        END IF;
    ELSE
        UPDATE brain.organization_subscriptions s
        SET plan_key = p_plan_key, status = p_status, trial_ends_at = p_trial_ends_at, limit_overrides = p_overrides,
            note = NULLIF(btrim(p_note), ''), updated_by = brain.current_user_id(), updated_at = now(),
            version = s.version + 1
        WHERE s.organization_id = p_org AND s.version = p_version;
        GET DIAGNOSTICS rows = ROW_COUNT;
        IF rows = 0 THEN
            RETURN 'STALE';
        END IF;
    END IF;
    PERFORM brain.platform_write_audit('PLATFORM_SUBSCRIPTION_CHANGED', p_org, jsonb_build_object(
        'oldPlan', old.plan_key, 'newPlan', p_plan_key, 'oldStatus', old.status, 'newStatus', p_status,
        'overrides', p_overrides));
    -- The customer sees the change in their own audit log, never the note.
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), p_org, brain.current_user_id(), 'PLAN_CHANGED', 'ORGANIZATION', p_org,
        jsonb_build_object('source', 'PLATFORM', 'oldPlan', old.plan_key, 'newPlan', p_plan_key,
            'oldStatus', old.status, 'newStatus', p_status));
    RETURN 'OK';
END
$$;

CREATE FUNCTION brain.platform_plans()
    RETURNS TABLE (key text, name text, active boolean, price_monthly numeric, price_yearly numeric, members integer,
        projects integer, ai_monthly_usd numeric, ai_monthly_tokens bigint, agent_runs_per_month integer,
        storage_mb integer, integrations integer, concurrent_coding_runs integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    PERFORM brain.platform_require_operator();
    RETURN QUERY
    SELECT p.key, p.name, p.active, p.price_monthly, p.price_yearly, p.members, p.projects, p.ai_monthly_usd,
        p.ai_monthly_tokens, p.agent_runs_per_month, p.storage_mb, p.integrations, p.concurrent_coding_runs, p.version
    FROM brain.plans p ORDER BY p.price_monthly NULLS FIRST, p.key;
END
$$;

-- Returns OK, NOT_FOUND, STALE or INVALID (a negative number or an empty name).
CREATE FUNCTION brain.platform_update_plan(p_key text, p_name text, p_active boolean, p_price_monthly numeric,
        p_price_yearly numeric, p_members integer, p_projects integer, p_ai_monthly_usd numeric,
        p_ai_monthly_tokens bigint, p_agent_runs integer, p_storage_mb integer, p_integrations integer,
        p_coding_runs integer, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    rows integer;
BEGIN
    PERFORM brain.platform_require_operator();
    IF NOT EXISTS (SELECT 1 FROM brain.plans p WHERE p.key = p_key) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_name IS NULL OR char_length(btrim(p_name)) NOT BETWEEN 1 AND 60 OR p_active IS NULL
            OR LEAST(p_price_monthly, p_price_yearly, p_members, p_projects, p_ai_monthly_usd, p_ai_monthly_tokens,
                p_agent_runs, p_storage_mb, p_integrations, p_coding_runs) < 0 THEN
        RETURN 'INVALID';
    END IF;
    UPDATE brain.plans p
    SET name = btrim(p_name), active = p_active, price_monthly = p_price_monthly, price_yearly = p_price_yearly,
        members = p_members, projects = p_projects, ai_monthly_usd = p_ai_monthly_usd,
        ai_monthly_tokens = p_ai_monthly_tokens, agent_runs_per_month = p_agent_runs, storage_mb = p_storage_mb,
        integrations = p_integrations, concurrent_coding_runs = p_coding_runs, updated_at = now(),
        version = p.version + 1
    WHERE p.key = p_key AND p.version = p_version;
    GET DIAGNOSTICS rows = ROW_COUNT;
    IF rows = 0 THEN
        RETURN 'STALE';
    END IF;
    PERFORM brain.platform_write_audit('PLATFORM_PLAN_CHANGED', NULL, jsonb_build_object('plan', p_key));
    RETURN 'OK';
END
$$;

CREATE FUNCTION brain.platform_settings_get()
    RETURNS TABLE (organizations_open boolean, trial_days integer, max_trial_orgs_per_user integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    PERFORM brain.platform_require_operator();
    RETURN QUERY SELECT s.organizations_open, s.trial_days, s.max_trial_orgs_per_user, s.version
        FROM brain.platform_settings s;
END
$$;

-- Returns OK, STALE or INVALID (trial days 1 to 365, at least 1 trial per person).
CREATE FUNCTION brain.platform_settings_update(p_open boolean, p_trial_days integer, p_max_trials integer,
        p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    rows integer;
BEGIN
    PERFORM brain.platform_require_operator();
    IF p_open IS NULL OR p_trial_days IS NULL OR p_trial_days NOT BETWEEN 1 AND 365 OR p_max_trials IS NULL
            OR p_max_trials < 1 THEN
        RETURN 'INVALID';
    END IF;
    UPDATE brain.platform_settings s
    SET organizations_open = p_open, trial_days = p_trial_days, max_trial_orgs_per_user = p_max_trials,
        updated_by = brain.current_user_id(), updated_at = now(), version = s.version + 1
    WHERE s.version = p_version;
    GET DIAGNOSTICS rows = ROW_COUNT;
    IF rows = 0 THEN
        RETURN 'STALE';
    END IF;
    PERFORM brain.platform_write_audit('PLATFORM_SETTINGS_CHANGED', NULL, jsonb_build_object('organizationsOpen',
        p_open, 'trialDays', p_trial_days, 'maxTrialOrgsPerUser', p_max_trials));
    RETURN 'OK';
END
$$;

CREATE FUNCTION brain.platform_audit(p_limit integer DEFAULT 100)
    RETURNS TABLE (id uuid, actor_id uuid, actor_email text, action text, target_organization_id uuid,
        metadata jsonb, created_at timestamptz)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    PERFORM brain.platform_require_operator();
    RETURN QUERY
    SELECT e.id, e.actor_id, p.email, e.action, e.target_organization_id, e.metadata, e.created_at
    FROM brain.platform_audit_events e JOIN brain.profiles p ON p.id = e.actor_id
    ORDER BY e.created_at DESC, e.id LIMIT LEAST(GREATEST(COALESCE(p_limit, 100), 1), 200);
END
$$;

REVOKE ALL ON FUNCTION brain.platform_require_operator() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_write_audit(text, uuid, jsonb) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_organizations(text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_update_subscription(uuid, text, text, timestamptz, jsonb, text, bigint) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_plans() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_update_plan(text, text, boolean, numeric, numeric, integer, integer, numeric, bigint, integer, integer, integer, integer, bigint) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_settings_get() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_settings_update(boolean, integer, integer, bigint) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.platform_audit(integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.platform_require_operator() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_organizations(text, text) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_update_subscription(uuid, text, text, timestamptz, jsonb, text, bigint) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_plans() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_update_plan(text, text, boolean, numeric, numeric, integer, integer, numeric, bigint, integer, integer, integer, integer, bigint) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_settings_get() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_settings_update(boolean, integer, integer, bigint) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.platform_audit(integer) TO brain_app;
