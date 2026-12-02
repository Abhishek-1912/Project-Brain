-- Phase 9 part C: project profitability and reporting.
-- Cost entries, per-project estimates and the exchange rate are for Owner and Admin only. There is no portal policy
-- and no brain_migrator policy, so a portal transaction (which never sets the organization) reads nothing from them.

CREATE TABLE brain.cost_entries (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    incurred_on     date NOT NULL,
    kind            text NOT NULL CHECK (kind IN ('DEVELOPER', 'INFRASTRUCTURE', 'OTHER')),
    note            text NOT NULL CHECK (char_length(btrim(note)) BETWEEN 1 AND 200),
    hours           numeric(8, 2) CHECK (hours > 0),
    hourly_rate     numeric(12, 2) CHECK (hourly_rate >= 0),
    amount          numeric(14, 2) NOT NULL CHECK (amount > 0),
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT cost_entries_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT cost_entries_hours_with_rate CHECK ((hours IS NULL) = (hourly_rate IS NULL)),
    CONSTRAINT cost_entries_hours_only_developer CHECK (hours IS NULL OR kind = 'DEVELOPER'),
    CONSTRAINT cost_entries_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE INDEX cost_entries_project_idx ON brain.cost_entries (organization_id, project_id, incurred_on DESC);

CREATE TABLE brain.project_estimates (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    developer       numeric(14, 2) CHECK (developer >= 0),
    infrastructure  numeric(14, 2) CHECK (infrastructure >= 0),
    ai              numeric(14, 2) CHECK (ai >= 0),
    updated_by      uuid REFERENCES brain.profiles (id),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (organization_id, project_id),
    CONSTRAINT project_estimates_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);

CREATE TABLE brain.profitability_settings (
    organization_id uuid PRIMARY KEY REFERENCES brain.organizations (id),
    usd_to_inr_rate numeric(10, 4) NOT NULL CHECK (usd_to_inr_rate > 0 AND usd_to_inr_rate <= 10000),
    updated_by      uuid REFERENCES brain.profiles (id),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0
);

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['cost_entries', 'project_estimates', 'profitability_settings'] LOOP
        EXECUTE format('ALTER TABLE brain.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE brain.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %I ON brain.%I FOR ALL TO brain_app '
            || 'USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id())',
            t || '_tenant', t);
    END LOOP;
END
$$;

GRANT SELECT, INSERT, UPDATE, DELETE ON brain.cost_entries TO brain_app;
GRANT SELECT, INSERT, UPDATE ON brain.project_estimates, brain.profitability_settings TO brain_app;
