-- Requirement inventory: every requirement found in a document, traced to its numbered lines.
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_run_type_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_run_type_check
    CHECK (run_type IN ('ANALYSIS', 'STORIES', 'ARCHITECTURE', 'AGENT', 'CONTRACT_DRAFT', 'RELEASE_NOTES',
        'REQUIREMENTS'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_document_matches_type;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_document_matches_type
    CHECK ((run_type IN ('ANALYSIS', 'STORIES', 'REQUIREMENTS')) = (document_id IS NOT NULL));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_current_step_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_current_step_check
    CHECK (current_step ~ '^(OVERVIEW|DATA_MODEL|API_DESIGN|PART_[0-9]{1,4}_OF_[0-9]{1,4})$');

CREATE TABLE brain.requirement_items (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    document_id     uuid NOT NULL,
    code_number     integer NOT NULL CHECK (code_number > 0),
    title           text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    description     text NOT NULL CHECK (char_length(btrim(description)) BETWEEN 1 AND 2000),
    category        text NOT NULL CHECK (category IN ('FUNCTIONAL', 'NON_FUNCTIONAL', 'FRONTEND', 'BACKEND',
        'DATABASE', 'AUTH', 'API', 'INTEGRATION', 'MEDIA', 'DEPLOYMENT', 'TESTING', 'CONSTRAINT')),
    module          text NOT NULL CHECK (char_length(btrim(module)) BETWEEN 1 AND 80),
    priority        text NOT NULL CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    section         text NOT NULL DEFAULT '' CHECK (char_length(section) <= 300),
    source_text     text NOT NULL DEFAULT '' CHECK (char_length(source_text) <= 2000),
    line_refs       jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(line_refs) = 'array'),
    status          text NOT NULL CHECK (status IN ('EXTRACTED', 'NEEDS_CLARIFICATION', 'DISMISSED')),
    question        text CHECK (question IS NULL OR char_length(question) <= 1000),
    edited          boolean NOT NULL DEFAULT false,
    ai_run_id       uuid NOT NULL,
    updated_by      uuid REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT requirement_items_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT requirement_items_code_key UNIQUE (organization_id, document_id, code_number),
    CONSTRAINT requirement_items_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT requirement_items_document_fkey FOREIGN KEY (organization_id, document_id)
        REFERENCES brain.requirement_documents (organization_id, id),
    CONSTRAINT requirement_items_run_fkey FOREIGN KEY (organization_id, ai_run_id)
        REFERENCES brain.ai_runs (organization_id, id)
);

-- The document lines that must each be claimed by a requirement, from the latest successful extraction.
CREATE TABLE brain.requirement_checklists (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    document_id     uuid NOT NULL,
    ai_run_id       uuid NOT NULL,
    lines           jsonb NOT NULL CHECK (jsonb_typeof(lines) = 'array'),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT requirement_checklists_pkey PRIMARY KEY (organization_id, document_id),
    CONSTRAINT requirement_checklists_document_fkey FOREIGN KEY (organization_id, document_id)
        REFERENCES brain.requirement_documents (organization_id, id),
    CONSTRAINT requirement_checklists_run_fkey FOREIGN KEY (organization_id, ai_run_id)
        REFERENCES brain.ai_runs (organization_id, id)
);

-- Finished parts of an extraction that has not finished, so a retry does not pay for them again.
CREATE TABLE brain.requirement_part_results (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    document_id     uuid NOT NULL,
    fingerprint     text NOT NULL CHECK (char_length(fingerprint) = 64),
    part            integer NOT NULL CHECK (part >= 0),
    output          jsonb NOT NULL CHECK (jsonb_typeof(output) = 'object'),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT requirement_part_results_pkey PRIMARY KEY (organization_id, document_id, fingerprint, part),
    CONSTRAINT requirement_part_results_document_fkey FOREIGN KEY (organization_id, document_id)
        REFERENCES brain.requirement_documents (organization_id, id)
);

ALTER TABLE brain.requirement_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_items FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_checklists ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_checklists FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_part_results ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_part_results FORCE ROW LEVEL SECURITY;

CREATE POLICY requirement_items_tenant ON brain.requirement_items FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY requirement_checklists_tenant ON brain.requirement_checklists FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY requirement_part_results_tenant ON brain.requirement_part_results FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON brain.requirement_items, brain.requirement_checklists TO brain_app;
GRANT SELECT, INSERT, DELETE ON brain.requirement_part_results TO brain_app;
