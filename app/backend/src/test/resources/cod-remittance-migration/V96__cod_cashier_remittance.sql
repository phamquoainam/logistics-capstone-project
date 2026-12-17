-- FIN03-PG-ISOLATED-1. Test-only location. Requires the V91 collection contract.
-- Monetary values are integer VND. Only the owning transaction may supply proofs.
CREATE TABLE finance.cod_cashier_shift_revision (
    shift_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision > 0),
    environment text NOT NULL CHECK (environment IN ('LOCAL','TEST')),
    station_id uuid NOT NULL,
    cashier_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version > 0),
    starts_at timestamptz NOT NULL CHECK (isfinite(starts_at)),
    ends_at timestamptz NOT NULL CHECK (isfinite(ends_at) AND ends_at > starts_at),
    closed boolean NOT NULL,
    actor_id uuid NOT NULL,
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    item_count integer,
    pending_count integer,
    discrepancy_count integer,
    due_vnd bigint,
    declared_vnd bigint,
    counted_vnd bigint,
    accepted_vnd bigint,
    PRIMARY KEY (shift_id, revision),
    UNIQUE (environment, actor_id, original_key),
    CHECK (CASE WHEN closed THEN
        num_nonnulls(item_count,pending_count,discrepancy_count,due_vnd,declared_vnd,counted_vnd,accepted_vnd)=7
        AND item_count>=0 AND pending_count BETWEEN 0 AND item_count
        AND discrepancy_count BETWEEN 0 AND item_count-pending_count
        AND due_vnd>=0 AND declared_vnd>=0 AND counted_vnd>=0
        AND accepted_vnd BETWEEN 0 AND least(due_vnd,counted_vnd)
        ELSE num_nonnulls(item_count,pending_count,discrepancy_count,due_vnd,declared_vnd,counted_vnd,accepted_vnd)=0 END)
);
CREATE INDEX cod_cashier_active ON finance.cod_cashier_shift_revision
    (environment,cashier_id,starts_at,ends_at) WHERE NOT closed;
CREATE INDEX cod_shift_assignment ON finance.cod_cashier_shift_revision(assignment_id,assignment_version);
CREATE INDEX cod_station_shift ON finance.cod_cashier_shift_revision(environment,station_id,starts_at);

CREATE TABLE finance.cod_remittance_request (
    id uuid PRIMARY KEY,
    shift_id uuid NOT NULL,
    shift_version bigint NOT NULL,
    environment text NOT NULL,
    courier_id uuid NOT NULL,
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    item_count integer NOT NULL CHECK (item_count>0),
    FOREIGN KEY (shift_id,shift_version) REFERENCES finance.cod_cashier_shift_revision,
    UNIQUE (environment,courier_id,original_key)
);
CREATE INDEX cod_shift_requests ON finance.cod_remittance_request(shift_id,shift_version,id);
CREATE INDEX cod_courier_requests ON finance.cod_remittance_request(environment,courier_id,recorded_at,id);

CREATE TABLE finance.cod_remittance_item (
    request_id uuid NOT NULL REFERENCES finance.cod_remittance_request,
    collection_id uuid NOT NULL REFERENCES finance.cod_collection(id),
    delivery_assignment_version bigint NOT NULL CHECK (delivery_assignment_version>0),
    due_vnd bigint NOT NULL CHECK (due_vnd>0),
    declared_vnd bigint NOT NULL CHECK (declared_vnd>=0),
    previous_request_id uuid,
    handover_proof_id uuid,
    PRIMARY KEY (request_id,collection_id),
    FOREIGN KEY (previous_request_id,collection_id) REFERENCES finance.cod_remittance_item,
    CHECK ((previous_request_id IS NULL)=(handover_proof_id IS NULL)),
    CHECK (previous_request_id IS NULL OR previous_request_id<>request_id),
    UNIQUE NULLS NOT DISTINCT (collection_id,previous_request_id)
);

CREATE TABLE finance.cod_count_receipt (
    id uuid PRIMARY KEY,
    request_id uuid NOT NULL UNIQUE REFERENCES finance.cod_remittance_request,
    environment text NOT NULL,
    cashier_id uuid NOT NULL,
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    policy_version text NOT NULL CHECK (policy_version='SIMULATED_VND_1'),
    UNIQUE (environment,cashier_id,original_key)
);

CREATE TABLE finance.cod_count_item (
    request_id uuid NOT NULL REFERENCES finance.cod_count_receipt(request_id),
    collection_id uuid NOT NULL,
    -- Fixed order in SIMULATED_VND_1, units first. An explicit zero count is ten zeros.
    quantities bigint[] NOT NULL,
    counted_vnd bigint NOT NULL CHECK (counted_vnd>=0),
    accepted_vnd bigint NOT NULL CHECK (accepted_vnd BETWEEN 0 AND counted_vnd),
    outstanding_vnd bigint NOT NULL CHECK (outstanding_vnd>=0),
    excess_vnd bigint GENERATED ALWAYS AS (counted_vnd-accepted_vnd) STORED,
    discrepancy_id uuid UNIQUE,
    PRIMARY KEY (request_id,collection_id),
    FOREIGN KEY (request_id,collection_id) REFERENCES finance.cod_remittance_item,
    CHECK (array_ndims(quantities)=1 AND array_lower(quantities,1)=1 AND cardinality(quantities)=10
           AND array_position(quantities,NULL) IS NULL AND 0<=ALL(quantities) AND quantities[1]<1000),
    CHECK (counted_vnd=quantities[1]::numeric+1000::numeric*quantities[2]+2000::numeric*quantities[3]
         +5000::numeric*quantities[4]+10000::numeric*quantities[5]+20000::numeric*quantities[6]
         +50000::numeric*quantities[7]+100000::numeric*quantities[8]+200000::numeric*quantities[9]
         +500000::numeric*quantities[10])
);

CREATE TABLE finance.cod_shift_close_item (
    shift_id uuid NOT NULL,
    close_version bigint NOT NULL,
    request_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    holder text NOT NULL CHECK (holder IN ('COURIER','CASHIER','UNKNOWN')),
    holder_proof_id uuid,
    count_receipt_id uuid REFERENCES finance.cod_count_receipt,
    PRIMARY KEY (shift_id,collection_id),
    FOREIGN KEY (shift_id,close_version) REFERENCES finance.cod_cashier_shift_revision,
    FOREIGN KEY (request_id,collection_id) REFERENCES finance.cod_remittance_item,
    CHECK ((holder='UNKNOWN')=(holder_proof_id IS NULL)),
    CHECK (count_receipt_id IS NULL OR holder='CASHIER')
);
CREATE INDEX cod_close_request ON finance.cod_shift_close_item(request_id,collection_id);

-- Serialize all writers on a shift, and lock the collection when adding a new claim.
-- A close can follow expiry. A count or submission cannot.
CREATE FUNCTION finance.guard_remittance_write() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    sid uuid; rid uuid; stamp timestamptz; tx xid := pg_current_xact_id()::xid;
    current_shift finance.cod_cashier_shift_revision%ROWTYPE;
    req finance.cod_remittance_request%ROWTYPE;
    item finance.cod_remittance_item%ROWTYPE;
    receipt finance.cod_count_receipt%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'REMITTANCE_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'REMITTANCE_ID_INVALID' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME IN ('cod_cashier_shift_revision','cod_remittance_request') THEN
        sid:=NEW.shift_id;
    ELSE
        rid:=NEW.request_id;
        SELECT * INTO STRICT req FROM finance.cod_remittance_request WHERE id=rid;
        sid:=req.shift_id;
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/shift/'||sid,0));
    SELECT * INTO current_shift FROM finance.cod_cashier_shift_revision
        WHERE shift_id=sid ORDER BY revision DESC LIMIT 1;
    IF TG_TABLE_NAME='cod_cashier_shift_revision' THEN
        IF NEW.revision<>coalesce(current_shift.revision,0)+1 OR current_shift.closed IS TRUE THEN
            RAISE EXCEPTION 'SHIFT_STALE' USING ERRCODE='23514';
        END IF;
        IF current_shift.revision IS NOT NULL AND (NEW.environment,NEW.station_id,NEW.starts_at,NEW.ends_at)
            IS DISTINCT FROM (current_shift.environment,current_shift.station_id,current_shift.starts_at,current_shift.ends_at) THEN
            RAISE EXCEPTION 'SHIFT_BINDING_INVALID' USING ERRCODE='23514';
        END IF;
        IF NEW.closed THEN
            stamp:=clock_timestamp();
            IF current_shift.revision IS NULL OR NEW.actor_id<>NEW.cashier_id
               OR stamp<current_shift.starts_at OR stamp>=current_shift.ends_at
               OR (NEW.cashier_id,NEW.assignment_id,NEW.assignment_version) IS DISTINCT FROM
                  (current_shift.cashier_id,current_shift.assignment_id,current_shift.assignment_version) THEN
                RAISE EXCEPTION 'SHIFT_CLOSE_INVALID' USING ERRCODE='23514';
            END IF;
        ELSE
            PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/cashier/'||NEW.cashier_id,0));
            PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/assignment/'||NEW.assignment_id,0));
            IF NEW.ends_at<=clock_timestamp()
               OR EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision s
                           WHERE s.assignment_id=NEW.assignment_id AND s.shift_id<>sid)
               OR (current_shift.revision IS NOT NULL AND
                     (NEW.assignment_version<=current_shift.assignment_version OR EXISTS (
                        SELECT 1 FROM finance.cod_remittance_request r
                        WHERE r.shift_id=sid AND NOT EXISTS (
                            SELECT 1 FROM finance.cod_count_receipt c WHERE c.request_id=r.id))))
               OR EXISTS (
                    SELECT 1 FROM finance.cod_cashier_shift_revision s
                    WHERE s.environment=NEW.environment AND s.cashier_id=NEW.cashier_id
                      AND s.shift_id<>sid AND NOT s.closed AND s.starts_at<NEW.ends_at AND NEW.starts_at<s.ends_at
                      AND NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision n
                                      WHERE n.shift_id=s.shift_id AND n.revision>s.revision)) THEN
                RAISE EXCEPTION 'SHIFT_ASSIGNMENT_CONFLICT' USING ERRCODE='23514';
            END IF;
        END IF;
        NEW.recorded_at:=clock_timestamp();
        RETURN NEW;
    END IF;

    IF TG_TABLE_NAME='cod_shift_close_item' THEN
        IF NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision s
                       WHERE s.shift_id=sid AND s.revision=NEW.close_version AND s.closed AND s.xmin=tx)
           OR NEW.shift_id<>sid
           OR NEW.count_receipt_id IS DISTINCT FROM (SELECT id FROM finance.cod_count_receipt WHERE request_id=rid) THEN
            RAISE EXCEPTION 'SHIFT_CLOSE_LINE_INVALID' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_TABLE_NAME='cod_remittance_item' THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/collection/'||NEW.collection_id,0));
    END IF;
    stamp:=clock_timestamp();
    IF current_shift.revision IS NULL OR current_shift.closed
       OR stamp<current_shift.starts_at OR stamp>=current_shift.ends_at THEN
        RAISE EXCEPTION 'SHIFT_NOT_CURRENT' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_remittance_request' THEN
        IF NEW.shift_version<>current_shift.revision OR NEW.environment<>current_shift.environment
           OR NEW.courier_id=current_shift.cashier_id THEN
            RAISE EXCEPTION 'REMITTANCE_SCOPE_INVALID' USING ERRCODE='23514';
        END IF;
        NEW.recorded_at:=stamp;
        RETURN NEW;
    END IF;
    IF req.shift_version<>current_shift.revision THEN
        RAISE EXCEPTION 'SHIFT_STALE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_remittance_item' THEN
        IF NOT EXISTS (SELECT 1 FROM finance.cod_remittance_request r WHERE r.id=rid AND r.xmin=tx)
           OR NOT EXISTS (SELECT 1 FROM finance.cod_collection c
                 WHERE c.id=NEW.collection_id AND c.courier_id=req.courier_id AND c.environment=req.environment
                   AND c.received_vnd=NEW.due_vnd AND c.collected_at<=req.recorded_at AND c.cash_confirmed
                   AND c.method='SIMULATED_CASH')
           OR (NEW.previous_request_id IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM finance.cod_shift_close_item x
                JOIN finance.cod_remittance_item i USING(request_id,collection_id)
                WHERE x.request_id=NEW.previous_request_id AND x.collection_id=NEW.collection_id
                  AND x.shift_id<>sid AND x.count_receipt_id IS NULL AND x.holder='COURIER'
                  AND i.delivery_assignment_version=NEW.delivery_assignment_version)) THEN
            RAISE EXCEPTION 'REMITTANCE_COLLECTION_INVALID' USING ERRCODE='23514';
        END IF;
    ELSIF TG_TABLE_NAME='cod_count_receipt' THEN
        IF NEW.cashier_id<>current_shift.cashier_id OR NEW.environment<>req.environment
           OR NEW.cashier_id=req.courier_id THEN
            RAISE EXCEPTION 'COUNT_SCOPE_INVALID' USING ERRCODE='23514';
        END IF;
        NEW.recorded_at:=stamp;
    ELSIF TG_TABLE_NAME='cod_count_item' THEN
        SELECT * INTO STRICT receipt FROM finance.cod_count_receipt r WHERE r.request_id=rid AND r.xmin=tx;
        SELECT * INTO STRICT item FROM finance.cod_remittance_item i WHERE i.request_id=rid AND i.collection_id=NEW.collection_id;
        IF NEW.accepted_vnd>item.due_vnd OR NEW.outstanding_vnd<>item.due_vnd-NEW.accepted_vnd
           OR (NEW.discrepancy_id IS NULL) IS DISTINCT FROM
              (item.declared_vnd=NEW.counted_vnd AND NEW.counted_vnd=item.due_vnd AND NEW.accepted_vnd=item.due_vnd) THEN
            RAISE EXCEPTION 'COUNT_AMOUNT_INVALID' USING ERRCODE='23514';
        END IF;
    ELSE
        RAISE EXCEPTION 'REMITTANCE_OPERATION_INVALID' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

-- Deferred checks bind each immutable header to its complete set at commit.
CREATE FUNCTION finance.check_remittance_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE req finance.cod_remittance_request%ROWTYPE; actual record;
BEGIN
    IF TG_TABLE_NAME='cod_cashier_shift_revision' THEN
        IF NOT NEW.closed THEN RETURN NULL; END IF;
        IF clock_timestamp()<NEW.starts_at OR clock_timestamp()>=NEW.ends_at THEN
            RAISE EXCEPTION 'SHIFT_NOT_CURRENT' USING ERRCODE='23514';
        END IF;
        SELECT count(*) AS items, count(*) FILTER (WHERE c.request_id IS NULL) AS pending,
               count(c.discrepancy_id) AS problems, coalesce(sum(i.due_vnd),0) AS due,
               coalesce(sum(i.declared_vnd),0) AS declared, coalesce(sum(c.counted_vnd),0) AS counted,
               coalesce(sum(c.accepted_vnd),0) AS accepted
          INTO actual FROM finance.cod_remittance_request r
          JOIN finance.cod_remittance_item i ON i.request_id=r.id
          LEFT JOIN finance.cod_count_item c USING (request_id,collection_id)
         WHERE r.shift_id=NEW.shift_id;
        IF NEW.item_count<>actual.items OR NEW.pending_count<>actual.pending
           OR NEW.discrepancy_count<>actual.problems OR NEW.due_vnd<>actual.due
           OR NEW.declared_vnd<>actual.declared OR NEW.counted_vnd<>actual.counted
           OR NEW.accepted_vnd<>actual.accepted OR actual.items<>(
                SELECT count(*) FROM finance.cod_shift_close_item WHERE shift_id=NEW.shift_id) THEN
            RAISE EXCEPTION 'SHIFT_SNAPSHOT_INCOMPLETE' USING ERRCODE='23514';
        END IF;
        RETURN NULL;
    END IF;
    IF TG_TABLE_NAME='cod_remittance_request' THEN
        req:=NEW;
        IF req.item_count<>(SELECT count(*) FROM finance.cod_remittance_item WHERE request_id=req.id) THEN
            RAISE EXCEPTION 'REMITTANCE_INCOMPLETE' USING ERRCODE='23514';
        END IF;
    ELSE
        SELECT * INTO STRICT req FROM finance.cod_remittance_request WHERE id=NEW.request_id;
        IF req.item_count<>(SELECT count(*) FROM finance.cod_count_item WHERE request_id=req.id) THEN
            RAISE EXCEPTION 'COUNT_INCOMPLETE' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision s
          WHERE s.shift_id=req.shift_id AND s.revision=req.shift_version AND NOT s.closed
            AND clock_timestamp()>=s.starts_at AND clock_timestamp()<s.ends_at
            AND NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision n
                WHERE n.shift_id=s.shift_id AND n.revision>s.revision)) THEN
        RAISE EXCEPTION 'SHIFT_STALE' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;

REVOKE ALL ON FUNCTION finance.guard_remittance_write(),finance.check_remittance_commit()
    FROM PUBLIC,"${runtimeRole}";

CREATE TRIGGER cod_cashier_shift_revision_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_cashier_shift_revision
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_cashier_shift_revision_truncate BEFORE TRUNCATE ON finance.cod_cashier_shift_revision
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();
CREATE CONSTRAINT TRIGGER cod_cashier_shift_revision_complete AFTER INSERT ON finance.cod_cashier_shift_revision
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_remittance_commit();
CREATE TRIGGER cod_remittance_request_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_remittance_request
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_remittance_request_truncate BEFORE TRUNCATE ON finance.cod_remittance_request
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();
CREATE CONSTRAINT TRIGGER cod_remittance_request_complete AFTER INSERT ON finance.cod_remittance_request
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_remittance_commit();
CREATE TRIGGER cod_remittance_item_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_remittance_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_remittance_item_truncate BEFORE TRUNCATE ON finance.cod_remittance_item
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_count_receipt_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_count_receipt
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_count_receipt_truncate BEFORE TRUNCATE ON finance.cod_count_receipt
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();
CREATE CONSTRAINT TRIGGER cod_count_receipt_complete AFTER INSERT ON finance.cod_count_receipt
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_remittance_commit();
CREATE TRIGGER cod_count_item_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_count_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_count_item_truncate BEFORE TRUNCATE ON finance.cod_count_item
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_shift_close_item_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_shift_close_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_remittance_write();
CREATE TRIGGER cod_shift_close_item_truncate BEFORE TRUNCATE ON finance.cod_shift_close_item
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_remittance_write();

REVOKE ALL ON finance.cod_cashier_shift_revision,
    finance.cod_remittance_request,
    finance.cod_remittance_item,
    finance.cod_count_receipt,
    finance.cod_count_item,
    finance.cod_shift_close_item
    FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_cashier_shift_revision,
    finance.cod_remittance_request,
    finance.cod_remittance_item,
    finance.cod_count_receipt,
    finance.cod_count_item,
    finance.cod_shift_close_item
    TO "${runtimeRole}";
