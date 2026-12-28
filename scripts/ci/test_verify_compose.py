"""Portable verification condition fixtures, never a genuine Compose/runtime PASS."""
import contextlib
import copy
import importlib.util
import io
import json
import re
from pathlib import Path
import types
import unittest
from unittest.mock import patch

_spec = importlib.util.spec_from_file_location('portable_compose_verification', Path(__file__).resolve().parents[1] / 'dev/verify-compose.py')
compose = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(compose)


class PortableMigrationInventoryTests(unittest.TestCase):
    def setUp(self):
        self.scripts = sorted(p.name for p in (compose.ROOT / 'app/backend/src/main/resources/db/migration').glob('V*.sql'))
        self.assertEqual(89, len(self.scripts))
        self.assertEqual(1, self.scripts.count('V76__linehaul_incident_handling.sql'))
        self.assertEqual(1, self.scripts.count('V77__linehaul_actual_network_reroute.sql'))
        self.assertEqual(1, self.scripts.count('V78__linehaul_reroute_producer.sql'))
        self.assertEqual(1, self.scripts.count('V79__linehaul_reroute_approval_and_routing.sql'))
        self.assertEqual(1, self.scripts.count('V80__native_linehaul_explicit_route_reads.sql'))
        self.assertEqual(1, self.scripts.count('V81__legacy_linehaul_route_projection_guards.sql'))
        self.assertEqual(1, self.scripts.count('V82__version_bound_linehaul_handover.sql'))
        self.assertEqual(1, self.scripts.count('V83__version_bound_linehaul_transport.sql'))
        self.assertEqual(1, self.scripts.count('V84__version_bound_linehaul_receiving.sql'))
        self.assertEqual(1, self.scripts.count('V85__preserve_unfinished_carrier_final_network_guard.sql'))
        self.assertEqual(1, self.scripts.count('V86__routed_destination_physical_read.sql'))
        self.assertEqual(1, self.scripts.count('V87__scope_linehaul_planning_legacy_reroute_guard.sql'))
        self.assertEqual(1, self.scripts.count('V88__pickup_slot_and_request_revisions.sql'))
        self.assertEqual(1, self.scripts.count('V89__pickup_assignment_and_collection.sql'))
        self.assertEqual(1, self.scripts.count('V90__pickup_receiving.sql'))
        self.assertEqual(1, self.scripts.count('V91__cod_booking_and_collection.sql'))
        self.facts = {'postgresVersion': '180006', 'migrationCount': 89, 'migrationFailureCount': 0,
                      'migrations': [{'script': name} for name in self.scripts], 'loginOwnedDomainTables': 0,
                      'operatorFlags': {'super': False, 'createRole': False, 'createDb': False, 'bypassRls': False, 'replication': False},
                      'operatorMemberships': [{'role': 'elogistics_local_admin_operator', 'inherit': True, 'set': False, 'admin': False}],
                      'runtimeControlSystem': False, 'operatorControlSystem': False, 'operatorPrivateRelationAccess': 0,
                      'realmState': 'INACTIVE', 'accounts': 0, 'applicationGrants': 0, 'adminEnvironmentBound': True,
                      'staffEnvironmentBound': True, 'envBindReceipts': 1, 'envBindAudit': 1}

    def verify(self, facts, bad_headers=False, detached=None, admin_capacity=False):
        def run(command, **kwargs):
            self.assertEqual(['fixture-docker', 'compose', '-p', 'guard-fixture'], command[:4])
            args = command[4:]
            if admin_capacity:
                self.assertEqual(['-f', 'compose.yaml', '-f', 'infra/local/compose.admin-capacity.yaml'], args[:4])
                args = args[4:]
            if args[:2] == ['run', '--rm']:
                out = json.dumps({'database': 'argopost_admin_uat_000000000001', 'deploymentId': 'guard-fixture'})
            elif args[:3] == ['exec', '-T', 'postgres']:
                self.assertTrue(kwargs['input'].startswith('BEGIN READ ONLY;'))
                self.assertTrue(kwargs['input'].rstrip().endswith('COMMIT;'))
                out = json.dumps(facts)
            elif args[:2] == ['exec', '-T'] and args[3:] == ['readlink', '/proc/self/ns/net']:
                self.assertIn(args[2], ('backend', 'mail', 'scanner'))
                out = 'net:[22]' if args[2] == detached else 'net:[11]'
            elif args == ['ps', '--format', 'json']:
                out = '\n'.join(json.dumps({'Service': name, 'State': 'running', 'Health': 'healthy'}) for name in ('postgres', 'backend', 'web', 'mail', 'scanner'))
            elif args[:3] == ['exec', '-T', 'web']:
                status = 401 if args[-1].endswith('/api/v1/customer-auth/me') else 200
                out = 'HTTP/1.1 ' + str(status) + ' fixture\nCache-Control: no-store\nX-Content-Type-Options: nosniff\nReferrer-Policy: no-referrer\n'
                if bad_headers:
                    out += 'Cache-Control: no-store\n'
            else:
                self.fail('Unexpected verifier command')
            return types.SimpleNamespace(returncode=0, stdout=out)
        output = io.StringIO()
        with patch.object(compose, 'docker_path', return_value='fixture-docker'), patch.object(compose.subprocess, 'run', side_effect=run), contextlib.redirect_stdout(output):
            code = compose.main('guard-fixture', admin_capacity)
        return code, json.loads(output.getvalue())

    def test_java_finite_reviewed_baseline_matches_exact_source_and_portable_stream(self):
        source = (compose.ROOT / 'app/backend/src/test/java/com/elogistic/backend/testsupport/ReviewedMigrationBaseline.java').read_text(encoding='utf-8')
        literal = source.split('VERSIONS = List.of(', 1)[1].split(');', 1)[0]
        actual = re.findall(r'"([0-9]+(?:\.[0-9]+)?)"', literal)
        versions = [re.fullmatch(r'V([0-9]+(?:[._][0-9]+)?)__.+\.sql', name).group(1).replace('_', '.') for name in self.scripts]
        self.assertEqual(len(actual), len(set(actual)))
        self.assertEqual(sorted(versions, key=lambda v: tuple(map(int, v.split('.')))), actual)
        self.assertEqual(89, len(actual))

    def test_current_reviewed_inventory_passes_without_weakening_other_gates(self):
        code, result = self.verify(self.facts)
        self.assertEqual(0, code)
        self.assertEqual('PASS', result['verification'])
        self.assertTrue(result['scriptsMatchSource'] and result['operatorBoundary'] and result['healthPass'] and result['responseHeadersPass'] and result['noAutomaticAccounts'])

    def test_seven_permission_overlay_is_explicit_and_keeps_exact_inventory(self):
        facts = copy.deepcopy(self.facts)
        self.assertEqual(1, self.verify(facts, admin_capacity=True)[0])
        facts['migrations'].append({'script': 'V117__local_admin_seven_permission_capacity.sql'})
        facts['migrationCount'] += 1
        self.assertEqual(1, self.verify(facts)[0])
        self.assertEqual(0, self.verify(facts, admin_capacity=True)[0])
        facts['migrations'][-1]['script'] = 'V96_3__persistent_admin_seven_permission_capacity.sql'
        self.assertEqual(1, self.verify(facts, admin_capacity=True)[0])

    def test_healthy_companions_on_stale_loopback_fail_verification(self):
        for service in ('mail', 'scanner', 'backend'):
            with self.subTest(service=service):
                code, result = self.verify(self.facts, detached=service)
                self.assertEqual(1, code)
                self.assertFalse(result['sharedLoopback'])
                self.assertFalse(result['healthPass'])

    def test_old_missing_or_unknown_future_migration_count_fails_closed(self):
        for count in (73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 90):
            with self.subTest(count=count):
                facts = copy.deepcopy(self.facts)
                facts['migrationCount'] = count
                self.assertEqual(1, self.verify(facts)[0])

    def test_same_count_renamed_duplicate_or_failed_migration_cannot_pass(self):
        for mutation in ('renamed', 'duplicate', 'failed'):
            with self.subTest(mutation=mutation):
                facts = copy.deepcopy(self.facts)
                if mutation == 'renamed':
                    facts['migrations'][0]['script'] = 'V999__not_a_source_migration.sql'
                elif mutation == 'duplicate':
                    facts['migrations'][0]['script'] = facts['migrations'][1]['script']
                else:
                    facts['migrationFailureCount'] = 1
                self.assertEqual(1, self.verify(facts)[0])

    def test_existing_privilege_ownership_binding_and_header_checks_stay_strict(self):
        for field, value in [('loginOwnedDomainTables', 1), ('operatorPrivateRelationAccess', 1), ('runtimeControlSystem', True), ('operatorControlSystem', True), ('adminEnvironmentBound', False), ('staffEnvironmentBound', False), ('envBindAudit', 2)]:
            with self.subTest(field=field):
                facts = copy.deepcopy(self.facts)
                facts[field] = value
                self.assertEqual(1, self.verify(facts)[0])
        self.assertEqual(1, self.verify(self.facts, bad_headers=True)[0])


if __name__ == '__main__':
    unittest.main()
