-- FIN03-SHIFT-ISOLATED-2. Test-only forward upgrade. Existing revisions keep NULL
-- and remain readable as historical evidence. They cannot authorize new activity.
ALTER TABLE finance.cod_cashier_shift_revision
    ADD COLUMN shift_action text,
    ADD COLUMN change_reason_code text,
    ADD CONSTRAINT cod_shift_action_required CHECK (
        shift_action IS NOT NULL AND shift_action IN ('ASSIGN','REASSIGN','OPEN','CLOSE')
        AND closed=(shift_action='CLOSE')
        AND CASE WHEN shift_action='REASSIGN'
                 THEN change_reason_code IS NOT NULL AND change_reason_code ~ '^[A-Z][A-Z0-9_]*$'
                 ELSE change_reason_code IS NULL END
    ) NOT VALID;

-- Replace the two existing trigger bodies in place, retaining owner, ACL and trigger bindings.
CREATE OR REPLACE FUNCTION finance.guard_remittance_write() RETURNS trigger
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
        -- CLOSE is also the original V96 command with an explicit true flag and
        -- complete closing totals. Never interpret a false flag as OPEN.
        IF NEW.closed AND NEW.shift_action IS NULL THEN NEW.shift_action:='CLOSE'; END IF;
        IF NEW.shift_action IS NULL OR (NEW.closed IS DISTINCT FROM (NEW.shift_action='CLOSE')) THEN
            RAISE EXCEPTION 'SHIFT_ACTION_INVALID' USING ERRCODE='23514';
        END IF;
        IF NEW.shift_action='ASSIGN' THEN
            IF current_shift.revision IS NOT NULL OR NEW.assignment_version<>1 OR NEW.actor_id=NEW.cashier_id THEN
                RAISE EXCEPTION 'SHIFT_ASSIGN_INVALID' USING ERRCODE='23514';
            END IF;
        ELSIF NEW.shift_action='REASSIGN' THEN
            IF current_shift.shift_action IS NULL OR current_shift.shift_action NOT IN ('ASSIGN','REASSIGN','OPEN')
               OR NEW.assignment_id<>current_shift.assignment_id
               OR NEW.assignment_version<>current_shift.assignment_version+1
               OR NEW.cashier_id=current_shift.cashier_id OR NEW.actor_id=NEW.cashier_id
               OR EXISTS (SELECT FROM finance.cod_cashier_shift_revision p WHERE p.shift_id=sid
                            AND p.shift_action IN ('ASSIGN','REASSIGN') AND p.actor_id=NEW.cashier_id)
               OR EXISTS (SELECT FROM finance.cod_remittance_request WHERE shift_id=sid) THEN
                RAISE EXCEPTION 'SHIFT_REASSIGN_INVALID' USING ERRCODE='23514';
            END IF;
        ELSIF NEW.shift_action='OPEN' THEN
            IF current_shift.shift_action IS NULL OR current_shift.shift_action NOT IN ('ASSIGN','REASSIGN')
               OR NEW.actor_id<>NEW.cashier_id
               OR (NEW.cashier_id,NEW.assignment_id,NEW.assignment_version) IS DISTINCT FROM
                  (current_shift.cashier_id,current_shift.assignment_id,current_shift.assignment_version) THEN
                RAISE EXCEPTION 'SHIFT_OPEN_INVALID' USING ERRCODE='23514';
            END IF;
        ELSIF NEW.shift_action IS DISTINCT FROM 'CLOSE' OR current_shift.shift_action IS DISTINCT FROM 'OPEN' THEN
            RAISE EXCEPTION 'SHIFT_NOT_OPEN' USING ERRCODE='23514';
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
        IF NEW.recorded_at>=NEW.ends_at OR (NEW.shift_action='OPEN' AND NEW.recorded_at<NEW.starts_at) THEN
            RAISE EXCEPTION 'SHIFT_NOT_CURRENT' USING ERRCODE='23514';
        END IF;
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
    IF current_shift.shift_action IS DISTINCT FROM 'OPEN' OR current_shift.closed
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
CREATE OR REPLACE FUNCTION finance.check_remittance_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE req finance.cod_remittance_request%ROWTYPE; actual record;
BEGIN
    IF TG_TABLE_NAME='cod_cashier_shift_revision' THEN
        IF NOT NEW.closed THEN
            IF clock_timestamp()>=NEW.ends_at OR (NEW.shift_action='OPEN' AND clock_timestamp()<NEW.starts_at) THEN
                RAISE EXCEPTION 'SHIFT_NOT_CURRENT' USING ERRCODE='23514';
            END IF;
            RETURN NULL;
        END IF;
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
          WHERE s.shift_id=req.shift_id AND s.revision=req.shift_version AND s.shift_action='OPEN' AND NOT s.closed
            AND clock_timestamp()>=s.starts_at AND clock_timestamp()<s.ends_at
            AND NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision n
                WHERE n.shift_id=s.shift_id AND n.revision>s.revision)) THEN
        RAISE EXCEPTION 'SHIFT_STALE' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
