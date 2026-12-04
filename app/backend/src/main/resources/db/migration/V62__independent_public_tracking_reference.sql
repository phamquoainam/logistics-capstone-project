-- OWNER-CUS05F-LOCAL-20261203 + SAFE PUBLIC TRACKING REFERENCE ADJUSTMENT.
-- No role, membership, grant or historical business fact changes. Runtime use
-- remains explicitly gated LOCAL/TEST/SANDBOX in the owning Orders adapter.
ALTER TABLE orders.pilot_shipment
 ADD COLUMN public_tracking_reference TEXT NOT NULL DEFAULT
 ('APT-' || replace(pg_catalog.gen_random_uuid()::text,'-','') || replace(pg_catalog.gen_random_uuid()::text,'-','')),
 ADD CONSTRAINT public_tracking_reference_format CHECK(public_tracking_reference ~ '^APT-[0-9a-f]{64}$'),
 ADD CONSTRAINT public_tracking_reference_unique UNIQUE(public_tracking_reference);

CREATE FUNCTION orders.guard_public_tracking_reference() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF NEW.public_tracking_reference IS DISTINCT FROM OLD.public_tracking_reference THEN
  RAISE EXCEPTION 'PUBLIC_TRACKING_REFERENCE_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION orders.guard_public_tracking_reference() FROM PUBLIC;
CREATE TRIGGER immutable_public_tracking_reference
 BEFORE UPDATE OF public_tracking_reference ON orders.pilot_shipment
 FOR EACH ROW EXECUTE FUNCTION orders.guard_public_tracking_reference();
