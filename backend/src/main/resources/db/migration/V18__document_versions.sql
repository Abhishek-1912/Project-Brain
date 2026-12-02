-- A document can be replaced by a newer file. The earlier file and text are kept.
ALTER TABLE brain.requirement_documents ADD COLUMN version_number integer NOT NULL DEFAULT 1
    CHECK (version_number > 0);
ALTER TABLE brain.requirement_analyses ADD COLUMN document_version integer NOT NULL DEFAULT 1;
ALTER TABLE brain.requirement_checklists ADD COLUMN document_version integer NOT NULL DEFAULT 1;
ALTER TABLE brain.requirement_items ADD COLUMN source_changed boolean NOT NULL DEFAULT false;
ALTER TABLE brain.clarification_questions ADD COLUMN needs_confirmation boolean NOT NULL DEFAULT false;

-- One row per replaced version, with what changed in the version that replaced it.
CREATE TABLE brain.requirement_document_versions (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    document_id     uuid NOT NULL,
    version_number  integer NOT NULL CHECK (version_number > 0),
    name            text NOT NULL,
    media_type      text NOT NULL,
    size_bytes      integer NOT NULL CHECK (size_bytes >= 0),
    sha256          text NOT NULL,
    extracted_text  text NOT NULL,
    content         bytea NOT NULL,
    changes         jsonb NOT NULL CHECK (jsonb_typeof(changes) = 'object'),
    replaced_by     uuid NOT NULL REFERENCES brain.profiles (id),
    replaced_at     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT requirement_document_versions_pkey PRIMARY KEY (organization_id, document_id, version_number),
    CONSTRAINT requirement_document_versions_document_fkey FOREIGN KEY (organization_id, document_id)
        REFERENCES brain.requirement_documents (organization_id, id)
);
ALTER TABLE brain.requirement_document_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.requirement_document_versions FORCE ROW LEVEL SECURITY;
CREATE POLICY requirement_document_versions_tenant ON brain.requirement_document_versions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
GRANT SELECT, INSERT ON brain.requirement_document_versions TO brain_app;
GRANT UPDATE ON brain.requirement_document_files TO brain_app;
