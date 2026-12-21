-- B273 isolated TEST only, after Orders expired-successor-migration V95.26.
-- Keep both legacy paths and the original resource checks. No new entry point.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

DO $patch$
DECLARE
    target regprocedure;
    body text;
    edit record;
    slot integer;
    changed integer;
BEGIN
    IF NOT has_table_privilege(current_user,'orders.delivery_pod_reservation','SELECT')
       OR (SELECT count(*) FROM pg_attribute WHERE attrelid='orders.handback_request_item'::regclass
            AND attname IN ('expired_approval_id','successor_assignment_id','legacy_request_id')
            AND NOT attisdropped AND atttypid='uuid'::regtype)<>3
    THEN RAISE EXCEPTION 'EXPIRED_SUCCESSOR_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    FOREACH slot IN ARRAY ARRAY[1,6,7,13] LOOP
        target:=CASE slot
            WHEN 1 THEN 'dispatch.handback_designation(uuid,uuid,bigint,uuid)'::regprocedure
            WHEN 6 THEN 'dispatch.require_handback_state(uuid,uuid,uuid,timestamptz,uuid)'::regprocedure
            WHEN 7 THEN 'dispatch.handback_before_station_history_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
            WHEN 13 THEN 'dispatch.handback_before_current_return(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
        END;
        SELECT replace(pg_get_functiondef(p.oid),chr(13),'') INTO STRICT body
          FROM pg_proc p WHERE p.oid=target AND p.proowner=current_user::regrole
           AND p.prosecdef=(slot IN (7,13))
           AND NOT has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
        -- V95.7 and V95.13 share a lineage test. Only an actual second
        -- attempt can supply secondReason/secondAt or secondAttempt.
        changed:=0;
        FOR edit IN SELECT * FROM (VALUES
            (1, $old$'assignment',a.assignment_id,
                   'assignmentVersion',a.assignment_version$old$,
                $new$'assignment',coalesce(i.successor_assignment_id,a.assignment_id),
                   'assignmentVersion',CASE WHEN i.successor_assignment_id IS NULL THEN a.assignment_version ELSE 1 END$new$),
            (1, $old$JOIN orders.failed_delivery_disposition d ON (d.attempt_id,d.source_id,d.request_id,d.attempt_history)
               =(a.id,s.id,r.id,a.history_version)$old$,
                $new$JOIN orders.failed_delivery_disposition d ON (d.attempt_id,d.source_id,d.attempt_history)
               =(a.id,s.id,a.history_version)
          LEFT JOIN dispatch.delivery_reattempt_link l ON l.assignment_id=i.successor_assignment_id
               AND l.assignment_version=1 AND l.original_id=s.assignment_id AND l.original_version=s.assignment_version
               AND l.source_id=s.id AND l.attempt_id=a.id AND l.decision_id=d.id
               AND l.shipment_id=i.shipment_id AND l.parcel_id=i.parcel_id
               AND l.movement_id=s.movement_id AND l.release_operation_id=s.release_operation_id
               AND l.custody_version=s.custody_version$new$),
            (1, $old$AND d.kind='HANDBACK' AND d.revision=a.history_version+1$old$,
                $new$AND d.revision=a.history_version+1
           AND ((i.expired_approval_id IS NULL AND i.successor_assignment_id IS NULL
                 AND d.kind='HANDBACK' AND d.request_id=r.id)
             OR (d.id=i.expired_approval_id AND d.kind='REATTEMPT_APPROVED' AND d.revision=3
                 AND l.assignment_id IS NOT NULL AND l.xmin<>pg_current_xact_id()::xid
                 AND a.attempt_number=1 AND a.assignment_id=s.assignment_id AND a.assignment_version=s.assignment_version
                 AND r.item_count=1 AND r.created_at>=a.failed_at+interval '24 hours'))$new$),
            (6, $old$JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.request_id=i.request_id
        AND d.kind='HANDBACK' AND d.decided_at<=p_stamp$old$,
                $new$JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.decided_at<=p_stamp
        AND ((i.expired_approval_id IS NULL AND i.successor_assignment_id IS NULL
              AND d.kind='HANDBACK' AND d.request_id=i.request_id)
          OR (d.id=i.expired_approval_id AND d.source_id=f.id AND d.kind='REATTEMPT_APPROVED'
              AND d.attempt_history=2 AND d.revision=3 AND a.history_version=2
              AND a.attempt_number=1 AND a.reason IN ('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
              AND a.assignment_id=f.assignment_id AND a.assignment_version=f.assignment_version
              AND d.decided_at>=a.failed_at AND d.decided_at<a.failed_at+interval '24 hours'
              AND p_stamp>=a.failed_at+interval '24 hours' AND cardinality(parcels)=1
              AND NOT EXISTS (SELECT FROM orders.delivery_pod_reservation pending
                               WHERE pending.parcel_id=i.parcel_id AND pending.expires_at>clock_timestamp())
              AND NOT EXISTS (SELECT FROM orders.failed_delivery_attempt later
                               WHERE later.source_id=f.id AND later.attempt_number=2)))$new$),
            (6, $old$AND ar.assignment_id=a.assignment_id AND ar.assignment_version=a.assignment_version AND ar.observation='ACTIVE'$old$,
                $new$AND ar.assignment_id=coalesce(i.successor_assignment_id,a.assignment_id)
        AND ar.assignment_version=CASE WHEN i.successor_assignment_id IS NULL THEN a.assignment_version ELSE 1 END
        AND ar.observation='ACTIVE'$new$),
            (6, $old$active.id=a.assignment_id AND active.version=a.assignment_version$old$,
                $new$active.id=ar.assignment_id AND active.version=ar.assignment_version$new$),
            (6, $old$AND ((a.attempt_number=1 AND active.id=original.id AND active.version=original.version)
         OR (a.attempt_number=2 AND EXISTS($old$,
                $new$AND ((i.expired_approval_id IS NULL AND a.attempt_number=1
             AND active.id=original.id AND active.version=original.version)
         OR (i.expired_approval_id IS NOT NULL AND active.id=i.successor_assignment_id
             AND active.created_at>=d.decided_at AND active.created_at<a.failed_at+interval '24 hours'
             AND active.xmin<>pg_current_xact_id()::xid
             AND (SELECT count(*) FROM dispatch.delivery_assignment_item ai
                   WHERE ai.assignment_id=active.id AND ai.assignment_version=active.version)=1
             AND EXISTS (SELECT FROM dispatch.delivery_reattempt_link link
                JOIN dispatch.delivery_assignment_item ai ON ai.assignment_id=link.assignment_id
                  AND ai.assignment_version=link.assignment_version AND ai.shipment_id=link.shipment_id
                  AND ai.parcel_id=link.parcel_id AND ai.custody_version=link.custody_version
                  AND ai.physical_source=jsonb_build_object('decisionId',link.decision_id,'movementId',link.movement_id)
                WHERE link.assignment_id=active.id AND link.assignment_version=active.version
                  AND link.original_id=original.id AND link.original_version=original.version
                  AND link.parcel_id=i.parcel_id AND link.shipment_id=i.shipment_id
                  AND link.attempt_id=a.id AND link.source_id=f.id AND link.decision_id=d.id
                  AND link.movement_id=m.id AND link.custody_version=f.custody_version
                  AND link.release_operation_id=f.release_operation_id AND link.xmin<>pg_current_xact_id()::xid))
         OR (i.expired_approval_id IS NULL AND a.attempt_number=2 AND EXISTS($new$),
            (0, $old$JOIN orders.failed_delivery_attempt second_try ON second_try.id=q.attempt_id
          AND second_try.source_id=f.id AND second_try.attempt_number=2
        JOIN dispatch.delivery_reattempt_link l ON l.assignment_id=second_try.assignment_id
          AND l.assignment_version=second_try.assignment_version AND l.source_id=f.id$old$,
                $new$LEFT JOIN orders.failed_delivery_attempt second_try ON q.expired_approval_id IS NULL
          AND second_try.id=q.attempt_id AND second_try.source_id=f.id AND second_try.attempt_number=2
        JOIN dispatch.delivery_reattempt_link l ON l.source_id=f.id
          AND ((q.expired_approval_id IS NULL AND q.successor_assignment_id IS NULL
                AND l.assignment_id=second_try.assignment_id AND l.assignment_version=second_try.assignment_version)
            OR (l.decision_id=q.expired_approval_id AND l.attempt_id=q.attempt_id
                AND l.assignment_id=q.successor_assignment_id AND l.assignment_version=1))$new$),
            (0, $old$AND d.decided_at<=successor.created_at AND successor.created_at<=second_try.failed_at$old$,
                $new$AND d.decided_at<=successor.created_at
          AND ((q.expired_approval_id IS NULL AND successor.created_at<=second_try.failed_at)
            OR (q.expired_approval_id=d.id AND first_try.history_version=2 AND d.revision=3
                AND successor.created_at<first_try.failed_at+interval '24 hours'))$new$),
            (7, $old$AND proof=jsonb_build_object('parcel'$old$,
                $new$AND proof=(jsonb_build_object('parcel'$new$),
            (7, $old$'firstReason',first_try.reason,'secondReason',second_try.reason,
              'firstAt',proof->>'firstAt','assignedAt',proof->>'assignedAt','secondAt',proof->>'secondAt')$old$,
                $new$'firstReason',first_try.reason,'firstAt',proof->>'firstAt','assignedAt',proof->>'assignedAt')
              || CASE WHEN q.expired_approval_id IS NULL THEN
                    jsonb_build_object('secondReason',second_try.reason,'secondAt',proof->>'secondAt')
                 ELSE jsonb_build_object('successor',l.assignment_id,'successorVersion',l.assignment_version) END)$new$),
            (7, $old$AND (proof->>'secondAt')::timestamptz=second_try.failed_at$old$,
                $new$AND (q.expired_approval_id IS NOT NULL OR (proof->>'secondAt')::timestamptz=second_try.failed_at)$new$),
            (13, $old$AND p_input=jsonb_build_object('confirmation'$old$,
                $new$AND p_input=(jsonb_build_object('confirmation'$new$),
            (13, $old$'approval',d.id,'revision',d.revision,'secondAttempt',second_try.id)$old$,
                $new$'approval',d.id,'revision',d.revision)
                || CASE WHEN q.expired_approval_id IS NULL THEN jsonb_build_object('secondAttempt',second_try.id)
                        ELSE '{}'::jsonb END)$new$)
        ) AS updates(part,previous,replacement)
        WHERE part=slot OR (part=0 AND slot IN (7,13)) LOOP
            IF cardinality(string_to_array(body,edit.previous))<>2
            THEN RAISE EXCEPTION 'HANDBACK_BASELINE_MISMATCH' USING ERRCODE='42501'; END IF;
            body:=replace(body,edit.previous,edit.replacement);
            changed:=changed+1;
        END LOOP;
        IF changed<>(CASE slot WHEN 1 THEN 3 WHEN 6 THEN 4 WHEN 7 THEN 5 ELSE 4 END)
        THEN RAISE EXCEPTION 'HANDBACK_EDIT_COUNT' USING ERRCODE='42501'; END IF;
        EXECUTE body;
    END LOOP;
END $patch$;
RESET ROLE;
