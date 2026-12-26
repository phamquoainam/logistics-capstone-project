-- C-T14-RECIPIENT-TEST-1 / a71542d5: isolated SOURCE/TEST only.
-- Explicit fixture-owner appointments; no customer, role or shipment self-grant.
DO $binding$
DECLARE writer name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='merchant';
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user IS DISTINCT FROM writer
    OR NOT EXISTS(SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin AND NOT rolsuper
       AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='100' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>100)
 THEN RAISE EXCEPTION 'RETURN_RECIPIENT_EXACT_TEST100_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;

-- Reuse C-T14-RECIPIENT-TEST-1 V95.22 storage verbatim (forward composition only).
-- Original input SHA256: 482cf3620c7c7880d4fc6e72c887c1e29bf4876f668da164deeefdf408cf7ae3
CREATE TABLE merchant.return_recipient_mandate (
    action_id uuid NOT NULL,
    action_revision bigint NOT NULL CHECK (action_revision=2),
    decision_ref uuid NOT NULL,
    shipment_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    account_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    authority_version bigint NOT NULL CHECK (authority_version>0),
    valid_from timestamptz NOT NULL CHECK (isfinite(valid_from)),
    valid_until timestamptz NOT NULL CHECK (isfinite(valid_until) AND valid_until>valid_from),
    event_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    issued_event uuid UNIQUE REFERENCES merchant.return_recipient_mandate(event_id),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(recorded_at)),
    PRIMARY KEY (action_id,action_revision,event_id),
    FOREIGN KEY (action_id,action_revision) REFERENCES orders.shipment_action_revision(action_id,revision),
    FOREIGN KEY (decision_ref,shipment_id) REFERENCES orders.shipment_action_revision(revision_id,shipment_id),
    FOREIGN KEY (shipment_id,organization_id,facility_id) REFERENCES orders.pilot_shipment(id,organization_id,facility_id),
    FOREIGN KEY (membership_id,organization_id) REFERENCES merchant.membership(id,organization_id),
    FOREIGN KEY (organization_id,account_id) REFERENCES merchant.membership(organization_id,account_id),
    CHECK (issued_event IS NULL OR issued_event<>event_id)
);
-- A revocation references the original issue. Reissuing over the same decision
-- (even after expiry or revocation) is forbidden.
CREATE UNIQUE INDEX return_recipient_once ON merchant.return_recipient_mandate
    (action_id,action_revision) WHERE issued_event IS NULL;
REVOKE ALL ON merchant.return_recipient_mandate FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON merchant.return_recipient_mandate TO "${runtimeRole}";

CREATE TRIGGER return_recipient_immutable
 BEFORE UPDATE OR DELETE OR TRUNCATE ON merchant.return_recipient_mandate
 FOR EACH STATEMENT EXECUTE FUNCTION dispatch.guard_station_immutable();
