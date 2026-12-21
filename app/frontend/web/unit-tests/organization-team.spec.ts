import { test, expect } from '@playwright/test';
import { currentTeamContext, teamCapabilities, teamCapabilityGroups, ownTeamPermissions, financeTeamDelegation, canDelegateToRole } from '../src/customer/organization-team';
import { businessPermissions } from '../src/customer/business-data';
import { businessContextsFixture } from '../ui-unit-tests/support/business-fixture';

test('self context requires exact Organization, Membership and nonstale authority', () => {
  const expected = businessContextsFixture[0];
  expect(currentTeamContext(businessContextsFixture, expected)).toBe(expected);
  expect(() => currentTeamContext([], expected)).toThrow('BUSINESS_CONTEXT_UNAVAILABLE');
  expect(() => currentTeamContext([businessContextsFixture[1]], expected)).toThrow('BUSINESS_CONTEXT_UNAVAILABLE');
  expect(() => currentTeamContext([expected, expected], expected)).toThrow('BUSINESS_CONTEXT_UNAVAILABLE');
  expect(() => currentTeamContext([{ ...expected, membershipId: businessContextsFixture[1].membershipId }], expected)).toThrow('BUSINESS_CONTEXT_UNAVAILABLE');
  expect(() => currentTeamContext([{ ...expected, authorityVersion: 1 }], { ...expected, authorityVersion: 2 })).toThrow('BUSINESS_CONTEXT_UNAVAILABLE');
  const reduced = { ...expected, authorityVersion: 2, permissions: ['dashboard.read' as const] };
  expect(currentTeamContext([reduced], expected)).toEqual(reduced);
});
test('capability projection never derives admin or facility rights from the role', () => {
  expect(Object.keys(teamCapabilities).sort()).toEqual([...businessPermissions, 'cod.statement.read'].sort());
  const owner = { ...businessContextsFixture[0], permissions: ['dashboard.read' as const] };
  expect(teamCapabilityGroups(owner)).toEqual([{ group: 'Báo cáo', items: [{ permission: 'dashboard.read', label: 'Xem tổng quan doanh nghiệp' }] }]);
  expect(teamCapabilityGroups(owner, 'tài chính')).toEqual([]);
  expect(teamCapabilityGroups(businessContextsFixture[0], 'dashboard.finance.read')[0].items).toHaveLength(1);
  expect(teamCapabilityGroups(businessContextsFixture[0], '  TÀI CHÍNH  ')[0].group).toBe('Tài chính');
});
test('Finance invitation requires current Owner-held reads and explicit server opt-in', () => {
  const owner = { ...businessContextsFixture[0], role: 'OWNER' as const, permissions: ['dashboard.read' as const], statementRead: true as const };
  expect(ownTeamPermissions(owner)).toEqual(['dashboard.read', 'cod.statement.read']);
  expect(teamCapabilityGroups(owner).flatMap(group => group.items.map(item => item.permission))).toEqual(['dashboard.read', 'cod.statement.read']);
  expect(financeTeamDelegation(owner)).toBe(false);
  const templates = { items: [
    { role: 'OWNER' as const, version: 1, allowedPermissions: ['cod.statement.read' as const] },
    { role: 'MANAGER' as const, version: 1, allowedPermissions: ['dashboard.read' as const] },
    { role: 'OPERATOR' as const, version: 1, allowedPermissions: ['cod.statement.read' as const] },
  ] };
  expect(financeTeamDelegation(owner, templates)).toBe(true);
  expect(financeTeamDelegation({ ...owner, role: 'MANAGER' }, templates)).toBe(false);
  for (const permission of ['dashboard.finance.read', 'shipment.finance.read', 'cod.statement.read'] as const) {
    expect(canDelegateToRole('OPERATOR', permission)).toBe(false);
    expect(canDelegateToRole('OPERATOR', permission, true)).toBe(true);
    expect(canDelegateToRole('MANAGER', permission, true)).toBe(false);
  }
  expect(canDelegateToRole('OPERATOR', 'shipment.export.pii', true)).toBe(false);
  expect(ownTeamPermissions({ ...owner, statementRead: undefined })).toEqual(['dashboard.read']);
});
