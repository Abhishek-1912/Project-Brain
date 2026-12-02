-- Whether a requirement's source can be trusted, and which requirements replaced a repeated one.
ALTER TABLE brain.requirement_items ADD COLUMN quote_unverified boolean NOT NULL DEFAULT false;
ALTER TABLE brain.requirement_items ADD COLUMN source_confirmed boolean NOT NULL DEFAULT false;
ALTER TABLE brain.requirement_items ADD COLUMN superseded_by jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(superseded_by) = 'array');
