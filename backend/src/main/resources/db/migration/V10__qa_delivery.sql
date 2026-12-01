-- Phase 8: testing before review, defects as tasks, and releases.

-- Task status In testing, everywhere task statuses are listed.
ALTER TABLE brain.tasks DROP CONSTRAINT tasks_status_check;
ALTER TABLE brain.tasks ADD CONSTRAINT tasks_status_check
    CHECK (status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_TESTING', 'IN_REVIEW', 'APPROVED', 'DONE'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_previous_task_status_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_previous_task_status_check
    CHECK (previous_task_status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_TESTING', 'IN_REVIEW', 'APPROVED', 'DONE'));

-- Defects are tasks of their own type. defect_of_task_id and found_in_release_id are historical ids with no foreign
-- key, like runs and pull requests, so deleting the source task or a draft release leaves the defect in place.
ALTER TABLE brain.tasks
    ADD COLUMN task_type text NOT NULL DEFAULT 'TASK' CHECK (task_type IN ('TASK', 'DEFECT')),
    ADD COLUMN testing_mode text NOT NULL DEFAULT 'DEFAULT' CHECK (testing_mode IN ('DEFAULT', 'ON', 'OFF')),
    ADD COLUMN defect_of_task_id uuid,
    ADD COLUMN severity text CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    ADD COLUMN steps_to_reproduce text CHECK (char_length(steps_to_reproduce) <= 4000),
    ADD COLUMN expected_result text CHECK (char_length(expected_result) <= 4000),
    ADD COLUMN actual_result text CHECK (char_length(actual_result) <= 4000),
    ADD COLUMN found_in_release_id uuid;
ALTER TABLE brain.tasks ADD CONSTRAINT tasks_defect_fields CHECK (
    (task_type = 'DEFECT') = (severity IS NOT NULL)
    AND (task_type = 'DEFECT' OR (defect_of_task_id IS NULL AND steps_to_reproduce IS NULL
        AND expected_result IS NULL AND actual_result IS NULL AND found_in_release_id IS NULL))
    AND (task_type <> 'DEFECT' OR testing_mode <> 'OFF'));
CREATE INDEX tasks_defect_of_idx ON brain.tasks (organization_id, defect_of_task_id) WHERE defect_of_task_id IS NOT NULL;

ALTER TABLE brain.projects ADD COLUMN testing_required_for_code boolean NOT NULL DEFAULT true;

ALTER TABLE brain.ai_runs ADD COLUMN run_mode text NOT NULL DEFAULT 'DEVELOP' CHECK (run_mode IN ('DEVELOP', 'QA'));
ALTER TABLE brain.ai_runs DROP CONSTRAINT ai_runs_run_type_check;
ALTER TABLE brain.ai_runs ADD CONSTRAINT ai_runs_run_type_check
    CHECK (run_type IN ('ANALYSIS', 'STORIES', 'ARCHITECTURE', 'AGENT', 'CONTRACT_DRAFT', 'RELEASE_NOTES'));

ALTER TABLE brain.task_reviews DROP CONSTRAINT task_reviews_action_check;
ALTER TABLE brain.task_reviews ADD CONSTRAINT task_reviews_action_check
    CHECK (action IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'REOPENED', 'STALE', 'TESTING_PASSED',
                      'TESTING_FAILED'));

-- One testing round per submission that needs testing. task_id has no foreign key, like runs.
CREATE TABLE brain.test_rounds (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    project_id      uuid NOT NULL,
    task_id         uuid NOT NULL,
    round_number    integer NOT NULL CHECK (round_number > 0),
    status          text NOT NULL CHECK (status IN ('OPEN', 'PASSED', 'FAILED', 'CANCELLED')),
    tested_sha      text CHECK (char_length(tested_sha) BETWEEN 1 AND 64),
    start_sha       text CHECK (char_length(start_sha) BETWEEN 1 AND 64),
    qa_run_id       uuid,
    -- Set while a QA code run's commits have not been checked for changes outside the tests.
    qa_base_sha     text CHECK (char_length(qa_base_sha) BETWEEN 1 AND 64),
    tests_passed    integer CHECK (tests_passed >= 0),
    tests_failed    integer CHECK (tests_failed >= 0),
    tests_skipped   integer CHECK (tests_skipped >= 0),
    lint_passed     boolean,
    output_tail     text CHECK (char_length(output_tail) <= 8000),
    note            text CHECK (char_length(note) <= 4000),
    signed_off_by   uuid REFERENCES brain.profiles (id),
    signed_off_at   timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT test_rounds_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT test_rounds_number_key UNIQUE (organization_id, task_id, round_number),
    CONSTRAINT test_rounds_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE UNIQUE INDEX test_rounds_one_open_per_task ON brain.test_rounds (organization_id, task_id)
    WHERE status = 'OPEN';

CREATE TABLE brain.test_cases (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    round_id        uuid NOT NULL,
    position        integer NOT NULL CHECK (position >= 0),
    title           text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    steps           text CHECK (char_length(steps) <= 4000),
    expected_result text CHECK (char_length(expected_result) <= 4000),
    result          text NOT NULL DEFAULT 'PENDING' CHECK (result IN ('PENDING', 'PASS', 'FAIL', 'SKIP')),
    result_note     text CHECK (char_length(result_note) <= 4000),
    source          text NOT NULL CHECK (source IN ('AGENT', 'PERSON')),
    updated_by      uuid REFERENCES brain.profiles (id),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT test_cases_round_fkey FOREIGN KEY (organization_id, round_id)
        REFERENCES brain.test_rounds (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX test_cases_round_idx ON brain.test_cases (organization_id, round_id, position);

CREATE TABLE brain.releases (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES brain.organizations (id),
    project_id         uuid NOT NULL,
    name               text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 80),
    status             text NOT NULL CHECK (status IN ('DRAFT', 'SIGNED_OFF')),
    notes              text CHECK (char_length(notes) <= 50000),
    created_by         uuid NOT NULL REFERENCES brain.profiles (id),
    created_at         timestamptz NOT NULL DEFAULT now(),
    signed_off_by      uuid REFERENCES brain.profiles (id),
    signed_off_at      timestamptz,
    tag_sha            text CHECK (char_length(tag_sha) BETWEEN 1 AND 64),
    git_tag            text CHECK (char_length(git_tag) BETWEEN 1 AND 100),
    github_release_url text CHECK (github_release_url LIKE 'https://github.com/%' AND char_length(github_release_url) <= 500),
    github_error       text CHECK (char_length(github_error) <= 500),
    version            bigint NOT NULL DEFAULT 0,
    CONSTRAINT releases_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT releases_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT releases_signed_off CHECK ((status = 'SIGNED_OFF') = (signed_off_at IS NOT NULL))
);
CREATE UNIQUE INDEX releases_project_name_key ON brain.releases (organization_id, project_id, lower(name));

-- A task belongs to at most one release. task_id has no foreign key, like runs.
CREATE TABLE brain.release_items (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    release_id      uuid NOT NULL,
    task_id         uuid NOT NULL,
    PRIMARY KEY (organization_id, task_id),
    CONSTRAINT release_items_release_fkey FOREIGN KEY (organization_id, release_id)
        REFERENCES brain.releases (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX release_items_release_idx ON brain.release_items (organization_id, release_id);

ALTER TABLE brain.test_rounds ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.test_rounds FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.test_cases ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.test_cases FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.releases ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.releases FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.release_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.release_items FORCE ROW LEVEL SECURITY;

CREATE POLICY test_rounds_tenant ON brain.test_rounds FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY test_cases_tenant ON brain.test_cases FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY releases_tenant ON brain.releases FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY release_items_tenant ON brain.release_items FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());

GRANT SELECT, INSERT, UPDATE ON brain.test_rounds TO brain_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON brain.test_cases, brain.releases, brain.release_items TO brain_app;
