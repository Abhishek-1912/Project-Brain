-- Extracting again updates requirements in place: nothing is deleted, one that is not found again is marked,
-- and the earlier wording is kept.
ALTER TABLE brain.requirement_items ADD COLUMN history jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(history) = 'array');
ALTER TABLE brain.requirement_items ADD COLUMN not_found boolean NOT NULL DEFAULT false;
