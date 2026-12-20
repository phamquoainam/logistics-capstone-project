-- C-T14-RECIPIENT-TEST-1. Explicit fixture-owner mandate after a committed
-- approval. No automatic appointment, staff permission or physical receipt.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='merchant';
    IF current_database() !~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='orders')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.shipment_action_revision') IS NULL
    THEN RAISE EXCEPTION 'RETURN_RECIPIENT_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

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
RESET ROLE;
