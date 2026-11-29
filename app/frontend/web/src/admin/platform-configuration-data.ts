import { AdminSessionError } from './session';
export const configurationKeys = ['identity.admin-dashboard.enabled', 'identity.admin-onboarding.enabled', 'identity.iam-onboarding.enabled', 'identity.iam-onboarding.delivery-enabled', 'identity.staff-directory.enabled', 'identity.security-events.enabled', 'identity.iam-operations-read.enabled', 'merchant.admin-governance.enabled'] as const;
export type ConfigurationFlag = { key: string; owner: 'identity' | 'merchant'; schema: 'BOOLEAN'; sensitivity: 'NON_SECRET_OPERATIONAL_METADATA'; configuredEnabled: boolean };
export type StartupConfiguration = { environment: 'LOCAL' | 'TEST'; capturedAt: string; observedAt: string; flags: ConfigurationFlag[] };
const fail = (): never => { throw new AdminSessionError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return fail();return value as Record<string, unknown>; }
function utc(value: unknown): value is string { return typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?Z$/.test(value) && Number.isFinite(Date.parse(value)) && new Date(Date.parse(value)).toISOString().slice(0, 19) === value.slice(0, 19); }
function micros(stamp: string) { const [seconds, fraction = ''] = stamp.slice(0, -1).split('.');return BigInt(Date.parse(seconds + 'Z')) * 1000n + BigInt(fraction.padEnd(6, '0')); }
export function parseStartupConfiguration(value: unknown, environment: 'LOCAL' | 'TEST'): StartupConfiguration {
  const v = object(value, ['scope', 'environment', 'rollout', 'capturedAt', 'observedAt', 'access', 'flags', 'coverage']);
  if (v.scope !== 'CURRENT_DEPLOYMENT_STARTUP' || v.environment !== environment || !['LOCAL', 'TEST'].includes(environment) || v.rollout !== 'SANDBOX' || v.access !== 'READ_ONLY_RESTART_REQUIRED' || !utc(v.capturedAt) || !utc(v.observedAt) || micros(v.observedAt) < micros(v.capturedAt) || !Array.isArray(v.flags) || v.flags.length !== 8) return fail();
  const coverage = object(v.coverage, ['configurationVersions', 'changeApprovals', 'scheduledRollouts', 'runtimeHealth']);
  if (Object.entries(coverage).some(([key, status]) => status !== (key === 'runtimeHealth' ? 'NOT_INFERRED' : 'SOURCE_NOT_IMPLEMENTED'))) return fail();
  const flags = v.flags.map((raw, index): ConfigurationFlag => {
    const flag = object(raw, ['key', 'owner', 'schema', 'sensitivity', 'configuredEnabled']), key = configurationKeys[index], owner = index === 7 ? 'merchant' : 'identity';
    if (flag.key !== key || flag.owner !== owner || flag.schema !== 'BOOLEAN' || flag.sensitivity !== 'NON_SECRET_OPERATIONAL_METADATA' || typeof flag.configuredEnabled !== 'boolean') return fail();
    return { key, owner, schema: 'BOOLEAN', sensitivity: 'NON_SECRET_OPERATIONAL_METADATA', configuredEnabled: flag.configuredEnabled };
  });
  return { environment, capturedAt: v.capturedAt, observedAt: v.observedAt, flags };
}
