-- Clarification questions belong to the document, not to one analysis, so a new analysis never resets them.
-- A question found in several earlier analyses keeps one live row (a decided one first); nothing is deleted.
ALTER TABLE brain.clarification_questions ADD COLUMN document_id uuid;
ALTER TABLE brain.clarification_questions ADD COLUMN question_key text;
ALTER TABLE brain.clarification_questions ADD COLUMN superseded boolean NOT NULL DEFAULT false;

CREATE FUNCTION brain.question_key(p_question text) RETURNS text
    LANGUAGE sql IMMUTABLE SET search_path = '' AS $$
    SELECT COALESCE(NULLIF(btrim(regexp_replace(lower(p_question), '[^[:alnum:]]+', ' ', 'g')), ''), lower(p_question))
$$;

-- FORCE RLS also applies to the owner, so lift it only for the backfill in this transaction.
ALTER TABLE brain.requirement_analyses NO FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.clarification_questions NO FORCE ROW LEVEL SECURITY;
UPDATE brain.clarification_questions q
SET document_id = a.document_id, question_key = brain.question_key(q.question)
FROM brain.requirement_analyses a
WHERE a.organization_id = q.organization_id AND a.id = q.analysis_id;
UPDATE brain.clarification_questions q
SET superseded = true
FROM (
    SELECT c.id, row_number() OVER (
        PARTITION BY c.organization_id, c.document_id, c.question_key
        ORDER BY (c.status <> 'OPEN') DESC, a.analysis_version DESC, c.position) AS place
    FROM brain.clarification_questions c
    JOIN brain.requirement_analyses a ON a.organization_id = c.organization_id AND a.id = c.analysis_id
) ranked
WHERE ranked.id = q.id AND ranked.place > 1;
ALTER TABLE brain.requirement_analyses FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.clarification_questions FORCE ROW LEVEL SECURITY;

-- Fills the two new columns for any insert that does not name them.
CREATE FUNCTION brain.fill_question_document() RETURNS trigger
    LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
    IF NEW.document_id IS NULL THEN
        SELECT a.document_id INTO NEW.document_id FROM brain.requirement_analyses a
        WHERE a.organization_id = NEW.organization_id AND a.id = NEW.analysis_id;
    END IF;
    IF NEW.question_key IS NULL THEN
        NEW.question_key := brain.question_key(NEW.question);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER clarification_questions_fill BEFORE INSERT ON brain.clarification_questions
    FOR EACH ROW EXECUTE FUNCTION brain.fill_question_document();
GRANT EXECUTE ON FUNCTION brain.question_key(text) TO brain_app;

ALTER TABLE brain.clarification_questions ALTER COLUMN document_id SET NOT NULL;
ALTER TABLE brain.clarification_questions ALTER COLUMN question_key SET NOT NULL;
ALTER TABLE brain.clarification_questions ADD CONSTRAINT clarification_questions_document_fkey
    FOREIGN KEY (organization_id, document_id) REFERENCES brain.requirement_documents (organization_id, id);
CREATE UNIQUE INDEX clarification_questions_live_key
    ON brain.clarification_questions (organization_id, document_id, question_key) WHERE NOT superseded;
