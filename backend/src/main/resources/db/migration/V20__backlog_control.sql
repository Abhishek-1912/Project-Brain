-- Prerequisites between stories and between the tasks made from them, where a story came from, what an AI check
-- found, what each generation changed, and likely answers to a question.
ALTER TABLE brain.story_drafts ADD COLUMN origin text NOT NULL DEFAULT 'AI' CHECK (origin IN ('AI', 'MANUAL'));
ALTER TABLE brain.story_drafts ADD COLUMN review_findings jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(review_findings) = 'array');
ALTER TABLE brain.ai_runs ADD COLUMN story_selection jsonb CHECK (jsonb_typeof(story_selection) = 'array');
ALTER TABLE brain.ai_runs ADD COLUMN change_summary jsonb CHECK (jsonb_typeof(change_summary) = 'object');
ALTER TABLE brain.clarification_questions ADD COLUMN choices jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(choices) = 'array');

CREATE TABLE brain.story_dependencies (
    organization_id     uuid NOT NULL REFERENCES brain.organizations (id),
    story_id            uuid NOT NULL,
    depends_on_story_id uuid NOT NULL,
    CONSTRAINT story_dependencies_pkey PRIMARY KEY (organization_id, story_id, depends_on_story_id),
    CONSTRAINT story_dependencies_not_self CHECK (story_id <> depends_on_story_id),
    CONSTRAINT story_dependencies_story_fkey FOREIGN KEY (organization_id, story_id)
        REFERENCES brain.story_drafts (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT story_dependencies_prerequisite_fkey FOREIGN KEY (organization_id, depends_on_story_id)
        REFERENCES brain.story_drafts (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE brain.task_dependencies (
    organization_id    uuid NOT NULL REFERENCES brain.organizations (id),
    task_id            uuid NOT NULL,
    depends_on_task_id uuid NOT NULL,
    CONSTRAINT task_dependencies_pkey PRIMARY KEY (organization_id, task_id, depends_on_task_id),
    CONSTRAINT task_dependencies_not_self CHECK (task_id <> depends_on_task_id),
    CONSTRAINT task_dependencies_task_fkey FOREIGN KEY (organization_id, task_id)
        REFERENCES brain.tasks (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT task_dependencies_prerequisite_fkey FOREIGN KEY (organization_id, depends_on_task_id)
        REFERENCES brain.tasks (organization_id, id) ON DELETE CASCADE
);

ALTER TABLE brain.story_dependencies ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.story_dependencies FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.task_dependencies ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.task_dependencies FORCE ROW LEVEL SECURITY;
CREATE POLICY story_dependencies_tenant ON brain.story_dependencies FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY task_dependencies_tenant ON brain.task_dependencies FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
GRANT SELECT, INSERT, DELETE ON brain.story_dependencies, brain.task_dependencies TO brain_app;
