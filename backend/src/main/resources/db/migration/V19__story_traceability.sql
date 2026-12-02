-- Which requirements of the inventory a story delivers, and where it sits in the backlog.
ALTER TABLE brain.story_drafts ADD COLUMN epic text CHECK (char_length(epic) <= 120);
ALTER TABLE brain.story_drafts ADD COLUMN feature text CHECK (char_length(feature) <= 120);
ALTER TABLE brain.story_drafts ADD COLUMN requirement_codes jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(requirement_codes) = 'array');
