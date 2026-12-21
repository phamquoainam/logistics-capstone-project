-- MER03-FINANCE-INVITATION-TEST-1; Owner approval ea8aaedc.
-- Isolated TEST only. No new DB object or ACL. Historical migrations unchanged.
CREATE OR REPLACE FUNCTION merchant.team_role_ceiling(role_name TEXT) RETURNS TEXT[] LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE role_name WHEN 'OWNER' THEN ARRAY['dashboard.read','dashboard.finance.read','dashboard.staff.read',
 'shipment.draft.read','shipment.draft.write','shipment.import','shipment.template.manage','shipment.prepare','shipment.quote','shipment.book','shipment.label.read',
 'shipment.handover.read','shipment.handover.manage','facility.read','facility.manage','defaults.manage','shipment.export','shipment.export.pii','shipment.assign',
 'shipment.reports.read','shipment.finance.read','contacts.read','contacts.write','contacts.import','contacts.export','shipment.actions.manage','shipment.actions.respond','cod.statement.read']
 WHEN 'MANAGER' THEN ARRAY['dashboard.read','dashboard.staff.read','shipment.draft.read','shipment.draft.write','shipment.import','shipment.template.manage',
 'shipment.prepare','shipment.quote','shipment.book','shipment.label.read','shipment.handover.read','shipment.handover.manage','facility.read','facility.manage',
 'defaults.manage','shipment.export','shipment.assign','shipment.reports.read','contacts.read','contacts.write','contacts.import','contacts.export','shipment.actions.manage','shipment.actions.respond']
 WHEN 'OPERATOR' THEN ARRAY['dashboard.read','shipment.draft.read','shipment.draft.write','shipment.import','shipment.prepare','shipment.quote','shipment.book',
 'shipment.label.read','shipment.handover.read','facility.read','shipment.export','shipment.reports.read','contacts.read','contacts.write','contacts.import','contacts.export','shipment.actions.respond','dashboard.finance.read','shipment.finance.read','cod.statement.read']
 ELSE ARRAY[]::TEXT[] END
$$;

CREATE OR REPLACE FUNCTION merchant.team_can_delegate(org UUID,actor UUID,target_role TEXT,required TEXT,site UUID)
RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT target_role IN ('MANAGER','OPERATOR')
 AND required=ANY(merchant.team_role_ceiling(target_role))
 AND merchant.team_permission(org,actor,required,site)
 AND EXISTS(
   SELECT 1 FROM merchant.membership m JOIN merchant.organization o ON o.id=m.organization_id
   WHERE m.organization_id=org AND m.account_id=actor AND m.state='ACTIVE'
   AND CASE WHEN required=ANY(ARRAY['dashboard.finance.read','shipment.finance.read','cod.statement.read'])
     THEN m.role='OWNER' AND target_role='OPERATOR' AND site IS NULL AND o.environment='TEST'
     ELSE m.role='OWNER' OR (m.role='MANAGER' AND target_role='OPERATOR')
   END
 )
$$;
