-- D-NONCOD-FREIGHT-COVERAGE-COMPAT-TEST-1, Owner approved22/12/2026.
-- Isolated NEW D cohort only. No table/permission/HTTP or shared-target activation.
-- V95.21 remains byte-identical. Its exact INVOKER body is amended once, in place;
-- no other eligibility, scope, custody, session, lock or receipt clause changes.
-- The admitted freight source remains pilot_shipping_obligation. COD is excluded
-- by exact V91 writers, enabled commit guards, FKs AND target-row rejection;
-- an unknown Finance relation or missing/changed proof still fails closed.
DO $amendment$
DECLARE writer name; original text; amended text;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() !~ '^task_c_[a-f0-9]{32}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'D_FINANCE_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    SELECT p.prosrc INTO STRICT original FROM pg_proc p
     WHERE p.oid='orders.guard_shipment_action()'::regprocedure AND NOT p.prosecdef
       AND p.proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders')
       AND p.proconfig=ARRAY['search_path=pg_catalog'];
    IF md5(replace(original,E'\r',''))<>'4bc431a2b0d62b22697c1f69402ac0d5'
    THEN RAISE EXCEPTION 'D_ORIGINAL95_21_GUARD_REQUIRED' USING ERRCODE='23514'; END IF;
    amended:=replace(original,$old$EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                       AND c.relkind IN ('r','p','f') AND c.relname<>'pilot_shipping_obligation')$old$,$new$NOT (/* D_FINANCE_COVERAGE_BEGIN */
        (current_database() ~ '^task_c_[a-f0-9]{32}$'
         AND (SELECT count(*)=4 AND bool_and(c.relkind='r' AND NOT c.relispartition
                    AND c.relowner=n.nspowner AND NOT r.rolcanlogin AND NOT r.rolsuper
                    AND NOT r.rolcreaterole AND NOT r.rolcreatedb AND NOT r.rolbypassrls
                    AND NOT pg_has_role(current_user,c.relowner,'MEMBER'))
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_roles r ON r.oid=c.relowner
               WHERE n.nspname='finance' AND c.relkind IN ('r','p','f'))
         AND NOT EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                 AND c.relkind IN ('r','p','f') AND c.relname NOT IN
                    ('pilot_shipping_obligation','cod_obligation','cod_collection','cod_collection_item'))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('pricing.check_cod_selection()','253dfe61666268774373813be559d80e'),
            ('finance.check_cod_booking()','a9510743493481141797e7b816a4ed36'),
            ('finance.check_cod_completion()','fceeb9400df61396b0bfc177f572b46a'),
            ('finance.guard_cod_record()','6f65ce63d6844d3423ff1b5ab627c6ab')
         ) expected(signature,body_hash) WHERE NOT EXISTS (
             SELECT FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
              WHERE p.oid=to_regprocedure(expected.signature) AND NOT p.prosecdef
                AND p.proowner=n.nspowner AND p.proconfig=ARRAY['search_path=pg_catalog']
                AND p.prolang=(SELECT oid FROM pg_language WHERE lanname='plpgsql')
                AND p.prorettype='trigger'::regtype AND p.prokind='f' AND p.provolatile='v'
                AND md5(replace(p.prosrc,E'\r',''))=expected.body_hash))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('pricing.pilot_quote','cod_quote_guard','pricing.check_cod_selection()',7,false),
            ('orders.pilot_shipment','cod_shipment_required','finance.check_cod_booking()',5,true),
            ('orders.pilot_parcel','cod_parcel_binding','finance.check_cod_booking()',5,true),
            ('pricing.pilot_quote','cod_consumption_required','finance.check_cod_booking()',17,true),
            ('finance.cod_obligation','cod_booking_required','finance.check_cod_booking()',5,true),
            ('orders.delivery_attempt','cod_completion_required','finance.check_cod_completion()',5,true),
            ('orders.cod_delivery_attempt','cod_attempt_required','finance.check_cod_completion()',5,true),
            ('finance.cod_collection','cod_collection_required','finance.check_cod_completion()',5,true),
            ('finance.cod_collection_item','cod_item_required','finance.check_cod_completion()',5,true),
            ('finance.cod_obligation','cod_obligation_guard','finance.guard_cod_record()',31,false),
            ('orders.cod_delivery_attempt','cod_delivery_attempt_guard','finance.guard_cod_record()',27,false),
            ('finance.cod_collection','cod_collection_guard','finance.guard_cod_record()',31,false),
            ('finance.cod_collection_item','cod_collection_item_guard','finance.guard_cod_record()',27,false)
         ) expected(relation,name,signature,kind,deferred) WHERE NOT EXISTS (
             SELECT FROM pg_trigger t WHERE t.tgrelid=to_regclass(expected.relation)
               AND t.tgname=expected.name AND t.tgfoid=to_regprocedure(expected.signature)
               AND t.tgenabled='O' AND t.tgtype=expected.kind
               AND t.tgdeferrable=expected.deferred AND t.tginitdeferred=expected.deferred
               AND t.tgattr=''::int2vector AND t.tgnargs=0 AND t.tgparentid=0
               AND t.tgoldtable IS NULL AND t.tgnewtable IS NULL
               AND CASE expected.name
                 WHEN 'cod_quote_guard' THEN pg_get_triggerdef(t.oid,true)=
                   'CREATE TRIGGER cod_quote_guard BEFORE INSERT ON pricing.pilot_quote FOR EACH ROW WHEN (new.cod_selection IS NOT NULL) EXECUTE FUNCTION pricing.check_cod_selection()'
                 WHEN 'cod_consumption_required' THEN pg_get_triggerdef(t.oid,true)=
                   'CREATE CONSTRAINT TRIGGER cod_consumption_required AFTER UPDATE ON pricing.pilot_quote DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (new.cod_selection IS NOT NULL) EXECUTE FUNCTION finance.check_cod_booking()'
                 ELSE t.tgqual IS NULL END
               AND (NOT expected.deferred OR t.tgconstraint<>0)))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('finance.cod_obligation','orders.pilot_shipment','{shipment_id,organization_id}'::text[],'{id,organization_id}'::text[]),
            ('finance.cod_obligation','pricing.pilot_quote','{quote_id,organization_id}'::text[],'{id,organization_id}'::text[]),
            ('finance.cod_collection','finance.cod_obligation','{obligation_id}'::text[],'{id}'::text[]),
            ('finance.cod_collection_item','finance.cod_collection','{collection_id}'::text[],'{id}'::text[]),
            ('finance.cod_collection_item','orders.pilot_parcel','{parcel_id}'::text[],'{id}'::text[])
         ) expected(relation,parent,columns,parent_columns) WHERE NOT EXISTS (
             SELECT FROM pg_constraint c WHERE c.contype='f' AND c.convalidated
               AND c.confupdtype='a' AND c.confdeltype='a' AND c.confmatchtype='s'
               AND NOT c.condeferrable AND c.conrelid=to_regclass(expected.relation)
               AND c.confrelid=to_regclass(expected.parent)
               AND (SELECT array_agg(a.attname::text ORDER BY k.ord)
                      FROM unnest(c.conkey) WITH ORDINALITY k(number,ord)
                      JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.number)=expected.columns
               AND (SELECT array_agg(a.attname::text ORDER BY k.ord)
                      FROM unnest(c.confkey) WITH ORDINALITY k(number,ord)
                      JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.number)=expected.parent_columns)))
        /* D_FINANCE_COVERAGE_END */)
           OR EXISTS (SELECT FROM finance.cod_obligation WHERE shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_collection c JOIN finance.cod_obligation o ON o.id=c.obligation_id
                      WHERE o.shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_collection_item i JOIN orders.pilot_parcel p ON p.id=i.parcel_id
                      WHERE p.shipment_id=NEW.shipment_id)$new$);
    IF amended=original THEN RAISE EXCEPTION 'D_EXACT_GUARD_AMENDMENT_REQUIRED' USING ERRCODE='23514'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
    EXECUTE 'CREATE OR REPLACE FUNCTION orders.guard_shipment_action() RETURNS trigger '
        ||'LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS '||quote_literal(amended);
END $amendment$;
