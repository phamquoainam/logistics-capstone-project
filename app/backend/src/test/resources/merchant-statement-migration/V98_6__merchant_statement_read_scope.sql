-- FIN05-STATEMENT-SCOPE-TEST-1. Explicit isolated fixture only.
-- Keep the V35 permission list, preparation_scope_check, authority-version
-- and team guards unchanged. This permission is outside every role ceiling.
ALTER TABLE merchant.member_grant DROP CONSTRAINT member_grant_permission_check;
ALTER TABLE merchant.member_grant ADD CONSTRAINT member_grant_permission_check CHECK (
    permission = ANY(merchant.team_role_ceiling('OWNER') || ARRAY[
        'team.read','team.invite','team.access.manage','team.membership.manage','team.audit.read',
        'support.read','support.write','support.assign','support.reports.read','support.notifications.manage'])
    OR (permission = 'cod.statement.read' AND scope = 'ORGANIZATION' AND facility_id IS NULL)
);
