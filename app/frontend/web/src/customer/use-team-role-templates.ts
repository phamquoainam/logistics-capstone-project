import { useEffect, useState } from 'react';
import type { BusinessContext } from './business-data';
import type { TeamRoleTemplates } from './organization-team-data';
import { customerClient } from './client';

/** Existing role-template metadata is a UI hint. Commands recheck current authority. */
export function useTeamRoleTemplates(context: BusinessContext) {
  const key = `${context.organizationId}:${context.membershipId}:${context.authorityVersion}`;
  const [result, setResult] = useState<{ key: string; value?: TeamRoleTemplates; failed?: true }>();
  const eligible = context.role === 'OWNER'
    && (context.permissions.includes('team.invite') || context.permissions.includes('team.access.manage'));
  useEffect(() => {
    if (!eligible) return;
    let active = true;
    void customerClient.readTeamRoleTemplates(context).then(value => {
      if (active) setResult({ key, value });
    }).catch(() => { if (active) setResult({ key, failed: true }); });
    return () => { active = false; };
  }, [context, key, eligible]);
  return eligible && result?.key === key ? result : undefined;
}
