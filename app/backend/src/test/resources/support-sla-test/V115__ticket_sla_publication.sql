-- Isolated TEST only. The existing append-only message guards bind the policy
-- to the original creation event. Historical rows remain unpublished.
ALTER TABLE orders.personal_support_message
    ADD COLUMN sla_policy_version text,
    ADD CONSTRAINT personal_sla_on_creation CHECK (
        sla_policy_version IS NULL OR (
            sla_policy_version = 'SUPPORT-SLA-LOCAL-V1@1.0.0'
            AND ticket_version = 1 AND event_type = 'CREATED' AND author_kind = 'CUSTOMER'
        )
    );
ALTER TABLE orders.organization_support_message
    ADD COLUMN sla_policy_version text,
    ADD CONSTRAINT organization_sla_on_creation CHECK (
        sla_policy_version IS NULL OR (
            sla_policy_version = 'SUPPORT-SLA-LOCAL-V1@1.0.0'
            AND ticket_version = 1 AND event_type = 'CREATE' AND author_kind = 'MERCHANT'
        )
    );
