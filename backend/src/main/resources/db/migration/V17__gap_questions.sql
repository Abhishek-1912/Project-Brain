-- Gap questions say which kind of decision they are, whether the project can start without it,
-- and which requirement raised them.
ALTER TABLE brain.clarification_questions ADD COLUMN category text CHECK (char_length(category) <= 60);
ALTER TABLE brain.clarification_questions ADD COLUMN essential boolean NOT NULL DEFAULT false;
ALTER TABLE brain.clarification_questions ADD COLUMN requirement_code text CHECK (char_length(requirement_code) <= 20);
