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
    WHERE o.created_by = p_user AND s.status = 'TRIAL'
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
