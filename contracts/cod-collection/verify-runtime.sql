-- Execute as the existing runtime on a disposable test DB after the assembled
-- migration. Deliberately invalid writes below must fail. No data is committed.
-- Compare both validated CHECK catalogs and the existing Workforce ABI. No grant is issued here.
DO $scope$
DECLARE target record; codes text[]; expected text[];
BEGIN
    IF has_schema_privilege('identity_staff_writer','identity','CREATE')
        OR has_schema_privilege('dispatch_network_writer','dispatch','CREATE')
        OR has_schema_privilege(current_user,'identity','CREATE')
        OR has_schema_privilege(current_user,'dispatch','CREATE')
        OR pg_has_role(current_user,'identity_staff_writer','MEMBER')
        OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')
    THEN RAISE EXCEPTION 'unexpected Workforce schema or role authority'; END IF;

    FOR target IN SELECT * FROM (VALUES
        ('dispatch.operational_site_assignment'::regclass, 'operational_site_assignment_permission_check'),
        ('dispatch.workforce_assignment_receipt'::regclass, 'workforce_assignment_receipt_permission_check')
    ) AS checks(tab, constraint_name) LOOP
        SELECT array_agg(m[1] ORDER BY m[1]) INTO codes FROM pg_constraint c
        CROSS JOIN LATERAL regexp_matches(pg_get_constraintdef(c.oid),'''([A-Z_]+)''','g') m
        WHERE c.conrelid=target.tab AND c.conname=target.constraint_name AND c.contype='c' AND c.convalidated;
        IF cardinality(codes) IS DISTINCT FROM 34 OR (SELECT count(DISTINCT v) FROM unnest(codes) v)<>34
            OR NOT codes @> ARRAY['PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM']
            OR (expected IS NOT NULL AND codes IS DISTINCT FROM expected)
        THEN RAISE EXCEPTION 'unexpected Workforce permission catalog on %',target.tab; END IF;
        expected:=codes;
    END LOOP;
    FOR target IN SELECT * FROM (VALUES
        ('identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure,
            'identity_staff_writer',true),
        ('dispatch.grant_workforce_site(uuid,uuid,uuid,uuid,uuid,uuid,text,timestamptz,timestamptz)'::regprocedure,
            'dispatch_network_writer',true),
        ('dispatch.guard_operational_site_assignment()'::regprocedure,'dispatch_network_writer',false)
    ) AS functions(fn, writer, privileged) LOOP
        IF NOT EXISTS (SELECT FROM pg_proc p WHERE p.oid=target.fn
                AND pg_get_userbyid(p.proowner)=target.writer AND p.prosecdef=target.privileged
                AND p.proconfig @> ARRAY['search_path=pg_catalog']
                AND NOT EXISTS (SELECT FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) x
                    WHERE x.grantee=0 OR (x.grantee<>p.proowner AND x.is_grantable)))
           OR has_function_privilege(target.fn,'EXECUTE') IS DISTINCT FROM target.privileged
        THEN RAISE EXCEPTION 'unexpected Workforce function authority %',target.fn; END IF;
    END LOOP;
END $scope$;

DO $$
DECLARE t regclass; fn regprocedure; privilege text;
BEGIN
    FOREACH t IN ARRAY ARRAY['finance.cod_obligation'::regclass,'orders.cod_delivery_attempt'::regclass,
                            'finance.cod_collection'::regclass,'finance.cod_collection_item'::regclass] LOOP
        IF NOT has_table_privilege(t,'SELECT') OR NOT has_table_privilege(t,'INSERT')
           OR has_table_privilege(t,'SELECT WITH GRANT OPTION, INSERT WITH GRANT OPTION, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER, MAINTAIN')
           OR has_any_column_privilege(t,'UPDATE, REFERENCES, INSERT WITH GRANT OPTION, SELECT WITH GRANT OPTION')
           OR EXISTS (SELECT FROM pg_class c, aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) x
                WHERE c.oid=t AND (pg_has_role(c.relowner,'USAGE') OR x.grantee=0 OR x.is_grantable
                 OR x.grantee NOT IN (c.relowner,current_user::regrole))) THEN
            RAISE EXCEPTION 'unexpected effective COD grants on %', t;
        END IF;
        FOREACH privilege IN ARRAY ARRAY['DELETE FROM %s WHERE false','UPDATE %s SET %I=NULL WHERE false','TRUNCATE %s'] LOOP
            BEGIN
                EXECUTE format(privilege,t,(SELECT attname FROM pg_attribute WHERE attrelid=t AND attnum=1));
                RAISE EXCEPTION 'unexpected write to %', t;
            EXCEPTION WHEN insufficient_privilege THEN NULL;
            END;
        END LOOP;
    END LOOP;
    FOREACH fn IN ARRAY ARRAY['pricing.check_cod_selection()'::regprocedure,'finance.check_cod_booking()'::regprocedure,
            'finance.check_cod_completion()'::regprocedure,'finance.guard_cod_record()'::regprocedure] LOOP
        IF has_function_privilege(fn,'EXECUTE') OR EXISTS (
            SELECT FROM pg_proc p, aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) x
            WHERE p.oid=fn AND (p.prosecdef OR x.grantee<>p.proowner)) THEN
            RAISE EXCEPTION 'unexpected function authority %', fn;
        END IF;
    END LOOP;
    IF NOT has_column_privilege('pricing.pilot_quote','cod_selection','SELECT')
       OR NOT has_column_privilege('pricing.pilot_quote','cod_selection','INSERT')
       OR has_column_privilege('pricing.pilot_quote','cod_selection','UPDATE')
       OR NOT has_column_privilege('pricing.pilot_quote','consumed_by','UPDATE')
       OR NOT has_column_privilege('pricing.pilot_quote','consumed_at','UPDATE') THEN
        RAISE EXCEPTION 'unexpected quote grants';
    END IF;
END $$;

-- Run against pre-existing Business and Personal non-COD Booking data.
DO $$
DECLARE q pricing.pilot_quote; trial pricing.pilot_quote; terms jsonb; invalid jsonb;
BEGIN
    SELECT * INTO STRICT q FROM pricing.pilot_quote WHERE owner_type='BUSINESS' AND consumed_by IS NOT NULL
        AND drop_off_code IS NOT NULL AND cod_selection IS NULL LIMIT 1;
    terms:=jsonb_build_object('amountVnd',10000000,'currency','VND','environment','TEST',
        'policyVersion','BUSINESS_COD_CASH_V1','validFrom','2000-01-01T00:00:00Z','validUntil','2100-01-01T00:00:00Z');
    trial:=q;
    trial.id:=gen_random_uuid(); trial.operation_key:=gen_random_uuid();
    trial.consumed_by:=NULL; trial.consumed_at:=NULL;
    -- Positive Quote boundaries are rolled back in a subtransaction. They
    -- exercise input integrity only, never act as a real Quote or receipt.
    FOR boundary IN 1..2 LOOP
        BEGIN
            trial.cod_selection:=terms||jsonb_build_object('amountVnd',CASE boundary WHEN 1 THEN 1 ELSE 10000000 END);
            INSERT INTO pricing.pilot_quote SELECT trial.*;
            IF NOT EXISTS (SELECT FROM pricing.pilot_quote p WHERE p.id=trial.id AND p.cod_selection=trial.cod_selection)
            THEN RAISE EXCEPTION 'valid COD amount unavailable'; END IF;
            RAISE EXCEPTION 'rollback valid Quote probe' USING ERRCODE='ZC001';
        EXCEPTION WHEN SQLSTATE 'ZC001' THEN NULL;
        END;
        IF EXISTS (SELECT FROM pricing.pilot_quote p WHERE p.id=trial.id) THEN
            RAISE EXCEPTION 'quote probe not rolled back';
        END IF;
    END LOOP;
    FOREACH invalid IN ARRAY ARRAY['null'::jsonb,terms-'amountVnd',terms||'{"amountVnd":null}',
                terms||'{"amountVnd":0}',terms||'{"amountVnd":10000001}',terms||'{"amountVnd":1.25}',
                terms||'{"amountVnd":"1"}',terms||'{"currency":"USD"}',terms||'{"environment":"PROD"}',
                terms||'{"validUntil":"2000-01-01T00:00:01Z"}',terms||'{"extra":true}'] LOOP
        BEGIN
            trial.cod_selection:=invalid;
            INSERT INTO pricing.pilot_quote SELECT trial.*;
            RAISE EXCEPTION 'invalid COD selection accepted';
        EXCEPTION WHEN check_violation THEN
            IF SQLERRM<>'COD_QUOTE_INVALID' THEN RAISE; END IF;
        END;
    END LOOP;
    BEGIN
        INSERT INTO finance.cod_obligation(revision,shipment_id,quote_id,organization_id,booking_operation_key,
             environment,policy_version,amount_vnd,currency)
        VALUES(1,q.consumed_by,q.id,q.organization_id,gen_random_uuid(),'TEST','BUSINESS_COD_CASH_V1',100,'VND');
        SET CONSTRAINTS ALL IMMEDIATE;
        RAISE EXCEPTION 'allowed historical COD obligation';
    EXCEPTION WHEN check_violation THEN
        IF SQLERRM<>'COD_QUOTE_REQUIRED' THEN RAISE; END IF;
    END;
END $$;
