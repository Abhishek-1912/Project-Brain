-- Phase 9 part A: CRM and client portal.
-- Client users are never organization members. A portal request sets app.current_user_id and app.current_client_id
-- but never app.current_org_id, so every organization table shows it nothing. The portal reads only its own tables
-- through the client_id policies below, plus the SECURITY DEFINER functions at the end.

-- CRM ---------------------------------------------------------------------------------------------------------------

CREATE TABLE brain.leads (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    company_name    text NOT NULL CHECK (char_length(btrim(company_name)) BETWEEN 1 AND 200),
    contact_name    text CHECK (char_length(btrim(contact_name)) BETWEEN 1 AND 200),
    email           text CHECK (char_length(btrim(email)) BETWEEN 3 AND 320),
    phone           text CHECK (char_length(phone) <= 40),
    source          text CHECK (char_length(source) <= 100),
    status          text NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'CONTACTED', 'QUALIFIED', 'WON', 'LOST')),
    lost_reason     text CHECK (char_length(btrim(lost_reason)) BETWEEN 1 AND 500),
    owner_user_id   uuid REFERENCES brain.profiles (id),
    notes           text CHECK (char_length(notes) <= 10000),
    client_id       uuid,
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT leads_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT leads_lost_reason CHECK ((status = 'LOST') = (lost_reason IS NOT NULL)),
    CONSTRAINT leads_won_client CHECK ((status = 'WON') = (client_id IS NOT NULL))
);
CREATE INDEX leads_org_status_idx ON brain.leads (organization_id, status, created_at DESC);

CREATE TABLE brain.clients (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    name            text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 200),
    status          text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    notes           text CHECK (char_length(notes) <= 10000),
    lead_id         uuid,
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT clients_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT clients_lead_fkey FOREIGN KEY (organization_id, lead_id) REFERENCES brain.leads (organization_id, id)
);
CREATE UNIQUE INDEX clients_org_lower_name_key ON brain.clients (organization_id, lower(name));

ALTER TABLE brain.leads ADD CONSTRAINT leads_client_fkey
    FOREIGN KEY (organization_id, client_id) REFERENCES brain.clients (organization_id, id);

CREATE TABLE brain.contacts (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    name            text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 200),
    email           text CHECK (char_length(btrim(email)) BETWEEN 3 AND 320),
    phone           text CHECK (char_length(phone) <= 40),
    job_title       text CHECK (char_length(job_title) <= 100),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT contacts_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT contacts_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id)
);
CREATE INDEX contacts_client_idx ON brain.contacts (organization_id, client_id);

CREATE TABLE brain.opportunities (
    id                  uuid PRIMARY KEY,
    organization_id     uuid NOT NULL REFERENCES brain.organizations (id),
    lead_id             uuid,
    client_id           uuid,
    title               text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    estimated_value     numeric(14, 2) CHECK (estimated_value >= 0),
    currency            text NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    stage               text NOT NULL DEFAULT 'OPEN' CHECK (stage IN ('OPEN', 'WON', 'LOST')),
    expected_close_date date,
    project_id          uuid,
    created_by          uuid NOT NULL REFERENCES brain.profiles (id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    version             bigint NOT NULL DEFAULT 0,
    CONSTRAINT opportunities_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT opportunities_one_owner CHECK ((lead_id IS NULL) <> (client_id IS NULL)),
    CONSTRAINT opportunities_project_needs_client CHECK (project_id IS NULL OR client_id IS NOT NULL),
    CONSTRAINT opportunities_lead_fkey FOREIGN KEY (organization_id, lead_id) REFERENCES brain.leads (organization_id, id),
    CONSTRAINT opportunities_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT opportunities_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE INDEX opportunities_lead_idx ON brain.opportunities (organization_id, lead_id);
CREATE INDEX opportunities_client_idx ON brain.opportunities (organization_id, client_id);

-- Append-only: a correction is a new entry. Converting a lead moves its entries to the client.
CREATE TABLE brain.follow_ups (
    id                uuid PRIMARY KEY,
    organization_id   uuid NOT NULL REFERENCES brain.organizations (id),
    lead_id           uuid,
    client_id         uuid,
    opportunity_id    uuid,
    kind              text NOT NULL CHECK (kind IN ('CALL', 'EMAIL', 'MEETING', 'NOTE')),
    summary           text NOT NULL CHECK (char_length(btrim(summary)) BETWEEN 1 AND 4000),
    happened_at       timestamptz NOT NULL,
    next_follow_up_on date,
    created_by        uuid NOT NULL REFERENCES brain.profiles (id),
    created_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT follow_ups_one_owner CHECK ((lead_id IS NULL) <> (client_id IS NULL)),
    CONSTRAINT follow_ups_lead_fkey FOREIGN KEY (organization_id, lead_id) REFERENCES brain.leads (organization_id, id),
    CONSTRAINT follow_ups_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT follow_ups_opportunity_fkey FOREIGN KEY (organization_id, opportunity_id)
        REFERENCES brain.opportunities (organization_id, id)
);
CREATE INDEX follow_ups_lead_idx ON brain.follow_ups (organization_id, lead_id, happened_at DESC);
CREATE INDEX follow_ups_client_idx ON brain.follow_ups (organization_id, client_id, happened_at DESC);

-- A project belongs to at most one client.
CREATE TABLE brain.client_projects (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    project_id      uuid NOT NULL,
    linked_by       uuid NOT NULL REFERENCES brain.profiles (id),
    linked_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, project_id),
    CONSTRAINT client_projects_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT client_projects_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE INDEX client_projects_client_idx ON brain.client_projects (organization_id, client_id);

-- Portal access ------------------------------------------------------------------------------------------------------

CREATE TABLE brain.client_portal_invites (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    contact_id      uuid NOT NULL,
    email           text NOT NULL CHECK (char_length(btrim(email)) BETWEEN 3 AND 320),
    token_hash      text NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    expires_at      timestamptz NOT NULL,
    accepted_by     uuid REFERENCES brain.profiles (id),
    accepted_at     timestamptz,
    cancelled_by    uuid REFERENCES brain.profiles (id),
    cancelled_at    timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT client_portal_invites_accepted_pair CHECK ((accepted_by IS NULL) = (accepted_at IS NULL)),
    CONSTRAINT client_portal_invites_cancelled_pair CHECK ((cancelled_by IS NULL) = (cancelled_at IS NULL)),
    CONSTRAINT client_portal_invites_one_outcome CHECK (accepted_at IS NULL OR cancelled_at IS NULL),
    CONSTRAINT client_portal_invites_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    -- Removing a contact removes its invites, so an old link stops working.
    CONSTRAINT client_portal_invites_contact_fkey FOREIGN KEY (organization_id, contact_id)
        REFERENCES brain.contacts (organization_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX client_portal_invites_pending_contact_key ON brain.client_portal_invites (organization_id, contact_id)
    WHERE accepted_at IS NULL AND cancelled_at IS NULL;

CREATE TABLE brain.client_users (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    contact_id      uuid NOT NULL,
    user_id         uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, contact_id),
    CONSTRAINT client_users_client_user_key UNIQUE (client_id, user_id),
    CONSTRAINT client_users_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT client_users_contact_fkey FOREIGN KEY (organization_id, contact_id)
        REFERENCES brain.contacts (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX client_users_user_idx ON brain.client_users (user_id);

-- Scope and release decisions -------------------------------------------------------------------------------------

CREATE TABLE brain.scope_versions (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    client_id        uuid NOT NULL,
    project_id       uuid NOT NULL,
    number           integer NOT NULL CHECK (number > 0),
    summary          text NOT NULL CHECK (char_length(btrim(summary)) BETWEEN 1 AND 10000),
    stories          jsonb NOT NULL CHECK (jsonb_typeof(stories) = 'array'),
    status           text NOT NULL CHECK (status IN ('SENT', 'APPROVED', 'CHANGES_REQUESTED', 'WITHDRAWN')),
    sent_by          uuid NOT NULL REFERENCES brain.profiles (id),
    sent_at          timestamptz NOT NULL DEFAULT now(),
    withdrawn_by     uuid REFERENCES brain.profiles (id),
    withdrawn_at     timestamptz,
    decided_by       uuid REFERENCES brain.profiles (id),
    decided_by_name  text CHECK (char_length(decided_by_name) <= 200),
    decided_at       timestamptz,
    decision_comment text CHECK (char_length(btrim(decision_comment)) BETWEEN 1 AND 4000),
    version          bigint NOT NULL DEFAULT 0,
    CONSTRAINT scope_versions_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT scope_versions_project_number_key UNIQUE (organization_id, project_id, number),
    CONSTRAINT scope_versions_decided CHECK ((status IN ('APPROVED', 'CHANGES_REQUESTED')) = (decided_at IS NOT NULL)),
    CONSTRAINT scope_versions_changes_comment CHECK (status <> 'CHANGES_REQUESTED' OR decision_comment IS NOT NULL),
    CONSTRAINT scope_versions_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT scope_versions_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id)
);
CREATE UNIQUE INDEX scope_versions_one_sent_key ON brain.scope_versions (organization_id, project_id)
    WHERE status = 'SENT';

CREATE TABLE brain.release_acceptances (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    client_id        uuid NOT NULL,
    project_id       uuid NOT NULL,
    release_id       uuid NOT NULL,
    release_name     text NOT NULL CHECK (char_length(btrim(release_name)) BETWEEN 1 AND 80),
    release_notes    text CHECK (char_length(release_notes) <= 50000),
    signed_off_at    timestamptz NOT NULL,
    status           text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'PROBLEM_REPORTED')),
    sent_by          uuid NOT NULL REFERENCES brain.profiles (id),
    sent_at          timestamptz NOT NULL DEFAULT now(),
    decided_by       uuid REFERENCES brain.profiles (id),
    decided_by_name  text CHECK (char_length(decided_by_name) <= 200),
    decided_at       timestamptz,
    decision_comment text CHECK (char_length(btrim(decision_comment)) BETWEEN 1 AND 4000),
    version          bigint NOT NULL DEFAULT 0,
    CONSTRAINT release_acceptances_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT release_acceptances_release_key UNIQUE (organization_id, release_id),
    CONSTRAINT release_acceptances_decided CHECK ((status <> 'PENDING') = (decided_at IS NOT NULL)),
    CONSTRAINT release_acceptances_problem_comment CHECK (status <> 'PROBLEM_REPORTED' OR decision_comment IS NOT NULL),
    CONSTRAINT release_acceptances_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT release_acceptances_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT release_acceptances_release_fkey FOREIGN KEY (organization_id, release_id)
        REFERENCES brain.releases (organization_id, id)
);

-- Row-level security: the organization policy for team requests ---------------------------------------------------

ALTER TABLE brain.leads ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.leads FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.clients ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.clients FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.contacts ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.contacts FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.opportunities ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.opportunities FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.follow_ups ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.follow_ups FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.client_projects ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.client_projects FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.client_portal_invites ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.client_portal_invites FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.client_users ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.client_users FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.scope_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.scope_versions FORCE ROW LEVEL SECURITY;
ALTER TABLE brain.release_acceptances ENABLE ROW LEVEL SECURITY;
ALTER TABLE brain.release_acceptances FORCE ROW LEVEL SECURITY;

CREATE POLICY leads_tenant ON brain.leads FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY clients_tenant ON brain.clients FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY contacts_tenant ON brain.contacts FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY opportunities_tenant ON brain.opportunities FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY follow_ups_tenant ON brain.follow_ups FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY client_projects_tenant ON brain.client_projects FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY client_portal_invites_tenant ON brain.client_portal_invites FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY client_users_tenant ON brain.client_users FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY scope_versions_tenant ON brain.scope_versions FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());
CREATE POLICY release_acceptances_tenant ON brain.release_acceptances FOR ALL TO brain_app
    USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id());

GRANT SELECT, INSERT, UPDATE ON brain.leads, brain.clients, brain.opportunities, brain.client_portal_invites,
    brain.scope_versions TO brain_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON brain.contacts TO brain_app;
GRANT SELECT, INSERT, DELETE ON brain.client_projects, brain.client_users TO brain_app;
GRANT SELECT, INSERT ON brain.follow_ups, brain.release_acceptances TO brain_app;
GRANT UPDATE (lead_id, client_id) ON brain.follow_ups TO brain_app;

-- Portal context ---------------------------------------------------------------------------------------------------

CREATE FUNCTION brain.current_client_id() RETURNS uuid
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(current_setting('app.current_client_id', true), '')::uuid $$;
REVOKE ALL ON FUNCTION brain.current_client_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.current_client_id() TO brain_app;

-- The SECURITY DEFINER functions below run as brain_migrator, which has no BYPASSRLS. These policies give it only the
-- rows of clients the signed-in user is a client user of, or of the one invite being accepted.
CREATE FUNCTION brain.current_portal_invite_hash() RETURNS text
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(current_setting('app.current_portal_invite_hash', true), '') $$;
REVOKE ALL ON FUNCTION brain.current_portal_invite_hash() FROM PUBLIC;

CREATE POLICY client_users_portal_owner_select ON brain.client_users FOR SELECT TO brain_migrator
    USING (user_id = brain.current_user_id());
CREATE POLICY client_users_portal_owner_insert ON brain.client_users FOR INSERT TO brain_migrator
    WITH CHECK (user_id = brain.current_user_id() AND contact_id IN (
        SELECT i.contact_id FROM brain.client_portal_invites i WHERE i.token_hash = brain.current_portal_invite_hash()));
CREATE POLICY clients_portal_owner_select ON brain.clients FOR SELECT TO brain_migrator
    USING (id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY organizations_portal_owner_select ON brain.organizations FOR SELECT TO brain_migrator
    USING (id IN (SELECT cu.organization_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY client_projects_portal_owner_select ON brain.client_projects FOR SELECT TO brain_migrator
    USING (client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY projects_portal_owner_select ON brain.projects FOR SELECT TO brain_migrator
    USING (id IN (SELECT cp.project_id FROM brain.client_projects cp WHERE cp.client_id = brain.current_client_id()));
CREATE POLICY story_drafts_portal_owner_select ON brain.story_drafts FOR SELECT TO brain_migrator
    USING (project_id IN (SELECT cp.project_id FROM brain.client_projects cp
        WHERE cp.client_id = brain.current_client_id()));
CREATE POLICY tasks_portal_owner_select ON brain.tasks FOR SELECT TO brain_migrator
    USING (project_id IN (SELECT cp.project_id FROM brain.client_projects cp
        WHERE cp.client_id = brain.current_client_id()));
CREATE POLICY contacts_portal_owner_select ON brain.contacts FOR SELECT TO brain_migrator
    USING (id IN (SELECT cu.contact_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id())
        OR id IN (SELECT i.contact_id FROM brain.client_portal_invites i
            WHERE i.token_hash = brain.current_portal_invite_hash()));
CREATE POLICY client_portal_invites_accept_select ON brain.client_portal_invites FOR SELECT TO brain_migrator
    USING (token_hash = brain.current_portal_invite_hash());
CREATE POLICY client_portal_invites_accept_update ON brain.client_portal_invites FOR UPDATE TO brain_migrator
    USING (token_hash = brain.current_portal_invite_hash());
-- Lets the portal functions refuse a person who is a member of the client's own organization.
CREATE POLICY organization_members_portal_owner_select ON brain.organization_members FOR SELECT TO brain_migrator
    USING (user_id = brain.current_user_id());
CREATE POLICY profiles_portal_owner_select ON brain.profiles FOR SELECT TO brain_migrator
    USING (id = brain.current_user_id());
CREATE POLICY scope_versions_portal_owner_select ON brain.scope_versions FOR SELECT TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY scope_versions_portal_owner_update ON brain.scope_versions FOR UPDATE TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY release_acceptances_portal_owner_select ON brain.release_acceptances FOR SELECT TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY release_acceptances_portal_owner_update ON brain.release_acceptances FOR UPDATE TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY audit_events_portal_owner_insert ON brain.audit_events FOR INSERT TO brain_migrator
    WITH CHECK (actor_id = brain.current_user_id() AND metadata ->> 'source' = 'PORTAL');

-- True when the signed-in user is a client user of this active client and not a member of its organization, so a
-- team member can never record a client's decision.
CREATE FUNCTION brain.is_portal_user_of(p_client uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT EXISTS (
        SELECT 1 FROM brain.client_users cu
        JOIN brain.clients c ON c.organization_id = cu.organization_id AND c.id = cu.client_id
        WHERE cu.client_id = p_client AND cu.user_id = brain.current_user_id() AND c.status = 'ACTIVE'
          AND NOT EXISTS (SELECT 1 FROM brain.organization_members m
                          WHERE m.organization_id = cu.organization_id AND m.user_id = brain.current_user_id())
    )
$$;

-- True when the project is still linked to the client and the signed-in user may see that client.
CREATE FUNCTION brain.portal_project_linked(p_client uuid, p_project uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT brain.is_portal_user_of(p_client) AND EXISTS (
        SELECT 1 FROM brain.client_projects cp WHERE cp.client_id = p_client AND cp.project_id = p_project
    )
$$;

-- The organization of an active client the signed-in user is a client user of, else null. PortalTx calls it.
CREATE FUNCTION brain.portal_client_org(p_client uuid) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT c.organization_id FROM brain.clients c
    WHERE c.id = p_client AND brain.is_portal_user_of(p_client)
$$;

CREATE FUNCTION brain.my_portal_clients()
    RETURNS TABLE (client_id uuid, client_name text, organization_name text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT c.id, c.name, o.name
    FROM brain.client_users cu
    JOIN brain.clients c ON c.organization_id = cu.organization_id AND c.id = cu.client_id
    JOIN brain.organizations o ON o.id = c.organization_id
    WHERE cu.user_id = brain.current_user_id() AND c.status = 'ACTIVE'
    ORDER BY c.name
$$;

-- Accepts a pending, unexpired portal invite for the signed-in user's own email, unless they are a member of the
-- client's organization. Returns the client id, else null.
CREATE FUNCTION brain.accept_portal_invite(p_hash text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    invite record;
    my_email text;
BEGIN
    PERFORM set_config('app.current_portal_invite_hash', p_hash, true);
    SELECT i.* INTO invite FROM brain.client_portal_invites i
    WHERE i.token_hash = p_hash AND i.accepted_at IS NULL AND i.cancelled_at IS NULL AND i.expires_at > now()
    FOR UPDATE;
    SELECT p.email INTO my_email FROM brain.profiles p WHERE p.id = brain.current_user_id();
    IF invite.id IS NULL OR my_email IS NULL OR lower(btrim(my_email)) <> lower(btrim(invite.email))
            OR NOT EXISTS (SELECT 1 FROM brain.contacts c WHERE c.id = invite.contact_id)
            OR EXISTS (SELECT 1 FROM brain.organization_members m
                       WHERE m.organization_id = invite.organization_id AND m.user_id = brain.current_user_id()) THEN
        PERFORM set_config('app.current_portal_invite_hash', '', true);
        RETURN NULL;
    END IF;
    INSERT INTO brain.client_users (organization_id, client_id, contact_id, user_id)
    VALUES (invite.organization_id, invite.client_id, invite.contact_id, brain.current_user_id())
    ON CONFLICT DO NOTHING;
    IF NOT EXISTS (SELECT 1 FROM brain.client_users cu
            WHERE cu.contact_id = invite.contact_id AND cu.user_id = brain.current_user_id()) THEN
        PERFORM set_config('app.current_portal_invite_hash', '', true);
        RETURN NULL;
    END IF;
    UPDATE brain.client_portal_invites SET accepted_by = brain.current_user_id(), accepted_at = now()
    WHERE id = invite.id;
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), invite.organization_id, brain.current_user_id(), 'PORTAL_INVITE_ACCEPTED',
        'CLIENT', invite.client_id, jsonb_build_object('source', 'PORTAL', 'contactId', invite.contact_id));
    PERFORM set_config('app.current_portal_invite_hash', '', true);
    RETURN invite.client_id;
END
$$;

-- Projects of the current portal client with story progress. Stories come from the latest approved scope version,
-- else the project's approved and converted stories. A story is done when the task it became is DONE.
CREATE FUNCTION brain.portal_projects()
    RETURNS TABLE (project_id uuid, name text, status text, stories_total integer, stories_done integer)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    WITH me AS (
        SELECT brain.current_client_id() AS client_id WHERE brain.is_portal_user_of(brain.current_client_id())
    ),
    linked AS (
        SELECT p.id, p.name, p.status FROM brain.projects p
        JOIN brain.client_projects cp ON cp.organization_id = p.organization_id AND cp.project_id = p.id
        JOIN me ON me.client_id = cp.client_id
    ),
    agreed AS (
        SELECT DISTINCT ON (sv.project_id) sv.project_id, sv.stories FROM brain.scope_versions sv
        JOIN linked l ON l.id = sv.project_id
        WHERE sv.client_id = brain.current_client_id() AND sv.status = 'APPROVED'
        ORDER BY sv.project_id, sv.number DESC
    ),
    story_ids AS (
        SELECT a.project_id, (s ->> 'id')::uuid AS story_id FROM agreed a, jsonb_array_elements(a.stories) s
        UNION ALL
        SELECT d.project_id, d.id FROM brain.story_drafts d JOIN linked l ON l.id = d.project_id
        WHERE d.status IN ('APPROVED', 'CONVERTED') AND NOT EXISTS (SELECT 1 FROM agreed a WHERE a.project_id = d.project_id)
    )
    SELECT l.id, l.name, l.status, count(si.story_id)::integer, count(t.id)::integer
    FROM linked l
    LEFT JOIN story_ids si ON si.project_id = l.id
    LEFT JOIN brain.story_drafts d ON d.project_id = l.id AND d.id = si.story_id
    LEFT JOIN brain.tasks t ON t.organization_id = d.organization_id AND t.id = d.task_id AND t.status = 'DONE'
    GROUP BY l.id, l.name, l.status
    ORDER BY l.name
$$;

-- The deciding contact's name, for the decision record.
CREATE FUNCTION brain.portal_contact_name(p_client uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT c.name FROM brain.contacts c
    JOIN brain.client_users cu ON cu.organization_id = c.organization_id AND cu.contact_id = c.id
    WHERE cu.client_id = p_client AND cu.user_id = brain.current_user_id()
$$;

-- Records a client's scope decision. Returns OK, NOT_FOUND, or STALE when the version is no longer the open one or
-- is not the number the contact saw.
CREATE FUNCTION brain.portal_decide_scope(p_version uuid, p_number integer, p_approve boolean, p_comment text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    v record;
BEGIN
    SELECT sv.* INTO v FROM brain.scope_versions sv
    WHERE sv.id = p_version AND sv.client_id = brain.current_client_id()
    FOR UPDATE;
    IF v.id IS NULL OR NOT brain.portal_project_linked(v.client_id, v.project_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF v.status <> 'SENT' OR v.number <> p_number THEN
        RETURN 'STALE';
    END IF;
    UPDATE brain.scope_versions
    SET status = CASE WHEN p_approve THEN 'APPROVED' ELSE 'CHANGES_REQUESTED' END,
        decided_by = brain.current_user_id(), decided_by_name = brain.portal_contact_name(v.client_id),
        decided_at = now(), decision_comment = NULLIF(btrim(p_comment), ''), version = version + 1
    WHERE id = v.id;
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), v.organization_id, brain.current_user_id(),
        CASE WHEN p_approve THEN 'SCOPE_APPROVED' ELSE 'SCOPE_CHANGES_REQUESTED' END, 'SCOPE_VERSION', v.id,
        jsonb_build_object('source', 'PORTAL', 'projectId', v.project_id, 'number', v.number));
    RETURN 'OK';
END
$$;

-- Records a client's release decision. Returns OK, NOT_FOUND, or DECIDED when it was already decided.
CREATE FUNCTION brain.portal_decide_release(p_acceptance uuid, p_accept boolean, p_comment text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    a record;
BEGIN
    SELECT ra.* INTO a FROM brain.release_acceptances ra
    WHERE ra.id = p_acceptance AND ra.client_id = brain.current_client_id()
    FOR UPDATE;
    IF a.id IS NULL OR NOT brain.portal_project_linked(a.client_id, a.project_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF a.status <> 'PENDING' THEN
        RETURN 'DECIDED';
    END IF;
    UPDATE brain.release_acceptances
    SET status = CASE WHEN p_accept THEN 'ACCEPTED' ELSE 'PROBLEM_REPORTED' END,
        decided_by = brain.current_user_id(), decided_by_name = brain.portal_contact_name(a.client_id),
        decided_at = now(), decision_comment = NULLIF(btrim(p_comment), ''), version = version + 1
    WHERE id = a.id;
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), a.organization_id, brain.current_user_id(),
        CASE WHEN p_accept THEN 'RELEASE_ACCEPTED' ELSE 'RELEASE_PROBLEM_REPORTED' END, 'RELEASE', a.release_id,
        jsonb_build_object('source', 'PORTAL', 'projectId', a.project_id));
    RETURN 'OK';
END
$$;

REVOKE ALL ON FUNCTION brain.is_portal_user_of(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_project_linked(uuid, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_client_org(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.my_portal_clients() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.accept_portal_invite(text) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_projects() FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_contact_name(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_decide_scope(uuid, integer, boolean, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_decide_release(uuid, boolean, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.portal_project_linked(uuid, uuid) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.portal_client_org(uuid) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.my_portal_clients() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.accept_portal_invite(text) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.portal_projects() TO brain_app;
GRANT EXECUTE ON FUNCTION brain.portal_decide_scope(uuid, integer, boolean, text) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.portal_decide_release(uuid, boolean, text) TO brain_app;

-- Portal read policies for brain_app: only the current portal client's rows, and only for projects still linked to it.
CREATE POLICY client_users_portal_select ON brain.client_users FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND user_id = brain.current_user_id());
CREATE POLICY scope_versions_portal_select ON brain.scope_versions FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND brain.portal_project_linked(client_id, project_id));
CREATE POLICY release_acceptances_portal_select ON brain.release_acceptances FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND brain.portal_project_linked(client_id, project_id));
