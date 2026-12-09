-- OWNER-CUS05F-NOTICE-LOCAL-20261204. Shared capability, LOCAL/TEST activation only.
-- No source-event discovery/authority is conferred by this storage migration.
CREATE TABLE notification.shipment_notice (
 id UUID PRIMARY KEY,
 source_event_id UUID NOT NULL,
 source_kind VARCHAR(16) NOT NULL CHECK(source_kind IN ('TRANSFER','DELIVERY')),
 shipment_id UUID NOT NULL,
 owner_kind VARCHAR(16) NOT NULL CHECK(owner_kind IN ('PERSONAL','BUSINESS')),
 personal_owner_id UUID,
 organization_id UUID,
 facility_id UUID,
 recipient_account_id UUID NOT NULL REFERENCES identity.user_account(id),
 notice_type VARCHAR(32) NOT NULL CHECK(notice_type IN ('HANDOVER','RECEIVING','DELIVERY_COMPLETED')),
 channel VARCHAR(16) NOT NULL CHECK(channel='IN_APP'),
 state VARCHAR(16) NOT NULL CHECK(state IN ('QUEUED','PUBLISHED','BLOCKED','FAILED')),
 attempts INTEGER NOT NULL CHECK(attempts BETWEEN 0 AND 5),
 next_attempt_at TIMESTAMPTZ,
 failure_class VARCHAR(32) CHECK(failure_class IN ('SOURCE_UNAVAILABLE','RECIPIENT_UNAVAILABLE','SOURCE_INVALID','RECIPIENT_NOT_AUTHORIZED','RETRY_EXHAUSTED')),
 created_at TIMESTAMPTZ NOT NULL,
 published_at TIMESTAMPTZ,
 read_at TIMESTAMPTZ,
 UNIQUE(source_event_id,recipient_account_id,notice_type,channel),
 CHECK((source_kind='TRANSFER' AND notice_type IN ('HANDOVER','RECEIVING')) OR (source_kind='DELIVERY' AND notice_type='DELIVERY_COMPLETED')),
 CHECK((owner_kind='PERSONAL' AND personal_owner_id IS NOT NULL AND personal_owner_id=recipient_account_id AND organization_id IS NULL AND facility_id IS NULL)
    OR (owner_kind='BUSINESS' AND personal_owner_id IS NULL AND organization_id IS NOT NULL)),
 FOREIGN KEY(shipment_id,owner_kind) REFERENCES orders.pilot_shipment(id,owner_type),
 FOREIGN KEY(shipment_id,personal_owner_id) REFERENCES orders.pilot_shipment(id,owner_id),
 FOREIGN KEY(shipment_id,organization_id) REFERENCES orders.pilot_shipment(id,organization_id),
 FOREIGN KEY(shipment_id,organization_id,facility_id) REFERENCES orders.pilot_shipment(id,organization_id,facility_id),
 FOREIGN KEY(organization_id,recipient_account_id) REFERENCES merchant.membership(organization_id,account_id),
 CHECK(next_attempt_at IS NULL OR next_attempt_at>=created_at),
 CHECK(published_at IS NULL OR published_at>=created_at),
 CHECK(read_at IS NULL OR (published_at IS NOT NULL AND read_at>=published_at)),
 CHECK(((state='QUEUED' AND attempts<5 AND next_attempt_at IS NOT NULL AND published_at IS NULL AND read_at IS NULL AND
         (failure_class IS NULL OR failure_class IN ('SOURCE_UNAVAILABLE','RECIPIENT_UNAVAILABLE')))
    OR (state='PUBLISHED' AND attempts>=1 AND next_attempt_at IS NULL AND failure_class IS NULL AND published_at IS NOT NULL)
    OR (state='BLOCKED' AND attempts>=1 AND next_attempt_at IS NULL AND failure_class='RECIPIENT_NOT_AUTHORIZED' AND published_at IS NULL AND read_at IS NULL)
    OR (state='FAILED' AND attempts>=1 AND next_attempt_at IS NULL AND failure_class IN ('SOURCE_INVALID','RETRY_EXHAUSTED') AND published_at IS NULL AND read_at IS NULL)) IS TRUE),
 CHECK(failure_class IS DISTINCT FROM 'RETRY_EXHAUSTED' OR attempts=5)
);

-- No source FK is invented for a future Transfer/Delivery event relation. The
-- owning committed-source port must validate event+Shipment+scope before use;
-- retain source events for durable reconciliation. Storage is not source proof.
CREATE INDEX shipment_notice_inbox ON notification.shipment_notice(recipient_account_id,owner_kind,organization_id,created_at DESC,id) WHERE state='PUBLISHED';
CREATE INDEX shipment_notice_unread ON notification.shipment_notice(recipient_account_id,owner_kind,organization_id,id) WHERE state='PUBLISHED' AND read_at IS NULL;
CREATE INDEX shipment_notice_retry ON notification.shipment_notice(next_attempt_at,id) WHERE state='QUEUED';

CREATE FUNCTION notification.guard_shipment_notice() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'SHIPMENT_NOTICE_IMMUTABLE' USING ERRCODE='23514'; END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'QUEUED' OR NEW.attempts<>0 OR NEW.failure_class IS NOT NULL OR NEW.published_at IS NOT NULL OR NEW.read_at IS NOT NULL THEN
   RAISE EXCEPTION 'SHIPMENT_NOTICE_INITIAL_STATE_REQUIRED' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
 END IF;
 IF (NEW.id,NEW.source_event_id,NEW.source_kind,NEW.shipment_id,NEW.owner_kind,NEW.personal_owner_id,
     NEW.organization_id,NEW.facility_id,NEW.recipient_account_id,NEW.notice_type,NEW.channel,NEW.created_at)
    IS DISTINCT FROM
    (OLD.id,OLD.source_event_id,OLD.source_kind,OLD.shipment_id,OLD.owner_kind,OLD.personal_owner_id,
     OLD.organization_id,OLD.facility_id,OLD.recipient_account_id,OLD.notice_type,OLD.channel,OLD.created_at) THEN
  RAISE EXCEPTION 'SHIPMENT_NOTICE_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 IF OLD.state='QUEUED' THEN
  IF NEW.attempts<>OLD.attempts+1 OR NEW.read_at IS NOT NULL OR
     (NEW.state='QUEUED' AND (NEW.failure_class IS NULL OR NEW.next_attempt_at IS NULL OR NEW.next_attempt_at<=OLD.next_attempt_at)) THEN
   RAISE EXCEPTION 'SHIPMENT_NOTICE_TRANSITION_INVALID' USING ERRCODE='23514';
  END IF;
 ELSIF OLD.state='PUBLISHED' THEN
  IF (NEW.state,NEW.attempts,NEW.next_attempt_at,NEW.failure_class,NEW.published_at) IS DISTINCT FROM
     (OLD.state,OLD.attempts,OLD.next_attempt_at,OLD.failure_class,OLD.published_at) OR
     (OLD.read_at IS NOT NULL AND NEW.read_at IS DISTINCT FROM OLD.read_at) THEN
   RAISE EXCEPTION 'SHIPMENT_NOTICE_TRANSITION_INVALID' USING ERRCODE='23514';
  END IF;
 ELSE
  IF NEW IS DISTINCT FROM OLD THEN RAISE EXCEPTION 'SHIPMENT_NOTICE_TERMINAL' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION notification.guard_shipment_notice() FROM PUBLIC;
CREATE TRIGGER shipment_notice_guard BEFORE INSERT OR UPDATE OR DELETE ON notification.shipment_notice
 FOR EACH ROW EXECUTE FUNCTION notification.guard_shipment_notice();

-- No default/inherited broad grant may erase the approved column boundary.
-- Revoke only on this new relation; no pre-existing ACL is changed.
REVOKE ALL ON notification.shipment_notice FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON notification.shipment_notice TO "${runtimeRole}";
GRANT UPDATE(state,attempts,next_attempt_at,failure_class,published_at,read_at)
 ON notification.shipment_notice TO "${runtimeRole}";
