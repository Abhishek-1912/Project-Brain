-- Phase 9 part B: proposals, contracts and billing.
-- Quotations and proposals are team-only. Sent contracts, sent invoices, their lines and live payments are readable in
-- the portal through client_id policies that also require the project to be linked to that client. Portal decisions,
-- payment orders and gateway payments go only through the SECURITY DEFINER functions at the end.

ALTER TABLE brain.clients ADD COLUMN billing_address text CHECK (char_length(billing_address) <= 1000);
ALTER TABLE brain.clients ADD COLUMN tax_id text CHECK (char_length(tax_id) <= 50);

-- Settings and numbering ----------------------------------------------------------------------------------------------

CREATE TABLE brain.billing_settings (
    organization_id      uuid PRIMARY KEY REFERENCES brain.organizations (id),
    legal_name           text CHECK (char_length(btrim(legal_name)) BETWEEN 1 AND 200),
    address              text CHECK (char_length(address) <= 1000),
    tax_id               text CHECK (char_length(tax_id) <= 50),
    payment_instructions text CHECK (char_length(payment_instructions) <= 4000),
    default_currency     text NOT NULL DEFAULT 'INR' CHECK (default_currency ~ '^[A-Z]{3}$'),
    default_tax_label    text CHECK (char_length(btrim(default_tax_label)) BETWEEN 1 AND 40),
    default_tax_percent  numeric(5, 2) CHECK (default_tax_percent BETWEEN 0 AND 100),
    payment_terms_days   integer NOT NULL DEFAULT 15 CHECK (payment_terms_days BETWEEN 0 AND 365),
    updated_by           uuid REFERENCES brain.profiles (id),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    version              bigint NOT NULL DEFAULT 0,
    CONSTRAINT billing_settings_tax_pair CHECK ((default_tax_label IS NULL) = (default_tax_percent IS NULL))
);

CREATE TABLE brain.document_counters (
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    kind            text NOT NULL CHECK (kind IN ('QUOTATION', 'INVOICE')),
    year            integer NOT NULL CHECK (year BETWEEN 2000 AND 9999),
    last_number     integer NOT NULL CHECK (last_number BETWEEN 0 AND 9999),
    PRIMARY KEY (organization_id, kind, year)
);

-- Quotations and proposals --------------------------------------------------------------------------------------------

CREATE TABLE brain.quotations (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    opportunity_id  uuid NOT NULL,
    number          text CHECK (number ~ '^QUO-[0-9]{4}-[0-9]{4}$'),
    title           text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    currency        text NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    valid_until     date,
    notes           text CHECK (char_length(notes) <= 10000),
    tax_label       text CHECK (char_length(btrim(tax_label)) BETWEEN 1 AND 40),
    tax_percent     numeric(5, 2) CHECK (tax_percent BETWEEN 0 AND 100),
    subtotal        numeric(14, 2) NOT NULL DEFAULT 0 CHECK (subtotal >= 0),
    tax_amount      numeric(14, 2) NOT NULL DEFAULT 0 CHECK (tax_amount >= 0),
    total           numeric(14, 2) NOT NULL DEFAULT 0 CHECK (total >= 0),
    status          text NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REJECTED', 'SUPERSEDED')),
    revised_from_id uuid,
    sent_at         timestamptz,
    sent_by         uuid REFERENCES brain.profiles (id),
    outcome_at      timestamptz,
    outcome_by      uuid REFERENCES brain.profiles (id),
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT quotations_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT quotations_number_key UNIQUE (organization_id, number),
    CONSTRAINT quotations_numbered_when_sent CHECK ((status = 'DRAFT') = (number IS NULL)),
    CONSTRAINT quotations_tax_pair CHECK ((tax_label IS NULL) = (tax_percent IS NULL)),
    CONSTRAINT quotations_opportunity_fkey FOREIGN KEY (organization_id, opportunity_id)
        REFERENCES brain.opportunities (organization_id, id),
    CONSTRAINT quotations_revised_from_fkey FOREIGN KEY (organization_id, revised_from_id)
        REFERENCES brain.quotations (organization_id, id)
);
CREATE INDEX quotations_opportunity_idx ON brain.quotations (organization_id, opportunity_id, created_at DESC);

CREATE TABLE brain.quotation_lines (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    quotation_id    uuid NOT NULL,
    position        integer NOT NULL CHECK (position BETWEEN 1 AND 100),
    description     text NOT NULL CHECK (char_length(btrim(description)) BETWEEN 1 AND 500),
    quantity        numeric(10, 2) NOT NULL CHECK (quantity > 0),
    unit_price      numeric(14, 2) NOT NULL CHECK (unit_price >= 0),
    amount          numeric(14, 2) NOT NULL CHECK (amount >= 0),
    CONSTRAINT quotation_lines_position_key UNIQUE (organization_id, quotation_id, position),
    CONSTRAINT quotation_lines_quotation_fkey FOREIGN KEY (organization_id, quotation_id)
        REFERENCES brain.quotations (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE brain.proposals (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES brain.organizations (id),
    opportunity_id     uuid NOT NULL,
    quotation_id       uuid,
    title              text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    scope_summary      text CHECK (char_length(scope_summary) <= 10000),
    deliverables       jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(deliverables) = 'array'),
    timeline           jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(timeline) = 'array'),
    technical_approach text CHECK (char_length(technical_approach) <= 20000),
    status             text NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REJECTED', 'WITHDRAWN', 'SUPERSEDED')),
    revised_from_id    uuid,
    sent_at            timestamptz,
    sent_by            uuid REFERENCES brain.profiles (id),
    outcome_at         timestamptz,
    outcome_by         uuid REFERENCES brain.profiles (id),
    created_by         uuid NOT NULL REFERENCES brain.profiles (id),
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    version            bigint NOT NULL DEFAULT 0,
    CONSTRAINT proposals_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT proposals_sent_has_pricing CHECK (status IN ('DRAFT', 'WITHDRAWN') OR quotation_id IS NOT NULL),
    CONSTRAINT proposals_opportunity_fkey FOREIGN KEY (organization_id, opportunity_id)
        REFERENCES brain.opportunities (organization_id, id),
    CONSTRAINT proposals_quotation_fkey FOREIGN KEY (organization_id, quotation_id)
        REFERENCES brain.quotations (organization_id, id),
    CONSTRAINT proposals_revised_from_fkey FOREIGN KEY (organization_id, revised_from_id)
        REFERENCES brain.proposals (organization_id, id)
);
CREATE INDEX proposals_opportunity_idx ON brain.proposals (organization_id, opportunity_id, created_at DESC);
CREATE UNIQUE INDEX proposals_one_sent_key ON brain.proposals (organization_id, opportunity_id) WHERE status = 'SENT';

-- Contracts -----------------------------------------------------------------------------------------------------------

CREATE TABLE brain.contracts (
    id                    uuid PRIMARY KEY,
    organization_id       uuid NOT NULL REFERENCES brain.organizations (id),
    client_id             uuid NOT NULL,
    project_id            uuid NOT NULL,
    scope_version_id      uuid NOT NULL,
    proposal_id           uuid,
    number                integer CHECK (number > 0),
    title                 text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    starts_on             date,
    currency              text NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    ownership_terms       text CHECK (char_length(ownership_terms) <= 20000),
    confidentiality_terms text CHECK (char_length(confidentiality_terms) <= 20000),
    payment_terms         text CHECK (char_length(payment_terms) <= 20000),
    total                 numeric(14, 2) NOT NULL DEFAULT 0 CHECK (total >= 0),
    seller                jsonb,
    buyer                 jsonb,
    status                text NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'CHANGES_REQUESTED', 'WITHDRAWN')),
    sent_at               timestamptz,
    sent_by               uuid REFERENCES brain.profiles (id),
    withdrawn_at          timestamptz,
    withdrawn_by          uuid REFERENCES brain.profiles (id),
    decided_by            uuid REFERENCES brain.profiles (id),
    decided_by_name       text CHECK (char_length(decided_by_name) <= 200),
    decided_at            timestamptz,
    decision_comment      text CHECK (char_length(btrim(decision_comment)) BETWEEN 1 AND 4000),
    created_by            uuid NOT NULL REFERENCES brain.profiles (id),
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now(),
    version               bigint NOT NULL DEFAULT 0,
    CONSTRAINT contracts_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT contracts_project_number_key UNIQUE (organization_id, project_id, number),
    CONSTRAINT contracts_sent_frozen CHECK (
        (status = 'DRAFT') = (number IS NULL) AND (status = 'DRAFT') = (seller IS NULL)
        AND (status = 'DRAFT') = (buyer IS NULL) AND (status = 'DRAFT') = (sent_at IS NULL)),
    CONSTRAINT contracts_decided CHECK ((status IN ('ACCEPTED', 'CHANGES_REQUESTED')) = (decided_at IS NOT NULL)),
    CONSTRAINT contracts_changes_comment CHECK (status <> 'CHANGES_REQUESTED' OR decision_comment IS NOT NULL),
    CONSTRAINT contracts_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT contracts_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT contracts_scope_version_fkey FOREIGN KEY (organization_id, scope_version_id)
        REFERENCES brain.scope_versions (organization_id, id),
    CONSTRAINT contracts_proposal_fkey FOREIGN KEY (organization_id, proposal_id)
        REFERENCES brain.proposals (organization_id, id)
);
CREATE INDEX contracts_project_idx ON brain.contracts (organization_id, project_id, created_at DESC);
CREATE INDEX contracts_client_idx ON brain.contracts (organization_id, client_id);
CREATE UNIQUE INDEX contracts_one_sent_key ON brain.contracts (organization_id, project_id) WHERE status = 'SENT';

CREATE TABLE brain.contract_milestones (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    contract_id     uuid NOT NULL,
    position        integer NOT NULL CHECK (position BETWEEN 1 AND 50),
    title           text NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 200),
    amount          numeric(14, 2) NOT NULL CHECK (amount > 0),
    due_on          date,
    due_note        text CHECK (char_length(btrim(due_note)) BETWEEN 1 AND 200),
    invoice_id      uuid,
    CONSTRAINT contract_milestones_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT contract_milestones_position_key UNIQUE (organization_id, contract_id, position),
    CONSTRAINT contract_milestones_contract_fkey FOREIGN KEY (organization_id, contract_id)
        REFERENCES brain.contracts (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT contract_milestones_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id)
);

-- Invoices and payments -----------------------------------------------------------------------------------------------

CREATE TABLE brain.invoices (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    project_id      uuid NOT NULL,
    contract_id     uuid,
    milestone_id    uuid,
    number          text CHECK (number ~ '^INV-[0-9]{4}-[0-9]{4}$'),
    currency        text NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    issue_date      date,
    due_date        date,
    notes           text CHECK (char_length(notes) <= 10000),
    tax_label       text CHECK (char_length(btrim(tax_label)) BETWEEN 1 AND 40),
    tax_percent     numeric(5, 2) CHECK (tax_percent BETWEEN 0 AND 100),
    subtotal        numeric(14, 2) NOT NULL DEFAULT 0 CHECK (subtotal >= 0),
    tax_amount      numeric(14, 2) NOT NULL DEFAULT 0 CHECK (tax_amount >= 0),
    total           numeric(14, 2) NOT NULL DEFAULT 0 CHECK (total >= 0),
    amount_paid     numeric(14, 2) NOT NULL DEFAULT 0 CHECK (amount_paid >= 0),
    seller          jsonb,
    buyer           jsonb,
    status          text NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SENT', 'PARTLY_PAID', 'PAID', 'CANCELLED')),
    sent_at         timestamptz,
    sent_by         uuid REFERENCES brain.profiles (id),
    cancelled_at    timestamptz,
    cancelled_by    uuid REFERENCES brain.profiles (id),
    cancel_reason   text CHECK (char_length(btrim(cancel_reason)) BETWEEN 1 AND 4000),
    created_by      uuid NOT NULL REFERENCES brain.profiles (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint NOT NULL DEFAULT 0,
    CONSTRAINT invoices_organization_id_id_key UNIQUE (organization_id, id),
    CONSTRAINT invoices_number_key UNIQUE (organization_id, number),
    CONSTRAINT invoices_numbered_when_sent CHECK (
        (status = 'DRAFT') = (number IS NULL) AND (status = 'DRAFT') = (issue_date IS NULL)
        AND (status = 'DRAFT') = (seller IS NULL) AND (status = 'DRAFT') = (buyer IS NULL)),
    CONSTRAINT invoices_cancelled CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)
        AND (cancelled_at IS NULL) = (cancel_reason IS NULL)),
    CONSTRAINT invoices_milestone_needs_contract CHECK (milestone_id IS NULL OR contract_id IS NOT NULL),
    CONSTRAINT invoices_tax_pair CHECK ((tax_label IS NULL) = (tax_percent IS NULL)),
    CONSTRAINT invoices_client_fkey FOREIGN KEY (organization_id, client_id)
        REFERENCES brain.clients (organization_id, id),
    CONSTRAINT invoices_project_fkey FOREIGN KEY (organization_id, project_id)
        REFERENCES brain.projects (organization_id, id),
    CONSTRAINT invoices_contract_fkey FOREIGN KEY (organization_id, contract_id)
        REFERENCES brain.contracts (organization_id, id),
    CONSTRAINT invoices_milestone_fkey FOREIGN KEY (organization_id, milestone_id)
        REFERENCES brain.contract_milestones (organization_id, id)
);
CREATE INDEX invoices_org_status_idx ON brain.invoices (organization_id, status, created_at DESC);
CREATE INDEX invoices_project_idx ON brain.invoices (organization_id, project_id);
CREATE UNIQUE INDEX invoices_one_live_per_milestone_key ON brain.invoices (organization_id, milestone_id)
    WHERE status <> 'CANCELLED' AND milestone_id IS NOT NULL;

ALTER TABLE brain.contract_milestones ADD CONSTRAINT contract_milestones_invoice_fkey
    FOREIGN KEY (organization_id, invoice_id) REFERENCES brain.invoices (organization_id, id) ON DELETE SET NULL (invoice_id);

CREATE TABLE brain.invoice_lines (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES brain.organizations (id),
    client_id       uuid NOT NULL,
    invoice_id      uuid NOT NULL,
    position        integer NOT NULL CHECK (position BETWEEN 1 AND 100),
    description     text NOT NULL CHECK (char_length(btrim(description)) BETWEEN 1 AND 500),
    quantity        numeric(10, 2) NOT NULL CHECK (quantity > 0),
    unit_price      numeric(14, 2) NOT NULL CHECK (unit_price >= 0),
    amount          numeric(14, 2) NOT NULL CHECK (amount >= 0),
    CONSTRAINT invoice_lines_position_key UNIQUE (organization_id, invoice_id, position),
    CONSTRAINT invoice_lines_invoice_fkey FOREIGN KEY (organization_id, invoice_id)
        REFERENCES brain.invoices (organization_id, id) ON DELETE CASCADE
);

-- Append-only for brain_app apart from the void columns. Gateway payments are never voided.
CREATE TABLE brain.payments (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES brain.organizations (id),
    client_id          uuid NOT NULL,
    invoice_id         uuid NOT NULL,
    amount             numeric(14, 2) NOT NULL CHECK (amount > 0),
    method             text NOT NULL CHECK (method IN ('BANK_TRANSFER', 'UPI', 'CASH', 'CHEQUE', 'OTHER', 'GATEWAY')),
    received_on        date NOT NULL,
    reference          text CHECK (char_length(reference) <= 100),
    note               text CHECK (char_length(note) <= 4000),
    recorded_by        uuid REFERENCES brain.profiles (id),
    gateway            text CHECK (gateway ~ '^[a-z]{1,20}$'),
    gateway_order_id   text CHECK (char_length(gateway_order_id) BETWEEN 1 AND 100),
    gateway_payment_id text CHECK (char_length(gateway_payment_id) BETWEEN 1 AND 100),
    voided_at          timestamptz,
    voided_by          uuid REFERENCES brain.profiles (id),
    void_reason        text CHECK (char_length(btrim(void_reason)) BETWEEN 1 AND 4000),
    created_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT payments_gateway_payment_key UNIQUE (gateway, gateway_payment_id),
    CONSTRAINT payments_gateway_shape CHECK (
        (method = 'GATEWAY') = (gateway_payment_id IS NOT NULL)
        AND (method = 'GATEWAY') = (gateway IS NOT NULL)
        AND (method = 'GATEWAY') = (gateway_order_id IS NOT NULL)
        AND (method = 'GATEWAY') = (recorded_by IS NULL)),
    CONSTRAINT payments_void_shape CHECK (
        (voided_at IS NULL) = (voided_by IS NULL) AND (voided_at IS NULL) = (void_reason IS NULL)
        AND (method <> 'GATEWAY' OR voided_at IS NULL)),
    CONSTRAINT payments_invoice_fkey FOREIGN KEY (organization_id, invoice_id)
        REFERENCES brain.invoices (organization_id, id)
);
CREATE INDEX payments_invoice_idx ON brain.payments (organization_id, invoice_id, created_at);

CREATE TABLE brain.payment_orders (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES brain.organizations (id),
    client_id        uuid NOT NULL,
    invoice_id       uuid NOT NULL,
    gateway          text NOT NULL CHECK (gateway ~ '^[a-z]{1,20}$'),
    gateway_order_id text NOT NULL CHECK (char_length(gateway_order_id) BETWEEN 1 AND 100),
    amount           numeric(14, 2) NOT NULL CHECK (amount > 0),
    currency         text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    status           text NOT NULL DEFAULT 'CREATED' CHECK (status IN ('CREATED', 'PAID', 'FAILED')),
    created_by       uuid NOT NULL REFERENCES brain.profiles (id),
    created_at       timestamptz NOT NULL DEFAULT now(),
    paid_at          timestamptz,
    CONSTRAINT payment_orders_gateway_order_key UNIQUE (gateway, gateway_order_id),
    CONSTRAINT payment_orders_invoice_fkey FOREIGN KEY (organization_id, invoice_id)
        REFERENCES brain.invoices (organization_id, id)
);
CREATE INDEX payment_orders_invoice_idx ON brain.payment_orders (organization_id, invoice_id);

-- Row-level security: the organization policy for team requests --------------------------------------------------------

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['billing_settings', 'document_counters', 'quotations', 'quotation_lines', 'proposals',
            'contracts', 'contract_milestones', 'invoices', 'invoice_lines', 'payments', 'payment_orders'] LOOP
        EXECUTE format('ALTER TABLE brain.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE brain.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %I ON brain.%I FOR ALL TO brain_app '
            || 'USING (organization_id = brain.current_org_id()) WITH CHECK (organization_id = brain.current_org_id())',
            t || '_tenant', t);
    END LOOP;
END
$$;

GRANT SELECT, INSERT, UPDATE ON brain.billing_settings, brain.document_counters TO brain_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON brain.quotations, brain.quotation_lines, brain.proposals, brain.contracts,
    brain.contract_milestones, brain.invoices, brain.invoice_lines TO brain_app;
GRANT SELECT, INSERT ON brain.payments TO brain_app;
GRANT UPDATE (voided_at, voided_by, void_reason) ON brain.payments TO brain_app;
GRANT SELECT ON brain.payment_orders TO brain_app;

-- Portal read policies for brain_app: only the current portal client's rows, only for linked projects, never drafts.
CREATE POLICY contracts_portal_select ON brain.contracts FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND status <> 'DRAFT'
        AND brain.portal_project_linked(client_id, project_id));
CREATE POLICY contract_milestones_portal_select ON brain.contract_milestones FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id()
        AND EXISTS (SELECT 1 FROM brain.contracts c WHERE c.id = contract_id));
CREATE POLICY invoices_portal_select ON brain.invoices FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND status <> 'DRAFT'
        AND brain.portal_project_linked(client_id, project_id));
CREATE POLICY invoice_lines_portal_select ON brain.invoice_lines FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id()
        AND EXISTS (SELECT 1 FROM brain.invoices i WHERE i.id = invoice_id));
CREATE POLICY payments_portal_select ON brain.payments FOR SELECT TO brain_app
    USING (client_id = brain.current_client_id() AND voided_at IS NULL
        AND EXISTS (SELECT 1 FROM brain.invoices i WHERE i.id = invoice_id));

-- Gateway context and brain_migrator policies -------------------------------------------------------------------------

CREATE FUNCTION brain.current_gateway_order_id() RETURNS text
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(current_setting('app.current_gateway_order_id', true), '') $$;
REVOKE ALL ON FUNCTION brain.current_gateway_order_id() FROM PUBLIC;

-- Portal functions: rows of the current portal client the signed-in user is a client user of.
CREATE POLICY contracts_portal_owner_select ON brain.contracts FOR SELECT TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY contracts_portal_owner_update ON brain.contracts FOR UPDATE TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY invoices_portal_owner_select ON brain.invoices FOR SELECT TO brain_migrator
    USING (client_id = brain.current_client_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));
CREATE POLICY payment_orders_portal_owner_insert ON brain.payment_orders FOR INSERT TO brain_migrator
    WITH CHECK (client_id = brain.current_client_id() AND created_by = brain.current_user_id()
        AND client_id IN (SELECT cu.client_id FROM brain.client_users cu WHERE cu.user_id = brain.current_user_id()));

-- Gateway payments: only the one payment order named by app.current_gateway_order_id, its invoice and payments.
CREATE POLICY payment_orders_gateway_select ON brain.payment_orders FOR SELECT TO brain_migrator
    USING (gateway_order_id = brain.current_gateway_order_id());
CREATE POLICY payment_orders_gateway_update ON brain.payment_orders FOR UPDATE TO brain_migrator
    USING (gateway_order_id = brain.current_gateway_order_id());
CREATE POLICY invoices_gateway_select ON brain.invoices FOR SELECT TO brain_migrator
    USING (id IN (SELECT o.invoice_id FROM brain.payment_orders o
        WHERE o.gateway_order_id = brain.current_gateway_order_id()));
CREATE POLICY invoices_gateway_update ON brain.invoices FOR UPDATE TO brain_migrator
    USING (id IN (SELECT o.invoice_id FROM brain.payment_orders o
        WHERE o.gateway_order_id = brain.current_gateway_order_id()));
CREATE POLICY payments_gateway_select ON brain.payments FOR SELECT TO brain_migrator
    USING (invoice_id IN (SELECT o.invoice_id FROM brain.payment_orders o
        WHERE o.gateway_order_id = brain.current_gateway_order_id()));
CREATE POLICY payments_gateway_insert ON brain.payments FOR INSERT TO brain_migrator
    WITH CHECK (method = 'GATEWAY' AND gateway_order_id = brain.current_gateway_order_id()
        AND invoice_id IN (SELECT o.invoice_id FROM brain.payment_orders o
            WHERE o.gateway_order_id = brain.current_gateway_order_id()));
CREATE POLICY audit_events_gateway_insert ON brain.audit_events FOR INSERT TO brain_migrator
    WITH CHECK (metadata ->> 'source' = 'GATEWAY' AND actor_id IN (SELECT o.created_by FROM brain.payment_orders o
        WHERE o.gateway_order_id = brain.current_gateway_order_id()));

-- Records a client's contract decision. Returns OK, NOT_FOUND, or STALE when the contract is no longer the sent one
-- or is not the number the contact saw.
CREATE FUNCTION brain.portal_decide_contract(p_contract uuid, p_number integer, p_accept boolean, p_comment text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    v record;
BEGIN
    SELECT c.* INTO v FROM brain.contracts c
    WHERE c.id = p_contract AND c.client_id = brain.current_client_id() AND c.status <> 'DRAFT'
    FOR UPDATE;
    IF v.id IS NULL OR NOT brain.portal_project_linked(v.client_id, v.project_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF v.status <> 'SENT' OR v.number <> p_number THEN
        RETURN 'STALE';
    END IF;
    UPDATE brain.contracts
    SET status = CASE WHEN p_accept THEN 'ACCEPTED' ELSE 'CHANGES_REQUESTED' END,
        decided_by = brain.current_user_id(), decided_by_name = brain.portal_contact_name(v.client_id),
        decided_at = now(), decision_comment = NULLIF(btrim(p_comment), ''), version = version + 1
    WHERE id = v.id;
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), v.organization_id, brain.current_user_id(),
        CASE WHEN p_accept THEN 'CONTRACT_ACCEPTED' ELSE 'CONTRACT_CHANGES_REQUESTED' END, 'CONTRACT', v.id,
        jsonb_build_object('source', 'PORTAL', 'projectId', v.project_id, 'number', v.number));
    RETURN 'OK';
END
$$;

-- Records a payment order for the exact amount due on an open invoice of the current portal client. Returns the order
-- id, else null.
CREATE FUNCTION brain.portal_create_payment_order(p_invoice uuid, p_gateway text, p_gateway_order_id text,
        p_amount numeric) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    inv record;
    order_id uuid := gen_random_uuid();
BEGIN
    SELECT i.* INTO inv FROM brain.invoices i
    WHERE i.id = p_invoice AND i.client_id = brain.current_client_id();
    IF inv.id IS NULL OR NOT brain.portal_project_linked(inv.client_id, inv.project_id)
            OR inv.status NOT IN ('SENT', 'PARTLY_PAID') OR p_amount IS NULL OR p_amount <> inv.total - inv.amount_paid THEN
        RETURN NULL;
    END IF;
    INSERT INTO brain.payment_orders (id, organization_id, client_id, invoice_id, gateway, gateway_order_id, amount,
        currency, created_by)
    VALUES (order_id, inv.organization_id, inv.client_id, inv.id, p_gateway, p_gateway_order_id, p_amount, inv.currency,
        brain.current_user_id());
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), inv.organization_id, brain.current_user_id(), 'PAYMENT_ORDER_CREATED', 'INVOICE', inv.id,
        jsonb_build_object('source', 'PORTAL', 'amount', p_amount, 'currency', inv.currency));
    RETURN order_id;
END
$$;

-- Records a verified gateway payment for the order named by app.current_gateway_order_id. Used by the portal confirm
-- step and the webhook. Returns OK, NOT_FOUND, DUPLICATE or AMOUNT_MISMATCH. A null amount (the checkout confirm step,
-- whose signature already ties the payment to this order) means the order amount. Records even on a paid invoice, because
-- the money did move.
CREATE FUNCTION brain.record_gateway_payment(p_gateway text, p_gateway_payment_id text, p_amount numeric) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    o record;
    inv record;
    payment_id uuid;
    paid numeric(14, 2);
BEGIN
    SELECT po.* INTO o FROM brain.payment_orders po
    WHERE po.gateway = p_gateway AND po.gateway_order_id = brain.current_gateway_order_id()
    FOR UPDATE;
    IF o.id IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF EXISTS (SELECT 1 FROM brain.payments p WHERE p.gateway = p_gateway AND p.gateway_payment_id = p_gateway_payment_id) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_amount IS NOT NULL AND p_amount <> o.amount THEN
        RETURN 'AMOUNT_MISMATCH';
    END IF;
    SELECT i.* INTO inv FROM brain.invoices i WHERE i.id = o.invoice_id FOR UPDATE;
    INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, method, received_on, gateway,
        gateway_order_id, gateway_payment_id)
    VALUES (gen_random_uuid(), o.organization_id, o.client_id, o.invoice_id, o.amount, 'GATEWAY',
        (now() AT TIME ZONE 'Asia/Kolkata')::date, p_gateway, o.gateway_order_id, p_gateway_payment_id)
    ON CONFLICT (gateway, gateway_payment_id) DO NOTHING
    RETURNING id INTO payment_id;
    IF payment_id IS NULL THEN
        RETURN 'DUPLICATE';
    END IF;
    paid := inv.amount_paid + o.amount;
    UPDATE brain.invoices
    SET amount_paid = paid,
        status = CASE WHEN status = 'CANCELLED' THEN status WHEN paid >= total THEN 'PAID' ELSE 'PARTLY_PAID' END,
        updated_at = now(), version = version + 1
    WHERE id = inv.id;
    UPDATE brain.payment_orders SET status = 'PAID', paid_at = now() WHERE id = o.id;
    INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id, metadata)
    VALUES (gen_random_uuid(), o.organization_id, o.created_by, 'GATEWAY_PAYMENT_RECORDED', 'INVOICE', o.invoice_id,
        jsonb_build_object('source', 'GATEWAY', 'amount', o.amount, 'currency', o.currency));
    RETURN 'OK';
END
$$;

REVOKE ALL ON FUNCTION brain.portal_decide_contract(uuid, integer, boolean, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.portal_create_payment_order(uuid, text, text, numeric) FROM PUBLIC;
REVOKE ALL ON FUNCTION brain.record_gateway_payment(text, text, numeric) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION brain.portal_decide_contract(uuid, integer, boolean, text) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.portal_create_payment_order(uuid, text, text, numeric) TO brain_app;
GRANT EXECUTE ON FUNCTION brain.record_gateway_payment(text, text, numeric) TO brain_app;
