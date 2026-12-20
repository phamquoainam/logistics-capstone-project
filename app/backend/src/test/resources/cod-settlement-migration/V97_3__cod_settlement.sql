-- DEC-19, combined TEST classpath only (requires V97.2). The owner verifies
-- signed Finance access, control versions and charge evidence through commit.
CREATE TABLE finance.cod_settlement (
    settlement_id uuid PRIMARY KEY,
    period_id uuid NOT NULL REFERENCES finance.cod_reconciliation_period,
    organization_id uuid NOT NULL,
    merchant_control_id uuid NOT NULL REFERENCES finance.cod_control_revision,
    policy_version text NOT NULL CHECK (policy_version='DEC-19'),
    currency text NOT NULL CHECK (currency='VND'),
    environment text NOT NULL CHECK (environment='TEST'),
    source_digest bytea NOT NULL CHECK (octet_length(source_digest)=32),
    item_count integer NOT NULL CHECK (item_count>0),
    deduction_count integer NOT NULL CHECK (deduction_count>=0),
    gross_vnd bigint NOT NULL CHECK (gross_vnd>0),
    deductions_vnd bigint NOT NULL CHECK (deductions_vnd BETWEEN 0 AND gross_vnd),
    net_vnd bigint GENERATED ALWAYS AS (gross_vnd-deductions_vnd) STORED,
    prepared_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (settlement_id,period_id),
    UNIQUE (organization_id,period_id,source_digest)
);
CREATE INDEX settlement_history ON finance.cod_settlement(organization_id,prepared_at DESC,settlement_id);

CREATE TABLE finance.cod_settlement_item (
    settlement_id uuid NOT NULL,
    period_id uuid NOT NULL,
    obligation_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    control_id uuid NOT NULL REFERENCES finance.cod_control_revision,
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    included boolean NOT NULL,
    PRIMARY KEY (settlement_id,obligation_id),
    FOREIGN KEY (settlement_id,period_id) REFERENCES finance.cod_settlement(settlement_id,period_id),
    FOREIGN KEY (period_id,obligation_id) REFERENCES finance.cod_reconciliation_line(period_id,obligation_id)
);

-- Held amounts are reviewed evidence only. Never mark them as allocated.
CREATE UNIQUE INDEX settlement_obligation_once ON finance.cod_settlement_item(obligation_id) WHERE included;
CREATE UNIQUE INDEX settlement_shipment_once ON finance.cod_settlement_item(shipment_id) WHERE included;

CREATE TABLE finance.cod_settlement_deduction (
    settlement_id uuid NOT NULL REFERENCES finance.cod_settlement,
    charge_id uuid NOT NULL,
    evidence_id uuid NOT NULL UNIQUE,
    evidence_version bigint NOT NULL CHECK (evidence_version>0),
    charge_vnd bigint NOT NULL CHECK (charge_vnd>0),
    paid_vnd bigint NOT NULL CHECK (paid_vnd BETWEEN 0 AND charge_vnd),
    deducted_vnd bigint NOT NULL CHECK (deducted_vnd BETWEEN 0 AND charge_vnd-paid_vnd),
    approved_vnd bigint NOT NULL CHECK (approved_vnd BETWEEN 1 AND charge_vnd-paid_vnd-deducted_vnd),
    PRIMARY KEY (settlement_id,charge_id),
    UNIQUE (charge_id,deducted_vnd)
);

-- Revision 1 explicitly establishes the journal. A missing journal is never an unattempted payment.
CREATE TABLE finance.cod_settlement_event (
    id uuid PRIMARY KEY,
    settlement_id uuid NOT NULL REFERENCES finance.cod_settlement,
    revision bigint NOT NULL,
    kind text NOT NULL,
    actor_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    original_key uuid NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    previous_id uuid,
    result_receipt_id uuid UNIQUE,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (settlement_id,revision),
    UNIQUE (settlement_id,id),
    FOREIGN KEY (settlement_id,previous_id) REFERENCES finance.cod_settlement_event(settlement_id,id),
    CHECK ((revision=1)=(previous_id IS NULL)),
    CHECK ((revision=4)=(result_receipt_id IS NOT NULL)),
    CHECK ((revision=1 AND kind='PREPARED') OR (revision=2 AND kind='APPROVED')
        OR (revision=3 AND kind='PAYOUT_REQUESTED') OR (revision=4 AND kind IN ('FAILED','SUCCEEDED')))
);
CREATE UNIQUE INDEX settlement_command_once ON finance.cod_settlement_event(actor_id,original_key)
    WHERE revision<4;

CREATE FUNCTION finance.guard_cod_settlement() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    org uuid;
    fresh boolean;
    batch finance.cod_settlement%ROWTYPE;
    prior finance.cod_settlement_event%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'SETTLEMENT_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'SETTLEMENT_ID_INVALID' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_settlement' THEN
        org:=NEW.organization_id;
    ELSE
        SELECT organization_id INTO org FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    END IF;
    IF org IS NULL THEN
        RAISE EXCEPTION 'SETTLEMENT_SCOPE_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||org,0));
    IF TG_TABLE_NAME='cod_settlement' THEN
        NEW.prepared_at:=clock_timestamp();
        IF NOT EXISTS (SELECT FROM finance.cod_reconciliation_period p
                       WHERE p.id=NEW.period_id AND p.organization_id=org AND p.policy_version='DEC-19'
                         AND p.revision=1 AND p.matched_vnd>=NEW.gross_vnd AND p.closed_at<=NEW.prepared_at
                         AND p.xmin<>pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'SETTLEMENT_PERIOD_INVALID' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;

    SELECT * INTO STRICT batch FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    SELECT xmin=pg_current_xact_id()::xid INTO fresh FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    IF TG_TABLE_NAME='cod_settlement_event' THEN
        NEW.recorded_at:=clock_timestamp();
        IF fresh IS DISTINCT FROM (NEW.revision=1)
           OR (NEW.revision=1 AND NEW.content_digest IS DISTINCT FROM batch.source_digest) THEN
            RAISE EXCEPTION 'SETTLEMENT_REVISION_INVALID' USING ERRCODE='23514';
        END IF;
        IF NEW.revision>1 THEN
            SELECT * INTO prior FROM finance.cod_settlement_event
             WHERE settlement_id=batch.settlement_id ORDER BY revision DESC LIMIT 1;
            IF NOT FOUND OR NEW.revision<>prior.revision+1 OR NEW.previous_id IS DISTINCT FROM prior.id
                OR NEW.recorded_at<prior.recorded_at
                OR (NEW.revision=3 AND (batch.net_vnd<=0 OR NEW.actor_id=prior.actor_id))
                OR (NEW.revision=4 AND (NEW.actor_id<>prior.actor_id OR NEW.original_key<>prior.original_key
                                        OR NEW.content_digest<>prior.content_digest)) THEN
                RAISE EXCEPTION 'SETTLEMENT_EVENT_INVALID' USING ERRCODE='23514';
            END IF;
        END IF;
        RETURN NEW;
    END IF;
    IF NOT fresh THEN
        RAISE EXCEPTION 'SETTLEMENT_FROZEN' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_settlement_item' THEN
        IF NOT EXISTS (SELECT FROM finance.cod_reconciliation_line l WHERE l.period_id=batch.period_id
                       AND l.obligation_id=NEW.obligation_id AND l.shipment_id=NEW.shipment_id
                       AND l.outcome='MATCHED' AND l.accepted_vnd=NEW.amount_vnd
                       AND l.expected_vnd=NEW.amount_vnd AND l.collected_vnd=NEW.amount_vnd) THEN
            RAISE EXCEPTION 'SETTLEMENT_LINE_INVALID' USING ERRCODE='23514';
        END IF;
    ELSIF TG_TABLE_NAME='cod_settlement_deduction' THEN
        IF EXISTS (SELECT FROM finance.cod_settlement_deduction d
                    JOIN finance.cod_settlement s USING(settlement_id)
                   WHERE d.charge_id=NEW.charge_id AND (s.organization_id<>org OR d.charge_vnd<>NEW.charge_vnd
                       OR d.deducted_vnd+d.approved_vnd>NEW.deducted_vnd)) THEN
            RAISE EXCEPTION 'SETTLEMENT_DEDUCTION_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- At commit the immutable batch must contain exactly the still-clear matched set.
-- Validate each current revision, including held rows that must stay out of this batch.
CREATE FUNCTION finance.check_cod_settlement() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM finance.cod_settlement_event e
                    WHERE e.settlement_id=NEW.settlement_id AND e.revision=1)
       OR (SELECT count(*) FROM finance.cod_settlement_item WHERE settlement_id=NEW.settlement_id AND included)<>NEW.item_count
       OR (SELECT sum(amount_vnd) FROM finance.cod_settlement_item WHERE settlement_id=NEW.settlement_id AND included)
            IS DISTINCT FROM NEW.gross_vnd
       OR (SELECT count(*) FROM finance.cod_settlement_deduction WHERE settlement_id=NEW.settlement_id)<>NEW.deduction_count
       OR (SELECT coalesce(sum(approved_vnd),0) FROM finance.cod_settlement_deduction WHERE settlement_id=NEW.settlement_id)
            <>NEW.deductions_vnd THEN
        RAISE EXCEPTION 'SETTLEMENT_INCOMPLETE' USING ERRCODE='23514';
    END IF;
    IF EXISTS (
        WITH scopes AS (
            SELECT NULL::uuid AS obligation_id
            UNION ALL SELECT obligation_id FROM finance.cod_reconciliation_line
                       WHERE period_id=NEW.period_id AND outcome='MATCHED'
        )
        SELECT FROM scopes s
        LEFT JOIN LATERAL (
            SELECT x.*,x.xmin AS control_xid FROM finance.cod_control_revision x
             WHERE x.organization_id=NEW.organization_id AND x.obligation_id IS NOT DISTINCT FROM s.obligation_id
             ORDER BY revision DESC LIMIT 1
        ) c ON true
        LEFT JOIN finance.cod_settlement_item i ON i.settlement_id=NEW.settlement_id AND i.obligation_id=s.obligation_id
        WHERE c.id IS NULL OR c.control_xid=pg_current_xact_id()::xid
           OR c.recorded_at>clock_timestamp() OR c.valid_until<=clock_timestamp()
           OR CASE WHEN s.obligation_id IS NULL THEN
                   c.id<>NEW.merchant_control_id OR c.disputed OR c.held OR c.restricted
              ELSE i.control_id IS DISTINCT FROM c.id OR i.included IS DISTINCT FROM
                   (NOT c.disputed AND NOT c.held AND NOT c.restricted) END
    ) THEN
        RAISE EXCEPTION 'SETTLEMENT_CONTROL_CHANGED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END;
$$;
REVOKE ALL ON FUNCTION finance.guard_cod_settlement(),finance.check_cod_settlement()
    FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER settlement_complete AFTER INSERT ON finance.cod_settlement
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_settlement();
CREATE TRIGGER cod_settlement_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_truncate BEFORE TRUNCATE ON finance.cod_settlement
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_item_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_item_truncate BEFORE TRUNCATE ON finance.cod_settlement_item
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_deduction_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_deduction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_deduction_truncate BEFORE TRUNCATE ON finance.cod_settlement_deduction
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_event_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_event
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_event_truncate BEFORE TRUNCATE ON finance.cod_settlement_event
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
REVOKE ALL ON finance.cod_settlement,finance.cod_settlement_item,finance.cod_settlement_deduction,
    finance.cod_settlement_event FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_settlement,finance.cod_settlement_item,finance.cod_settlement_deduction,
    finance.cod_settlement_event TO "${runtimeRole}";
