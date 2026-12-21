import importlib.util
import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('classify_failures', Path(__file__).with_name('classify-failures.py'))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class SafeFailureClassificationTests(unittest.TestCase):

    def test_notice_failure_exposes_only_exact_case_literal_kind_and_allowed_source_line(self):
        name = 'com.elogistic.backend.demo.PostgresTestcontainersTests'
        method = 'shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency'
        frame = 'at com.elogistic.backend.workflow.internal.web.ShipmentNoticePersistencePostgresCases.retainedConsumerSqlBindings(ShipmentNoticePersistencePostgresCases.java:207)'
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory); suite = ET.Element('testsuite')
            error = ET.SubElement(ET.SubElement(suite, 'testcase', classname=name, name=method), 'error', message='NOTICE_SOURCE_UNAVAILABLE private@example.invalid Bearer secret')
            error.text = 'private resource and SQL\n    ' + frame
            ET.ElementTree(suite).write(source / 'TEST-notice.xml')
            result = module.classify(source, {name: [method]})
            self.assertEqual({'suite': name, 'test': method, 'kind': 'NOTICE_SOURCE_UNAVAILABLE',
                'location': {'source': 'ShipmentNoticePersistencePostgresCases.java', 'line': 207}}, result['cases'][0])
            for private in ('private', 'example.invalid', 'Bearer', 'secret', 'resource', 'SQL', 'at com.'):
                self.assertNotIn(private, json.dumps(result))

    def test_notice_context_rejects_foreign_case_frame_or_out_of_range_line(self):
        name = 'com.elogistic.backend.demo.PostgresTestcontainersTests'
        method = 'shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency'
        frame = 'at com.elogistic.backend.workflow.internal.web.ShipmentNoticePersistencePostgresCases.initialOwnerReadScope(ShipmentNoticePersistencePostgresCases.java:154)'
        self.assertEqual({}, module.notice_failure_context('foreign.Suite', method, 'NOTICE_SOURCE_UNAVAILABLE', frame))
        self.assertEqual({}, module.notice_failure_context(name, 'otherCase', 'NOTICE_SOURCE_UNAVAILABLE', frame))
        for invalid in (frame.replace(':154', ':0'), frame.replace(':154', ':451'), frame.replace('.initialOwnerReadScope(', '.unknown('), frame + ' private@example.invalid', frame.replace('(ShipmentNoticePersistence', '(Foreign')):
            self.assertEqual({}, module.notice_failure_context(name, method, 'arbitrary-private-message', invalid))
        self.assertEqual({}, module.notice_failure_context(name, method, 'FOREIGN_NOTICE_SOURCE_UNAVAILABLE_SUFFIX', ''))


    def test_network_failure_exposes_only_case_bound_owning_source_line(self):
        name = module.BIA_SUITE
        method = 'networkGenuineHttpsRegistryLifecycle'
        frame = ('at com.elogistic.backend.identity.internal.infrastructure.'
                 'NetworkHttpsRuntime.browser(NetworkHttpsRuntime.java:170)')
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            suite = ET.Element('testsuite')
            error = ET.SubElement(ET.SubElement(suite, 'testcase', classname=name, name=method),
                                  'failure', type='AssertionError', message='private@example.invalid Bearer secret')
            error.text = 'private response\n    ' + frame
            ET.ElementTree(suite).write(source / 'TEST-network.xml')
            result = module.classify(source, {name: [method]})
            self.assertEqual({'source': 'NetworkHttpsRuntime.java', 'line': 170}, result['cases'][0]['location'])
            self.assertEqual('ASSERTION', result['cases'][0]['kind'])
            for value in ('private', 'example.invalid', 'Bearer', 'secret', 'response', 'at com.'):
                self.assertNotIn(value, json.dumps(result))
        for invalid in (frame.replace(':170', ':999'), frame.replace(':170', ':0'),
                        frame.replace('.browser(', '.unknown('), frame.replace('(NetworkHttpsRuntime.', '(Other.'),
                        frame + ' injected-private-value'):
            self.assertIsNone(module.network_failure_location(name, method, invalid))
        self.assertIsNone(module.network_failure_location('foreign.Suite', method, frame))
        self.assertIsNone(module.network_failure_location(name, 'otherCase', frame))

    def test_known_error_kind_never_publishes_message_stack_or_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            suite = ET.Element('testsuite')
            case = ET.SubElement(suite, 'testcase', classname='known.Suite', name='knownCase')
            error = ET.SubElement(case, 'error', message='secret-app-password; customer@example.invalid')
            error.text = 'org.postgresql.util.PSQLException: ERROR: out of shared memory\nBearer private-token'
            ET.SubElement(suite, 'system-out').text = 'credential-value'
            ET.ElementTree(suite).write(source / 'TEST-known.xml')
            result = module.classify(source, {'known.Suite': ['knownCase']})
            self.assertEqual([{'suite': 'known.Suite', 'test': 'knownCase', 'kind': 'PG_SHARED_MEMORY'}], result['cases'])
            rendered = json.dumps(result)
            for value in ('secret-app-password', 'customer@example.invalid', 'private-token', 'credential-value', 'PSQLException'):
                self.assertNotIn(value, rendered)

    def test_unknown_case_or_error_cannot_smuggle_diagnostic_values(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            suite = ET.Element('testsuite')
            for name in ('knownCase', 'unapproved-secret-token'):
                ET.SubElement(ET.SubElement(suite, 'testcase', classname='known.Suite', name=name), 'error').text = 'arbitrary-private-text'
            ET.ElementTree(suite).write(source / 'TEST-known.xml')
            result = module.classify(source, {'known.Suite': ['knownCase']})
            self.assertEqual('UNCLASSIFIED', result['cases'][0]['kind'])
            self.assertEqual(1, result['unknown_cases'])
            self.assertNotIn('unapproved-secret-token', json.dumps(result))
            self.assertNotIn('arbitrary-private-text', json.dumps(result))

    def test_malformed_or_oversize_input_is_bounded_and_not_echoed(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            (source / 'TEST-invalid.xml').write_text('<secret-invalid')
            (source / 'TEST-large.xml').write_bytes(b'private' * 20)
            result = module.classify(source, {}, max_file_bytes=100)
            self.assertEqual(2, result['unavailable_reports'])
            self.assertEqual([], result['cases'])

    def test_resource_and_sql_error_kinds_are_finite(self):
        for message, expected in [
            ('TEST_DATABASE_STILL_CONNECTED', 'TEST_DATABASE_IN_USE'),
            ('TEST_DATABASE_OWNER_CHANGED', 'TEST_DATABASE_OWNER_CHANGED'),
            ('No space left on device', 'DISK_FULL'),
            ('remaining connection slots are reserved', 'PG_CONNECTION_LIMIT'),
            ('too many clients already', 'PG_CONNECTION_LIMIT'),
            ('canceling statement due to lock timeout', 'PG_LOCK_TIMEOUT'),
            ('ERROR: permission denied for relation private-name', 'PG_PERMISSION'),
            ('deadlock detected', 'PG_DEADLOCK'),
            ('Test timeout of 25000ms exceeded.', 'TEST_TIMEOUT'),
        ]:
            self.assertEqual(expected, module.kind(message))

    def test_browser_stage_is_literal_case_bound_and_never_exposes_private_values(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory); suite = ET.Element('testsuite')
            name = module.BIA_SUITE; method = 'biaRealHttpsCustomerApplicationToBusinessStation'
            error = ET.SubElement(ET.SubElement(suite, 'testcase', classname=name, name=method), 'failure',
                type='org.opentest4j.AssertionFailedError', message='BIA_SAFE_STAGE_BUSINESS_SCAN_ACCEPTANCE private-token@example.invalid')
            error.text = 'Bearer hidden-proof; original request and password must stay private'
            ET.ElementTree(suite).write(source / 'TEST-bia.xml')
            result = module.classify(source, {name: [method]})
            self.assertEqual('BIA_STAGE_BUSINESS_SCAN_ACCEPTANCE', result['cases'][0]['kind'])
            for secret in ('private-token', 'example.invalid', 'hidden-proof', 'password', 'Bearer'):
                self.assertNotIn(secret, json.dumps(result))
        for text in ('BIA_SAFE_STAGE_PRIVATE_TOKEN', 'BIA_SAFE_STAGE_REVIEW BIA_SAFE_STAGE_APPROVAL', 'BIA_SAFE_CHECK_UNKNOWN'):
            self.assertEqual('ASSERTION', module.bounded_browser_kind(name, method, text, 'ASSERTION'))
        self.assertEqual('ASSERTION', module.bounded_browser_kind('other.Suite', method, 'BIA_SAFE_STAGE_REVIEW', 'ASSERTION'))
        self.assertEqual('ASSERTION', module.bounded_browser_kind(name, 'otherCase', 'BIA_SAFE_STAGE_REVIEW', 'ASSERTION'))
        self.assertEqual('PG_PERMISSION', module.bounded_browser_kind(name, method, 'BIA_SAFE_STAGE_REVIEW', 'PG_PERMISSION'))
        self.assertEqual('BIA_CHECK_SMTP_MESSAGES', module.bounded_browser_kind(name, method, 'BIA_SAFE_CHECK_SMTP_MESSAGES', 'ASSERTION'))


class PrivateBrowserDiagnosticTests(unittest.TestCase):
    def test_operations_admission_exports_only_fixed_enum_and_known_source_frame(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'operations-admission-safe.txt').write_text(
                'SERVICE_UNAVAILABLE com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake:123,private-token@example.invalid\n'
                'private-secret com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake:123\n'
                'OTHER com.elogistic.backend.orders.internal.infrastructure.UnknownPrivateClass:22\n', encoding='ascii')
            result = module.operations_failure_locations(root)
            self.assertEqual({'cases': [{'code': 'SERVICE_UNAVAILABLE', 'locations': [{'source': 'JdbcStationIntake.java', 'line': 123}]}], 'unavailable': 0}, result)
            for value in ('private', 'token', 'example.invalid', 'UnknownPrivateClass', 'com.elogistic'):
                self.assertNotIn(value, json.dumps(result))
            (root / 'operations-admission-safe.txt').write_bytes(b'x' * 65537)
            self.assertEqual(1, module.operations_failure_locations(root)['unavailable'])

    def test_operations_and_network_browser_failures_keep_http_numbers_without_private_text(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for prefix, sources in [('operations-browser-', module._OPERATIONS_SOURCES), ('network-https-', module._NETWORK_SOURCES)]:
                name = next(iter(sources)); source, filename = sources[name]
                directory = root / (prefix + 'owned');directory.mkdir()
                (directory / 'safe-browser-results.json').write_text(json.dumps({'cases': [{'name': name, 'status': 'failed'}]}))
                (directory / 'browser-private-diagnostics.json').write_text(json.dumps([{'name': name, 'errors': [{'message': 'Expected: 200\nReceived: 503\nBearer private-token', 'stack': 'at /private/' + filename + ':98:2'}]}]))
            result = module.browser_failures(root)
            self.assertEqual({'NETWORK', 'OPERATIONS'}, {case['source'] for case in result['cases']})
            for case in result['cases']:
                self.assertEqual(98, case['line']);self.assertEqual({'expected': 200, 'received': 503}, case['httpComparison'])
            for value in ('Bearer', 'private', 'token', '/private'):
                self.assertNotIn(value, json.dumps(result))

    def test_cli_emits_each_safe_record_once_without_private_fields(self):
        import subprocess
        import sys
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root)
            run = subprocess.run([sys.executable, module.__file__, '--source', str(root), '--browser-private', str(root)], capture_output=True, text=True, check=False)
            self.assertEqual(0, run.returncode, run.stderr)
            self.assertEqual(1, run.stdout.count('SAFE_FAILURE_KINDS '))
            self.assertEqual(1, run.stdout.count('SAFE_BROWSER_FAILURES '))
            for secret in ('private-token', 'password', 'proof', 'example.invalid'):
                self.assertNotIn(secret, run.stdout)

    def fixture(self, root, status='failed', message='strict mode violation Bearer private-token', stack='at /owned/runtime-tests/admin-governance.spec.ts:52:138'):
        directory = root / 'admin-browser-owned';directory.mkdir()
        name = next(iter(module._BROWSER_SOURCES))
        (directory / 'safe-browser-results.json').write_text(json.dumps({'cases': [{'name': name, 'status': status}]}), encoding='utf-8')
        (directory / 'browser-private-diagnostics.json').write_text(json.dumps([{'name': name, 'errors': [{'message': message, 'stack': stack, 'snippet': 'password proof email@example.invalid', 'location': {'file': '/private/account-identifier'}}]}]), encoding='utf-8')
        return directory

    def test_dashboard_failures_report_only_fixed_case_labels_and_safe_source_lines(self):
        spec = Path(__file__).resolve().parents[2] / 'app/frontend/web/runtime-tests/admin-dashboard.spec.ts'
        names = [line.split("'")[1] for line in spec.read_text(encoding='utf-8').splitlines() if line.startswith("test('")]
        labels = ['DASHBOARD_ACTIVATION', 'DASHBOARD_COUNTS', 'DASHBOARD_KPI', 'DASHBOARD_VIEWPORT',
                  'DASHBOARD_LOGOUT', 'DASHBOARD_DETAIL']
        self.assertEqual(len(labels), len(names))
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            directory = self.fixture(root)
            cases = [{'name': name, 'status': 'failed'} for name in names + [names[0] + ' private']]
            errors = [{'message': 'strict mode violation private-token',
                       'stack': 'at /private/runtime-tests/admin-dashboard.spec.ts:52:8'}]
            (directory / 'safe-browser-results.json').write_text(json.dumps({'cases': cases}), encoding='utf-8')
            (directory / 'browser-private-diagnostics.json').write_text(
                json.dumps([{'name': case['name'], 'errors': errors} for case in cases]), encoding='utf-8')
            self.assertEqual({'cases': [{'source': label, 'kind': 'STRICT_SELECTOR', 'status': 'failed', 'line': 52}
                                       for label in labels], 'unavailable': 0}, module.browser_failures(root))


    def test_fixed_labels_source_line_and_status_never_publish_private_fields(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root)
            result = module.browser_failures(root)
            self.assertEqual({'source': 'GOVERNANCE', 'status': 'failed', 'kind': 'STRICT_SELECTOR', 'line': 52}, result['cases'][0])
            for secret in ('Bearer', 'private-token', 'password', 'proof', 'email', 'account-identifier', '/owned', 'snippet'):
                self.assertNotIn(secret, json.dumps(result))

    def test_timeout_and_http_status_are_bounded_and_foreign_source_is_not_trusted(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root, 'timedOut', 'Test timeout of 60000ms\nExpected: 200\nReceived: 503\nsecret: 123456', 'other.spec.ts:99:1')
            case = module.browser_failures(root)['cases'][0]
            self.assertEqual('TEST_TIMEOUT', case['kind']);self.assertIsNone(case['line'])
            self.assertEqual({'expected': 200, 'received': 503}, case['httpComparison'])
            self.assertNotIn('123456', json.dumps(case))

    def test_unknown_names_malformed_and_oversize_reports_fail_closed(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);directory = self.fixture(root)
            p = directory / 'safe-browser-results.json'
            p.write_text(json.dumps({'cases': [{'name': 'secret@example.invalid', 'status': 'failed'}]}), encoding='utf-8')
            self.assertEqual([], module.browser_failures(root)['cases'])
            p.write_text('[]', encoding='utf-8');self.assertEqual(1, module.browser_failures(root)['unavailable'])
            p.write_bytes(b'x' * (512 * 1024 + 1));self.assertEqual(1, module.browser_failures(root)['unavailable'])
            self.assertEqual(1, module.browser_failures(root / 'missing')['unavailable'])


class NetworkBrowserObservationTests(unittest.TestCase):
    def fixture(self, root, name, *, status='failed', stack='', message='Bearer private-token secret@example.invalid'):
        child = root / 'network-https-owned';child.mkdir()
        report = child / 'safe-browser-results.json'
        diagnostic = child / 'browser-private-diagnostics.json'
        report.write_text(json.dumps({'cases': [{'name': name, 'status': status, 'fixture': 'private-identity'}]}), encoding='utf-8')
        diagnostic.write_text(json.dumps([{'name': name, 'errors': [{'message': message, 'stack': stack, 'snippet': 'private-payload'}]}]), encoding='utf-8')
        return report, diagnostic

    def test_network_known_scenarios_keep_helper_and_caller_without_private_values(self):
        expected = ('READ_ONLY', 'WRITER', 'PUBLIC')
        self.assertEqual(set(module._NETWORK_SOURCES), set(module._NETWORK_SCENARIOS))
        for name, scenario in zip(module._NETWORK_SOURCES, expected):
            with self.subTest(scenario=scenario), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary)
                stack = chr(10).join((r'at save (C:\private\runtime-tests\network.spec.ts:67:2)',
                                      'at /private/network.spec.ts:94:1'))
                self.fixture(root, name, stack=stack)
                result = module.browser_failures(root)
                case = result['cases'][0]
                self.assertEqual(scenario, case['scenario'])
                self.assertEqual([67, 94], case['observedLines'])
                self.assertIsNone(case['line'])
                self.assertEqual('ASSERTION_OR_OTHER', case['kind'])
                for private in (name, 'private-token', 'example.invalid', 'private-identity', 'private-payload', '/private', 'C:'):
                    self.assertNotIn(private, json.dumps(result))

    def test_network_observation_rejects_foreign_malformed_and_nontext_stacks(self):
        name = next(iter(module._NETWORK_SOURCES))
        invalid = ('at /private/foreign.spec.ts:94:2', 'at /private/network.spec.ts:0:2',
                   'at /private/network.spec.ts:2001:2', 'at /private/network.spec.ts:94:0',
                   'at /private/network.spec.ts:94:2 injected-value', {'stack': 'private-token'})
        for stack in invalid:
            with self.subTest(stack=stack), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary)
                self.fixture(root, name, stack=stack, message='network.spec.ts:123:1 Bearer private-token')
                case = module.browser_failures(root)['cases'][0]
                self.assertEqual([], case['observedLines'])
                self.assertIsNone(case['line'])
                self.assertNotIn('private-token', json.dumps(case))

    def test_network_observations_are_deduplicated_and_bounded_without_guessing(self):
        repeated = chr(10).join(('at /owned/network.spec.ts:98:2', 'at /owned/network.spec.ts:98:4'))
        self.assertEqual([98], module._network_observation_lines([{'stack': repeated}]))
        eight = chr(10).join('at /owned/network.spec.ts:' + str(line) + ':2' for line in range(1, 9))
        self.assertEqual(list(range(1, 9)), module._network_observation_lines([{'stack': eight}]))
        self.assertEqual([], module._network_observation_lines([{'stack': eight + chr(10) + 'at /owned/network.spec.ts:9:2'}]))

        helper = 'at /private/network-coverage-recovery.ts:12:3'
        caller = 'at /private/network.spec.ts:94:2'
        self.assertEqual([94], module._network_observation_lines([{'stack': helper + chr(10) + caller}]))
        self.assertEqual([], module._network_observation_lines([{'stack': helper}]))
        self.assertEqual([], module._network_observation_lines([{'stack': eight + chr(10) + helper}]))
        for bad in ('at /private/network-coverage-recovery.ts:0:3',
                    'at /private/network-coverage-recovery.ts:2001:3',
                    'at /private/network-coverage-recovery.ts:12:0',
                    'at /private/network-coverage-recovery.ts:12:3 secret-token'):
            self.assertEqual([], module._network_observation_lines([{'stack': caller + chr(10) + bad}]))
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root, next(iter(module._NETWORK_SOURCES)), stack=helper + chr(10) + caller)
            case = module.browser_failures(root)['cases'][0]
            self.assertEqual([94], case['observedLines']);self.assertEqual(94, case['line'])
            for private in ('network-coverage-recovery', '/private', 'private-token', 'example.invalid'):
                self.assertNotIn(private, json.dumps(case))

    def test_network_pass_unknown_title_and_input_files_do_not_create_or_change_outcomes(self):
        known = next(iter(module._NETWORK_SOURCES))
        for name, status, count in ((known, 'passed', 0), ('private-token@example.invalid', 'failed', 0), (known, 'failed', 1)):
            with self.subTest(status=status, count=count), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary)
                files = self.fixture(root, name, status=status, stack='at /owned/network.spec.ts:98:2')
                before = [path.read_bytes() for path in files]
                result = module.browser_failures(root)
                self.assertEqual(count, len(result['cases']))
                if count:
                    self.assertEqual('failed', result['cases'][0]['status'])
                self.assertEqual(before, [path.read_bytes() for path in files])


class CustomerStationDiagnosticTests(unittest.TestCase):
    name = 'station staff scans all parcel labels and atomically accepts custody with visible Personal tracking'
    first, last = module._customer_station_fence()
    line = first + min(40, last - first)

    def fixture(self, root, *, prefix='customer-browser-', name=None, status='failed',
                message='Bearer private-token secret@example.invalid',
                stack=None):
        stack = f'at /private/runtime-tests/customer-entry.spec.ts:{self.line}:12' if stack is None else stack
        child = root / (prefix + 'owned');child.mkdir()
        name = self.name if name is None else name
        (child / 'safe-browser-results.json').write_text(json.dumps({'cases': [{'name': name, 'status': status}]}), encoding='utf-8')
        (child / 'browser-private-diagnostics.json').write_text(json.dumps([{'name': name, 'errors': [
            {'message': message, 'stack': stack, 'snippet': 'secret-cookie proof-url',
             'location': {'file': '/private/secret-identity', 'line': 640}}]}]), encoding='utf-8')
        return child

    facility = 'merchant facilities persist real site-bound parcel preparation and internal handover without Carrier acceptance'

    def test_facility_failure_uses_only_its_own_source_and_closed_stage(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            spec = Path(__file__).resolve().parents[2] / 'app/frontend/web/runtime-tests/customer-entry.spec.ts'
            lines = spec.read_text(encoding='utf-8').splitlines()
            line, = [i for i, text in enumerate(lines, 1) if "stage('MERCHANT_TOOLS_LABELS')" in text]
            child = self.fixture(root, name=self.facility, stack=f'at /private/customer-entry.spec.ts:{line}:12',
                                 message='Expected: 200\nReceived: 503\nBearer private-token')
            (child / 'facility-stage.json').write_text('{"stage":"MERCHANT_TOOLS_LABELS"}', encoding='utf-8')
            (child / 'station-page-private.json').write_text('{"phase":"FIRST_SCAN"}', encoding='utf-8')
            self.assertEqual({'cases': [{'source': 'CUSTOMER_FACILITY', 'status': 'failed',
                'kind': 'ASSERTION_OR_OTHER', 'line': line, 'stage': 'MERCHANT_TOOLS_LABELS'}],
                'unavailable': 0}, module.browser_failures(root))

    def test_facility_rejects_foreign_lines_unknown_stages_and_similar_titles(self):
        for observation in ('{"stage":"private-token"}', '{"stage":"SITE_FORM","extra":1}',
                            '{"stage":["SITE_FORM"]}', '{"stage":"DONE"}', '[]', '{', 'x' * 4097):
            with self.subTest(observation=observation[:30]), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary)
                child = self.fixture(root, name=self.facility)  # default stack line is in the Station case
                (child / 'facility-stage.json').write_text(observation, encoding='utf-8')
                self.assertEqual([{'source': 'CUSTOMER_FACILITY', 'status': 'failed',
                    'kind': 'ASSERTION_OR_OTHER', 'line': None}], module.browser_failures(root)['cases'])
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root, name=self.facility + ' private-token')
            self.assertEqual([], module.browser_failures(root)['cases'])

    def test_literal_station_case_has_only_finite_labels_and_one_stack_line(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root)
            result = module.browser_failures(root)
            self.assertEqual({'cases': [{'source': 'CUSTOMER_STATION', 'status': 'failed',
                                        'kind': 'ASSERTION_OR_OTHER', 'line': self.line}], 'unavailable': 0}, result)
            for secret in ('Bearer', 'private-token', 'example.invalid', 'secret-cookie', 'proof-url', '/private', 'snippet', 'secret-identity'):
                self.assertNotIn(secret, json.dumps(result))

    def test_customer_suite_timeout_survives_when_no_case_reports_failure(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            child = root / 'customer-browser-fixture-private-token'
            child.mkdir()
            path = child / 'safe-browser-results.json'
            path.write_text(json.dumps({'status': 'timedout', 'passed': 21, 'failed': 0,
                'cases': [{'name': 'fixture-secret-email', 'status': 'passed', 'errors': 0}] * 21,
                'diagnostics': 'fixture-secret-payload'}), encoding='utf-8')
            result = module.browser_failures(root)
            self.assertEqual({'cases': [], 'unavailable': 0, 'customerSuiteTimeouts': 1}, result)
            self.assertNotIn('fixture-secret', json.dumps(result))
            self.assertNotIn('fixture-private-token', json.dumps(result))

    def test_suite_timeout_does_not_infer_from_other_statuses_or_suites(self):
        for prefix, status in (('customer-browser-', 'passed'), ('customer-browser-', 'timedOut'),
                               ('customer-browser-', 'interrupted'), ('customer-browser-', None),
                               ('customer-browser-', 'timedout private-token'), ('network-https-', 'timedout')):
            with self.subTest(prefix=prefix, status=status), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary)
                child = root / (prefix + 'owned')
                child.mkdir()
                (child / 'safe-browser-results.json').write_text(json.dumps(
                    {'status': status, 'cases': []}), encoding='utf-8')
                self.assertEqual({'cases': [], 'unavailable': 0}, module.browser_failures(root))

    def test_last_entered_station_phase_is_finite_and_does_not_publish_private_context(self):
        phases = ('LABEL_READ', 'SESSION', 'CONTEXT', 'FIRST_SCAN', 'FIRST_SCAN_RECOVERY',
                  'SECOND_SCAN', 'ACCEPT', 'ACCEPT_RECOVERY', 'RELOAD', 'LOGOUT', 'TRACKING', 'ANALYTICS')
        for phase in phases:
            with self.subTest(phase=phase), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root)
                path = child / 'station-page-private.json'
                path.write_text(json.dumps({'phase': phase, 'path': '/private/shipment-secret',
                    'headings': ['secret-cookie'], 'alerts': ['private-token']}), encoding='utf-8')
                before = path.read_bytes();case = module.browser_failures(root)['cases'][0]
                self.assertEqual(phase, case['lastEnteredPhase']);self.assertEqual(before, path.read_bytes())
                for secret in ('shipment-secret', 'secret-cookie', 'private-token', '/private'):
                    self.assertNotIn(secret, json.dumps(case))

    def test_station_cleanup_observation_is_finite_and_redacts_private_context(self):
        for cleanup in ('NOT_STARTED', 'STARTED', 'COMPLETED'):
            for step in ('NOT_STARTED', 'CURRENT_AUTH', 'SUBMIT', 'RESPONSE', 'REVOKED_AUTH', 'LOGIN_VIEW', 'COMPLETE'):
                for failed in (False, True):
                    with self.subTest(cleanup=cleanup, step=step, failed=failed), tempfile.TemporaryDirectory() as temporary:
                        root = Path(temporary);child = self.fixture(root)
                        path = child / 'station-page-private.json'
                        path.write_text(json.dumps({'phase': 'LOGOUT', 'cleanupState': cleanup,
                            'logoutStep': step, 'operationFailed': failed, 'path': '/private/shipment-secret',
                            'headings': ['secret-cookie'], 'alerts': ['private-token']}), encoding='utf-8')
                        before = path.read_bytes();case = module.browser_failures(root)['cases'][0]
                        self.assertEqual('LOGOUT', case['lastEnteredPhase'])
                        self.assertEqual(cleanup, case['contextCleanupState']);self.assertEqual(step, case['logoutStep'])
                        self.assertIs(failed, case['operationFailed']);self.assertEqual(before, path.read_bytes())
                        for secret in ('shipment-secret', 'secret-cookie', 'private-token', '/private'):
                            self.assertNotIn(secret, json.dumps(case))

    def test_invalid_or_partial_station_cleanup_metadata_fails_closed(self):
        valid = {'phase': 'LOGOUT', 'cleanupState': 'STARTED', 'logoutStep': 'SUBMIT', 'operationFailed': False}
        invalid = [dict(valid, cleanupState='private-token'), dict(valid, cleanupState=[]),
            dict(valid, logoutStep='SUBMIT\nprivate-token'), dict(valid, logoutStep=None),
            dict(valid, operationFailed=1), dict(valid, operationFailed='private-token'),
            dict(valid, extra='private-token')]
        invalid += [{key: value for key, value in valid.items() if key != omitted}
                    for omitted in ('cleanupState', 'logoutStep', 'operationFailed')]
        for payload in invalid:
            with self.subTest(payload=payload), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root)
                (child / 'station-page-private.json').write_text(json.dumps(payload), encoding='utf-8')
                case = module.browser_failures(root)['cases'][0]
                for key in ('lastEnteredPhase', 'contextCleanupState', 'logoutStep', 'operationFailed'):
                    self.assertNotIn(key, case)
                self.assertNotIn('private-token', json.dumps(case))

    def test_invalid_station_phase_cannot_expand_diagnostic_output(self):
        for value in (None, [], {}, {'phase': None}, {'phase': []}, {'phase': 'private-token'},
                      {'phase': 'ACCEPT', 'extra': 'private-token'}, {'phase': 'ACCEPT\nprivate-token'}):
            with self.subTest(value=value), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root)
                (child / 'station-page-private.json').write_text(json.dumps(value), encoding='utf-8')
                case = module.browser_failures(root)['cases'][0]
                self.assertNotIn('lastEnteredPhase', case);self.assertNotIn('private-token', json.dumps(case))
        for payload in ('[', 'x' * 4097):
            with self.subTest(payloadLength=len(payload)), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root)
                (child / 'station-page-private.json').write_text(payload, encoding='utf-8')
                self.assertNotIn('lastEnteredPhase', module.browser_failures(root)['cases'][0])

    def test_station_phase_never_creates_a_failure_for_an_unapproved_case_or_status(self):
        for options in ({'status': 'passed'}, {'status': 'skipped'}, {'name': self.name + ' other'},
                        {'prefix': 'network-https-'}, {'prefix': 'admin-browser-'}):
            with self.subTest(options=options), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root, **options)
                (child / 'station-page-private.json').write_text('{"phase":"ACCEPT"}', encoding='utf-8')
                self.assertEqual([], module.browser_failures(root)['cases'])

    def test_stack_formats_boundaries_and_finite_status_kinds(self):
        for stack, expected in (
            (f'at C:\\private\\customer-entry.spec.ts:{self.first}:1', self.first),
            (f'at Object.<anonymous> (file:///private/customer-entry.spec.ts:{self.last}:9)', self.last),
            (f'\x1b[31m  at customer-entry.spec.ts:{self.line}:12\x1b[0m\n    at /other/customer-entry.spec.ts:{self.line}:20', self.line),
            (f'at /private/customer-entry.spec.ts:{self.line}:12\n at /runtime/helper.js:1:1', self.line),
        ):
            with self.subTest(stack=stack), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);self.fixture(root, stack=stack, status='timedOut', message='Test timeout of 25000ms exceeded')
                case = module.browser_failures(root)['cases'][0]
                self.assertEqual(expected, case['line']);self.assertEqual('TEST_TIMEOUT', case['kind'])
                self.assertEqual('timedOut', case['status'])
        for message, expected in (('strict mode violation', 'STRICT_SELECTOR'), ('TimeoutError', 'ACTION_TIMEOUT'),
                                  ('SecurityError', 'SECURITY_ORIGIN'), ('unrecognized private message', 'ASSERTION_OR_OTHER')):
            with tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);self.fixture(root, message=message, status='interrupted')
                self.assertEqual(expected, module.browser_failures(root)['cases'][0]['kind'])

    def test_wrong_case_status_and_directory_do_not_gain_a_station_label(self):
        for options in ({'name': self.name + ' secret'}, {'name': next(iter(module._BROWSER_SOURCES))},
                        {'prefix': 'admin-browser-'}, {'prefix': 'unapproved-browser-'},
                        {'status': 'passed'}, {'status': 'skipped'}, {'status': 'secret-status'}):
            with self.subTest(options=options), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);self.fixture(root, **options)
                self.assertEqual([], module.browser_failures(root)['cases'])

    def test_foreign_ambiguous_out_of_range_and_malformed_frames_have_null_line(self):
        valid = f'at /private/customer-entry.spec.ts:{self.line}:12'
        for stack in (
            f'at /private/other.spec.ts:{self.line}:12',
            f'at /private/foreign-customer-entry.spec.ts:{self.line}:12',
            f'at /private/customer-entry.spec.ts:{self.first - 1}:12',
            f'at /private/customer-entry.spec.ts:{self.last + 1}:12',
            valid + f'\n at /private/customer-entry.spec.ts:{self.line + 1}:1',
            valid + f'\n at /private/other.spec.ts:{self.line}:12',
            valid + '\n at /private/helper.ts:1:1',
            valid + f'\n at /private/customer-entry.spec.ts:{self.last + 1}:12',
            valid + '\n at /private/customer-entry.spec.ts:99999:12',
            valid + f'\n at /private/customer-entry.spec.ts:{self.line}:0',
            valid + '\n at helper.ts',
            valid + '\n at customer-entry.spec.ts',
            valid + '\n at helper.tsx',
            f'private text customer-entry.spec.ts:{self.line}:12', '',
        ):
            with self.subTest(stack=stack), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);self.fixture(root, stack=stack, message=valid)
                self.assertIsNone(module.browser_failures(root)['cases'][0]['line'])

    def test_only_matching_error_stacks_can_supply_the_line(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child = self.fixture(root, stack='')
            path = child / 'browser-private-diagnostics.json'
            diagnostics = json.loads(path.read_text())
            diagnostics.append({'name': 'foreign case', 'errors': [{'stack': f'at customer-entry.spec.ts:{self.line}:1'}]})
            path.write_text(json.dumps(diagnostics), encoding='utf-8')
            self.assertIsNone(module.browser_failures(root)['cases'][0]['line'])

    def test_no_customer_http_comparison_even_at_http_assertion_line(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root, stack='at customer-entry.spec.ts:598:1',
                message='Expected: 200\nReceived: 503\nExpected: 123456\npassword=private-token')
            case = module.browser_failures(root)['cases'][0]
            self.assertEqual({'source', 'status', 'kind', 'line'}, set(case))
            self.assertNotIn('123456', json.dumps(case));self.assertNotIn('httpComparison', case)

    def test_malformed_oversize_and_nonstring_customer_inputs_fail_closed(self):
        for target, value in (
            ('safe-browser-results.json', '['),
            ('safe-browser-results.json', json.dumps({'cases': [{}] * 101})),
            ('browser-private-diagnostics.json', '['),
            ('browser-private-diagnostics.json', json.dumps([{'errors': []}] * 21)),
            ('browser-private-diagnostics.json', json.dumps([{'name': self.name, 'errors': [{}] * 21}])),
            ('browser-private-diagnostics.json', json.dumps([{'name': self.name, 'errors': [{'message': {'private': 'secret'}}]}])),
            ('browser-private-diagnostics.json', json.dumps([{'name': self.name, 'errors': [{'stack': ['private-token']}]}])),
            ('safe-browser-results.json', 'x' * (512 * 1024 + 1)),
            ('browser-private-diagnostics.json', 'x' * (512 * 1024 + 1)),
        ):
            with self.subTest(target=target), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child = self.fixture(root)
                (child / target).write_text(value, encoding='utf-8')
                result = module.browser_failures(root)
                self.assertEqual([], result['cases']);self.assertGreater(result['unavailable'], 0)
                self.assertNotIn('private-token', json.dumps(result));self.assertNotIn('secret', json.dumps(result))

    def test_customer_inputs_keep_existing_directory_and_case_budgets(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for index in range(65):
                holder = root / str(index);holder.mkdir()
                child = self.fixture(holder)
                child.rename(root / ('customer-browser-' + str(index).zfill(3)))
            result = module.browser_failures(root)
            self.assertEqual(20, len(result['cases']));self.assertEqual(1, result['unavailable'])

    def test_symlinked_customer_reports_and_directories_are_not_followed(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child = self.fixture(root)
            target = root / 'private.json';path = child / 'browser-private-diagnostics.json';path.replace(target)
            try:
                path.symlink_to(target)
            except OSError:
                self.skipTest('Host denies symlink creation; Linux and existing refusal checks remain required')
            result = module.browser_failures(root)
            self.assertEqual([], result['cases']);self.assertGreater(result['unavailable'], 0)
            path.unlink();target.replace(path)
            moved = root / 'outside';child.rename(moved);child.symlink_to(moved, target_is_directory=True)
            self.assertEqual([], module.browser_failures(root)['cases'])

    def test_existing_admin_result_is_unchanged_in_a_mixed_private_directory(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);PrivateBrowserDiagnosticTests().fixture(root)
            before = module.browser_failures(root)['cases']
            self.fixture(root, message='Expected: 200\nReceived: 503')
            after = module.browser_failures(root)['cases']
            self.assertEqual(before, after[:1]);self.assertEqual(2, len(after))
            self.assertNotIn('httpComparison', after[1])

    def test_cli_emits_existing_records_once_and_keeps_private_values_private(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);self.fixture(root)
            run = subprocess.run([sys.executable, '-B', module.__file__, '--source', str(root),
                                  '--browser-private', str(root)], capture_output=True, text=True, check=False)
            self.assertEqual(0, run.returncode);self.assertEqual('', run.stderr)
            records = [line.split(' ', 1) for line in run.stdout.splitlines()]
            self.assertEqual(['SAFE_FAILURE_KINDS', 'SAFE_BROWSER_FAILURES', 'SAFE_OPERATIONS_FAILURES', 'SAFE_MAVEN_PROGRESS'], [key for key, _ in records])
            self.assertEqual({'cases': [], 'unavailable': 0}, json.loads(dict(records)['SAFE_OPERATIONS_FAILURES']))
            self.assertEqual('CUSTOMER_STATION', json.loads(records[1][1])['cases'][0]['source'])
            for secret in ('private-token', 'example.invalid', 'proof-url', 'secret-cookie', str(root)):
                self.assertNotIn(secret, run.stdout)

    def test_line_fence_matches_the_real_unchanged_station_case(self):
        path = Path(module.__file__).resolve().parents[2] / 'app/frontend/web/runtime-tests/customer-entry.spec.ts'
        lines = path.read_text(encoding='utf-8').splitlines()
        self.assertTrue(lines[self.first - 1].startswith("test('" + self.name + "',"))
        self.assertEqual('});', lines[self.last - 1])
        self.assertEqual((self.first, self.last), module._customer_station_fence_lines(lines))


    def test_source_fence_tracks_insertions_without_adjacent_case_expansion(self):
        begin = "test('" + self.name + "', async () => {"
        source = ["test('foreign', () => {", '});', '', begin, '  actual();', '});', '', "test('next', () => {", '});']
        self.assertEqual((4, 6), module._customer_station_fence_lines(source))
        self.assertEqual((41, 43), module._customer_station_fence_lines(['// unrelated insertion'] * 37 + source))

    def test_missing_ambiguous_or_unclosed_source_cannot_supply_a_line(self):
        begin = "test('" + self.name + "', async () => {"
        for lines in ([], ['foreign'], [begin, '  missing close'], [begin, "test('foreign', () => {", '});'],
                      [begin, '});', begin, '});'], ['// oversized'] * 4096 + [begin, '});']):
            with self.subTest(lines=len(lines)):
                self.assertIsNone(module._customer_station_fence_lines(lines))
        with patch.object(module, '_customer_station_fence', return_value=None):
            self.assertIsNone(module._customer_station_line([{'stack': f'at customer-entry.spec.ts:{self.line}:12'}]))


class BiaReviewDiagnosticTests(unittest.TestCase):
    def test_business_return_exports_only_closed_step_and_http_results(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            child, _ = self.fixture(root)
            path = child / 'safe-business-return.json'
            self.assertNotIn('businessReturn', module.browser_failures(root)['cases'][0])
            for step in ('NAVIGATE', 'UNPAID', 'OPEN_TRACKING', 'STATION_EVENT', 'VERIFIED'):
                requests = [{'source': s, 'ms': i, 'status': 503 if i == 3 else 200}
                            for i, s in enumerate(('SESSION', 'SHIPMENT', 'PREPARATION', 'MANAGEMENT'))]
                path.write_text(json.dumps(dict(step=step, requests=requests, elapsedMs=1234)), encoding='utf-8')
                report = module.browser_failures(root)
                self.assertEqual(0, report['unavailable'])
                self.assertEqual({'step': step, 'responses': [
                    {'source': r['source'], 'status': r['status']} for r in requests]},
                    report['cases'][0]['businessReturn'])
                self.assertNotIn('1234', json.dumps(report))

    def test_bad_business_return_does_not_leak_or_hide_the_browser_failure(self):
        event = dict(source='SESSION', ms=1, status=200)
        data = dict(step='UNPAID', requests=[event], elapsedMs=42)
        private = 'token@example.invalid'
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            child, _ = self.fixture(root)
            path = child / 'safe-business-return.json'
            for bad in [dict(data, url=private), dict(data, step=private), dict(data, elapsedMs=True),
                        dict(data, requests=[event] * 25), dict(data, requests=[event, dict(event, ms=0)]),
                        'x' * 4097, None, *[dict(data, requests=[dict(event, **change)]) for change in (
                            dict(source=private), dict(url=private), dict(ms=False), dict(ms=43),
                            dict(status=True), dict(status=600), dict(status=private))]]:
                path.write_text(json.dumps(bad), encoding='utf-8')
                report = module.browser_failures(root)
                self.assertEqual(1, report['unavailable'])
                self.assertEqual('failed', report['cases'][0]['status'])
                self.assertIn('review', report['cases'][0])
                self.assertNotIn('businessReturn', report['cases'][0])
                self.assertNotIn(private, json.dumps(report))

    def fixture(self, root):
        child = root / 'admin-core-browser-owned';child.mkdir()
        name = 'Customer submission through independent review activates real Organization and reconciles Dashboard Work and Audit'
        (child / 'safe-browser-results.json').write_text(json.dumps({'cases': [{'name': name, 'status': 'failed'}]}), encoding='utf-8')
        (child / 'browser-private-diagnostics.json').write_text(json.dumps([{'name': name, 'errors': [{'message': 'private-token@example.invalid', 'stack': 'Bearer secret'}]}]), encoding='utf-8')
        data = {'schema': 1, 'correlation': 'diag_' + 'a' * 32, 'step': 'REVIEW_COMPLETE',
                'assertion': 'REVIEW_COMPLETE_HTTP', 'expected': 200, 'actual': 503,
                'cleanup': 'CLOSED', 'events': [{'step': 'REVIEW_COMPLETE', 'operation': 'REVIEW',
                  'status': 503, 'code': 'SERVICE_UNAVAILABLE', 'state': 'UNDER_REVIEW', 'version': 3}]}
        (child / 'safe-core-review.json').write_text(json.dumps(data), encoding='utf-8')
        return child, data

    def test_review_emits_only_exact_bounded_schema_and_harness(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child, data = self.fixture(root)
            harness = {'schema': 1, 'correlation': data['correlation'], 'setup': 'HOST_STARTED', 'browser': 'EXITED', 'exitCode': 1,
                       'resources': ['APPROVAL_READ_LOCK_BUSY', 'APPROVAL_BLOCKED_BY_ADMIN_SESSION', 'APPROVAL_BLOCKED_BY_IDENTITY_SESSION']}
            (child / 'safe-core-harness.json').write_text(json.dumps(harness), encoding='utf-8')
            result = module.browser_failures(root)
            self.assertEqual(data, result['cases'][0]['review'])
            self.assertEqual(harness, result['cases'][0]['harness'])
            self.assertEqual(0, result['unavailable'])
            self.assertNotIn('private-token', json.dumps(result));self.assertNotIn('Bearer', json.dumps(result))

    def test_resource_reasons_are_finite_and_reject_payloads(self):
        for resources in (['Bearer private-token'], ['APPROVAL_SQL_password@example.invalid'], ['APPROVAL_BLOCKED_BY_private@example.invalid'], ['APPROVAL_READ_LOCK_BUSY'] * 9, 'APPROVAL_READ_LOCK_BUSY'):
            with tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child, data = self.fixture(root)
                harness = {'schema': 1, 'correlation': data['correlation'], 'setup': 'HOST_STARTED', 'browser': 'EXITED', 'exitCode': 1, 'resources': resources}
                (child / 'safe-core-harness.json').write_text(json.dumps(harness), encoding='utf-8')
                result = module.browser_failures(root);self.assertNotIn('harness', result['cases'][0]);self.assertGreater(result['unavailable'], 0)
                self.assertNotIn('private-token', json.dumps(result));self.assertNotIn('example.invalid', json.dumps(result))

    def test_invalid_or_sensitive_review_values_fail_closed_without_losing_failure(self):
        mutations = [lambda d: d.update(secret='password@example.invalid'),
            lambda d: d.update(step='Bearer secret'), lambda d: d.update(correlation='application-id'),
            lambda d: d.update(expected=True), lambda d: d.update(actual=999),
            lambda d: d.update(assertion='private request'), lambda d: d.update(cleanup='cookie'),
            lambda d: d['events'][0].update(state='private merchant'),
            lambda d: d['events'][0].update(version=True), lambda d: d['events'][0].update(version=-1),
            lambda d: d['events'][0].update(code='TOKEN_VALUE'),
            lambda d: d['events'][0].update(payload='private-token'),
            lambda d: d.update(events=d['events'] * 17)]
        for mutate in mutations:
            with self.subTest(mutate=mutate), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child, data = self.fixture(root);mutate(data)
                (child / 'safe-core-review.json').write_text(json.dumps(data), encoding='utf-8')
                result = module.browser_failures(root)
                self.assertEqual(1, len(result['cases']))
                self.assertNotIn('review', result['cases'][0]);self.assertGreater(result['unavailable'], 0)
                for secret in ('password', 'merchant', 'TOKEN_VALUE', 'private-token', 'Bearer'):
                    self.assertNotIn(secret, json.dumps(result))

    def test_bad_harness_and_foreign_source_cannot_publish_review(self):
        for harness in ({'schema': 1, 'correlation': 'diag_' + 'b' * 32, 'setup': 'HOST_STARTED', 'browser': 'EXITED', 'exitCode': 1},
                        {'schema': 1, 'correlation': 'diag_' + 'a' * 32, 'setup': 'HOST_STARTED', 'browser': 'EXITED', 'exitCode': True}):
            with tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary);child, _ = self.fixture(root)
                (child / 'safe-core-harness.json').write_text(json.dumps(harness), encoding='utf-8')
                result = module.browser_failures(root);self.assertNotIn('review', result['cases'][0]);self.assertGreater(result['unavailable'], 0)
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child, _ = self.fixture(root)
            name = 'genuine HTTPS SYSTEM reviewer uses scoped queue, immutable facts and current PG18 checklist'
            (child / 'safe-browser-results.json').write_text(json.dumps({'cases': [{'name': name, 'status': 'failed'}]}), encoding='utf-8')
            (child / 'browser-private-diagnostics.json').write_text(json.dumps([{'name': name, 'errors': []}]), encoding='utf-8')
            self.assertNotIn('review', module.browser_failures(root)['cases'][0])

    def test_oversize_and_symlink_cannot_publish_review(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child, _ = self.fixture(root)
            (child / 'safe-core-review.json').write_bytes(b'x' * 8193)
            result = module.browser_failures(root);self.assertNotIn('review', result['cases'][0]);self.assertGreater(result['unavailable'], 0)
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);child, _ = self.fixture(root)
            target = root / 'private.json';(child / 'safe-core-review.json').replace(target)
            try: (child / 'safe-core-review.json').symlink_to(target)
            except OSError: return  # Windows may deny creating links; other negative cases still run.
            result = module.browser_failures(root);self.assertNotIn('review', result['cases'][0]);self.assertGreater(result['unavailable'], 0)


class MavenProgressDiagnosticTests(unittest.TestCase):
    inventory = {'known.FirstSuite': ['firstCase'], 'known.SecondSuite': ['secondCase']}

    @staticmethod
    def start(suite):
        return f'[INFO] Running {suite}\n'.encode('ascii')

    @staticmethod
    def complete(suite):
        return f'[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.002 s -- in {suite}\n'.encode('ascii')

    def observe(self, data, inventory=None):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            (root / 'maven.log').write_bytes(data)
            return module.maven_progress(root, self.inventory if inventory is None else inventory)

    def test_known_tail_observations_do_not_claim_test_pass_or_cause(self):
        result = self.observe(self.start('known.FirstSuite') + self.complete('known.FirstSuite') + self.start('known.SecondSuite'))
        self.assertEqual('AVAILABLE', result['availability'])
        self.assertEqual('OBSERVED', result['reason'])
        self.assertEqual('TAIL_OBSERVATION_ONLY', result['scope'])
        self.assertEqual('known.SecondSuite', result['lastStartedSuite'])
        self.assertEqual('known.FirstSuite', result['lastCompletedSuite'])
        self.assertEqual((2, 1), (result['observedStarts'], result['observedCompletions']))
        self.assertEqual(['known.SecondSuite'], result['pendingKnownSuites'])
        self.assertEqual(1, result['pendingKnownCount'])
        self.assertNotIn('PASS', json.dumps(result))
        self.assertNotIn('cause', result)

    def test_unknown_and_adversarial_lines_cannot_publish_private_data_or_markers(self):
        invalid = [
            b'[INFO] Running secret.person@example.invalid\n',
            b'Bearer token-canary [INFO] Running known.FirstSuite\n',
            b'[INFO] Running known.FirstSuite password=secret-canary\n',
            b'[INFO] Running known.FirstSuiteExtra\n',
            b'[INFO] Running known.FirstSuite\rBearer secret-canary\n',
            b'[INFO] Running known.FirstSuite\x00\n',
            b'\x1b]0;secret-canary\x07[INFO] Running known.FirstSuite\n',
            b'\xff[INFO] Running known.FirstSuite\n',
            self.complete('unknown.SecretSuite'),
            self.complete('known.FirstSuite').replace(b'Failures: 0', b'Failures: 3'),
            self.complete('known.FirstSuite').replace(b'Tests run: 2', b'Tests run: -2'),
            self.complete('known.FirstSuite').replace(b'1.002 s', b'NaN s'),
            self.complete('known.FirstSuite').replace(b' -- in', b' secret-canary -- in'),
            self.complete('known.FirstSuite').rstrip(b'\n') + b' Bearer token-canary\n',
        ]
        for data in invalid:
            with self.subTest(data=data):
                result = self.observe(data)
                self.assertEqual(0, result['observedStarts'])
                self.assertEqual(0, result['observedCompletions'])
                rendered = json.dumps(result)
                for secret in ('secret-canary', 'token-canary', 'example.invalid', 'SecretSuite', 'Bearer'):
                    self.assertNotIn(secret, rendered)

    def test_only_sgr_and_crlf_are_normalized(self):
        data = b'\x1b[34m[INFO]\x1b[0m Running \x1b[1mknown.FirstSuite\x1b[0m\r\n'
        data += self.complete('known.FirstSuite').replace(b'[INFO]', b'\x1b[31m[ERROR]\x1b[0m').replace(b' s --', b' s <<< FAILURE! --')
        result = self.observe(data)
        self.assertEqual((1, 1), (result['observedStarts'], result['observedCompletions']))
        self.assertEqual([], result['pendingKnownSuites'])
        self.assertNotIn('PASS', json.dumps(result))

    def test_incomplete_eof_and_first_tail_boundary_are_discarded(self):
        result = self.observe(self.start('known.FirstSuite') + self.start('known.SecondSuite').rstrip(b'\n'))
        self.assertEqual('known.FirstSuite', result['lastStartedSuite'])
        self.assertEqual(1, result['observedStarts'])
        tail = self.start('known.FirstSuite') + self.start('known.SecondSuite')
        with patch.object(module, 'MAVEN_MAX_READ_BYTES', len(tail)):
            result = self.observe(b'private-prefix' + tail)
        self.assertTrue(result['tailTruncated'])
        self.assertEqual(1, result['observedStarts'])
        self.assertEqual(['known.SecondSuite'], result['pendingKnownSuites'])

    def test_actual_file_reads_are_bounded_and_only_tail_is_observed(self):
        requested = []
        real_fdopen = module.os.fdopen

        class TrackingStream:
            def __init__(self, stream): self.stream = stream
            def __enter__(self): return self
            def __exit__(self, *args): self.stream.close()
            def fileno(self): return self.stream.fileno()
            def seek(self, offset): return self.stream.seek(offset)
            def read(self, count):
                requested.append(count)
                return self.stream.read(count)

        data = self.start('known.FirstSuite') + b'x' * module.MAVEN_MAX_READ_BYTES + b'\n' + self.start('known.SecondSuite')
        with patch.object(module.os, 'fdopen', side_effect=lambda *args: TrackingStream(real_fdopen(*args))):
            result = self.observe(data)
        self.assertEqual([module.MAVEN_MAX_READ_BYTES], requested)
        self.assertTrue(result['tailTruncated'])
        self.assertEqual(1, result['observedStarts'])
        self.assertEqual(['known.SecondSuite'], result['pendingKnownSuites'])

    def test_oversize_file_is_rejected_without_opening_or_reading(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            with (root / 'maven.log').open('wb') as stream:
                stream.truncate(module.MAVEN_MAX_FILE_BYTES + 1)
            with patch.object(module.os, 'open') as opened:
                result = module.maven_progress(root, self.inventory)
            opened.assert_not_called()
            self.assertEqual('FILE_LIMIT', result['reason'])

    def test_empty_or_long_line_input_is_not_a_success_or_unbounded_record(self):
        for data in (b'', b'private-canary' * module.MAVEN_MAX_LINE_BYTES + b'\n'):
            result = self.observe(data)
            self.assertEqual('NO_KNOWN_MARKERS', result['reason'])
            self.assertEqual(0, result['observedStarts'])
            self.assertNotIn('private-canary', json.dumps(result))

    def test_marker_budget_never_claims_unobserved_later_completion(self):
        data = self.start('known.FirstSuite') * (module.MAVEN_MAX_MARKERS + 1) + self.complete('known.FirstSuite')
        self.assertLess(len(data), module.MAVEN_MAX_READ_BYTES)
        result = self.observe(data)
        self.assertEqual(module.MAVEN_MAX_MARKERS, result['observedStarts'])
        self.assertTrue(result['markersTruncated'])
        self.assertIsNone(result['lastCompletedSuite'])
        self.assertEqual(['known.FirstSuite'], result['pendingKnownSuites'])

    def test_pending_suites_and_serialized_output_have_explicit_bounds(self):
        inventory = {('known.Suite' + str(i).zfill(3)).ljust(256, 'X'): ['case'] for i in range(module.MAVEN_MAX_SUITES)}
        result = self.observe(b''.join(self.start(name) for name in inventory), inventory)
        self.assertEqual(module.MAVEN_MAX_SUITES, result['pendingKnownCount'])
        self.assertEqual(module.MAVEN_MAX_PENDING, len(result['pendingKnownSuites']))
        self.assertTrue(result['pendingTruncated'])
        self.assertTrue(set(result['pendingKnownSuites']) <= set(inventory))
        self.assertLessEqual(len(json.dumps(result, sort_keys=True).encode('ascii')), module.MAVEN_MAX_OUTPUT_BYTES)

    def test_invalid_inventory_never_opens_a_private_file_or_echoes_keys(self):
        for inventory in ({}, {'private@example.invalid': []}, {'known.' + 'X' * 257: []},
                          {f'known.Suite{i}': [] for i in range(module.MAVEN_MAX_SUITES + 1)}):
            with patch.object(module, '_read_maven_tail') as read:
                result = module.maven_progress(Path('unused'), inventory)
            read.assert_not_called()
            self.assertEqual('INVALID_INVENTORY', result['reason'])
            self.assertNotIn('example.invalid', json.dumps(result))

    def test_missing_nonregular_and_unsafe_paths_are_unavailable(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            self.assertEqual('MISSING_INPUT', module.maven_progress(root / 'missing', self.inventory)['reason'])
            self.assertEqual('MISSING_INPUT', module.maven_progress(root, self.inventory)['reason'])
            (root / 'maven.log').mkdir()
            with patch.object(module.os, 'open') as opened:
                self.assertEqual('UNSAFE_INPUT', module.maven_progress(root, self.inventory)['reason'])
            opened.assert_not_called()
            self.assertEqual('UNSAFE_INPUT', module.maven_progress(root / 'maven.log' / '..', self.inventory)['reason'])

    def test_reparse_and_nonregular_entries_are_rejected_before_open(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            (root / 'maven.log').write_bytes(self.start('known.FirstSuite'))
            original_lstat = Path.lstat
            for mode, attributes in ((stat.S_IFLNK, 0), (stat.S_IFIFO, 0), (stat.S_IFREG, 0x400)):
                def changed(path, *args, **kwargs):
                    if path == root / 'maven.log':
                        return SimpleNamespace(st_mode=mode, st_file_attributes=attributes)
                    return original_lstat(path, *args, **kwargs)
                with patch.object(Path, 'lstat', changed), patch.object(module.os, 'open') as opened:
                    result = module.maven_progress(root, self.inventory)
                opened.assert_not_called()
                self.assertEqual('UNSAFE_INPUT', result['reason'])
            def junction(path, *args, **kwargs):
                if path == root:
                    return SimpleNamespace(st_mode=stat.S_IFDIR, st_file_attributes=0x400)
                return original_lstat(path, *args, **kwargs)
            with patch.object(Path, 'lstat', junction), patch.object(module.os, 'open') as opened:
                result = module.maven_progress(root, self.inventory)
            opened.assert_not_called()
            self.assertEqual('UNSAFE_INPUT', result['reason'])

    def test_actual_symlinks_are_not_followed(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            private = root / 'private';private.mkdir()
            (private / 'maven.log').write_bytes(self.start('known.FirstSuite'))
            link = root / 'linked'
            try:
                link.symlink_to(private, target_is_directory=True)
            except OSError:
                self.skipTest('Host denies symlink creation; mocked reparse/refusal coverage still executes')
            self.assertEqual('UNSAFE_INPUT', module.maven_progress(link, self.inventory)['reason'])
            child = root / 'input';child.mkdir()
            (child / 'maven.log').symlink_to(private / 'maven.log')
            self.assertEqual('UNSAFE_INPUT', module.maven_progress(child, self.inventory)['reason'])
            (private / 'nested').mkdir()
            self.assertEqual('UNSAFE_INPUT', module.maven_progress(link / 'nested', self.inventory)['reason'])

    def test_hardlinked_log_is_not_read(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            path = root / 'maven.log';path.write_bytes(self.start('known.FirstSuite'))
            os.link(path, root / 'other')
            with patch.object(module.os, 'open') as opened:
                result = module.maven_progress(root, self.inventory)
            opened.assert_not_called()
            self.assertEqual('UNSAFE_INPUT', result['reason'])

    def test_io_and_unexpected_diagnostic_errors_never_echo_exception(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            (root / 'maven.log').write_bytes(self.start('known.FirstSuite'))
            for error, reason in ((PermissionError('password=canary@example.invalid'), 'IO_ERROR'),
                                  (RuntimeError('Bearer token-canary'), 'DIAGNOSTIC_UNAVAILABLE')):
                with patch.object(module.os, 'open', side_effect=error):
                    result = module.maven_progress(root, self.inventory)
                self.assertEqual(reason, result['reason'])
                for secret in ('password', 'example.invalid', 'Bearer', 'token-canary'):
                    self.assertNotIn(secret, json.dumps(result))

    def test_opened_handle_replacement_is_rejected_before_read(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            path = root / 'maven.log';path.write_bytes(self.start('known.FirstSuite'))
            info = path.stat()
            replacement = SimpleNamespace(st_mode=info.st_mode, st_nlink=1, st_dev=info.st_dev, st_ino=info.st_ino + 1)
            with patch.object(module.os, 'fstat', return_value=replacement):
                result = module.maven_progress(root, self.inventory)
            self.assertEqual('UNSAFE_INPUT', result['reason'])

    def test_cli_preserves_old_records_and_exit_while_adding_one_finite_record(self):
        spec = importlib.util.spec_from_file_location('actual_inventory', Path(module.__file__).with_name('verify-reports.py'))
        reports = importlib.util.module_from_spec(spec);spec.loader.exec_module(reports)
        suite = next(iter(reports.REQUIRED))
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            (root / 'maven.log').write_bytes(self.start(suite) + b'Bearer secret-canary person@example.invalid\n')
            run = subprocess.run([sys.executable, '-B', module.__file__, '--source', str(root), '--browser-private', str(root)], capture_output=True, text=True, check=False)
            self.assertEqual(0, run.returncode, run.stderr)
            records = dict(line.split(' ', 1) for line in run.stdout.splitlines())
            self.assertEqual({'SAFE_FAILURE_KINDS', 'SAFE_BROWSER_FAILURES', 'SAFE_OPERATIONS_FAILURES', 'SAFE_MAVEN_PROGRESS'}, set(records))
            self.assertEqual({'cases': [], 'unavailable': 0}, json.loads(records['SAFE_OPERATIONS_FAILURES']))
            self.assertEqual(4, len(run.stdout.splitlines()))
            self.assertEqual(module.classify(root, reports.REQUIRED), json.loads(records['SAFE_FAILURE_KINDS']))
            self.assertEqual(module.browser_failures(root), json.loads(records['SAFE_BROWSER_FAILURES']))
            self.assertEqual(suite, json.loads(records['SAFE_MAVEN_PROGRESS'])['lastStartedSuite'])
            self.assertEqual('', run.stderr)
            for secret in ('secret-canary', 'person@example.invalid', 'Bearer', str(root)):
                self.assertNotIn(secret, run.stdout)
            run = subprocess.run([sys.executable, '-B', module.__file__, '--source', str(root)], capture_output=True, text=True, check=False)
            self.assertEqual(0, run.returncode)
            self.assertEqual(1, len(run.stdout.splitlines()))
            self.assertNotIn('SAFE_MAVEN_PROGRESS', run.stdout)



class MavenPreReportObservationTests(unittest.TestCase):
    def observe(self, data):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary).resolve();(root/'maven.log').write_bytes(data)
            return module.maven_progress(root, {'known.Suite': ['case']})

    def test_compile_and_test_compile_headers_are_closed_phase_markers(self):
        for plugin, goal, phase in [('compiler','compile','MAIN_COMPILE'),('maven-compiler-plugin','testCompile','TEST_COMPILE'),('surefire','test','UNIT_TEST_BOOTSTRAP'),('resources','testResources','TEST_RESOURCES')]:
            data=f'[INFO] --- {plugin}:3.15.0:{goal} (default-goal) @ backend ---\n[ERROR] COMPILATION ERROR :\n'.encode()
            result=self.observe(data);observation=result['buildObservation']
            self.assertEqual('NO_KNOWN_MARKERS',result['reason']);self.assertEqual(0,result['observedStarts'])
            self.assertEqual(phase,observation['lastObservedPhase']);self.assertEqual(['COMPILATION_FAILURE'],observation['failureMarkers'])
            self.assertFalse(observation['rootCauseEstablished'])

    def test_private_dependency_error_only_emits_closed_categories(self):
        canaries=['https://user:secret@private.invalid/repo','Bearer-private-token','private@example.invalid','C:/private/filename','+84901234567']
        data=('[ERROR] Could not resolve dependencies '+ ' '.join(canaries)+' status code: 429, reason phrase: private\n').encode()
        result=self.observe(data);serialized=json.dumps(result);observation=result['buildObservation']
        self.assertEqual(['DEPENDENCY_RESOLUTION'],observation['failureMarkers']);self.assertEqual(['HTTP_RATE_LIMITED'],observation['transportMarkers'])
        for canary in canaries:self.assertNotIn(canary,serialized)
        self.assertNotIn('retry',serialized.lower());self.assertFalse(observation['rootCauseEstablished'])

    def test_resolver_http_status_spelling_emits_only_closed_transport(self):
        for code, expected in [(401, 'HTTP_UNAUTHORIZED'), (403, 'HTTP_FORBIDDEN'),
                               (429, 'HTTP_RATE_LIMITED'), (503, 'HTTP_SERVER_ERROR')]:
            with self.subTest(code=code):
                data = ('[ERROR] Non-resolvable parent POM: Could not transfer artifact '
                        'https://private.invalid/repo?password=fixture-secret, '
                        f'HTTP Status: {code}\n').encode('ascii')
                result = self.observe(data)
                observation = result['buildObservation']
                self.assertEqual(['DEPENDENCY_RESOLUTION', 'PROJECT_MODEL'], observation['failureMarkers'])
                self.assertEqual([expected], observation['transportMarkers'])
                self.assertFalse(observation['rootCauseEstablished'])
                self.assertNotIn('fixture-secret', json.dumps(result))
                self.assertNotIn('private.invalid', json.dumps(result))

    def test_resolver_http_status_requires_associated_error_marker(self):
        for line in (b'[INFO] Could not transfer artifact, HTTP Status: 429\n',
                     b'[ERROR] unrelated output, HTTP Status: 429\n',
                     b'[ERROR] Could not transfer artifact, HTTP Status: 4299\n'):
            with self.subTest(line=line):
                result = self.observe(line)
                self.assertEqual([], result['buildObservation']['transportMarkers'])

    def test_unknown_incomplete_oversize_and_non_maven_text_never_infer_cause(self):
        for data in [b'',b'[INFO] Could not transfer artifact status code: 429\n',b'[ERROR] private unknown failure\n',b'[ERROR] COMPILATION ERROR',b'[ERROR] '+b'x'*module.MAVEN_MAX_LINE_BYTES+b' COMPILATION ERROR\n',b'\xff[ERROR] COMPILATION ERROR\n']:
            observation=self.observe(data)['buildObservation']
            self.assertEqual('UNKNOWN',observation['lastObservedPhase']);self.assertEqual([],observation['failureMarkers']);self.assertEqual([],observation['transportMarkers'])

    def test_suite_progress_keeps_existing_schema_and_does_not_claim_pre_report_failure(self):
        result=self.observe(b'[INFO] --- compiler:3.15.0:testCompile (default-goal) @ backend ---\n[INFO] Running known.Suite\n')
        self.assertEqual('OBSERVED',result['reason']);self.assertEqual('known.Suite',result['lastStartedSuite']);self.assertNotIn('buildObservation',result)

    def test_ansi_crlf_and_multiple_error_markers_remain_bounded_observations(self):
        data=b'\x1b[31m[INFO] --- maven-compiler-plugin:3.15.0:testCompile (default-goal) @ backend ---\x1b[0m\r\n[ERROR] Failed to execute goal: Compilation failure\n[ERROR] Could not transfer artifact: PKIX path building failed\n'
        result=self.observe(data);observation=result['buildObservation']
        self.assertEqual('TEST_COMPILE',observation['lastObservedPhase']);self.assertEqual(['COMPILATION_FAILURE','DEPENDENCY_RESOLUTION','PLUGIN_EXECUTION'],observation['failureMarkers']);self.assertEqual(['TLS_FAILURE'],observation['transportMarkers'])
        self.assertLessEqual(len(json.dumps(result).encode()),module.MAVEN_MAX_OUTPUT_BYTES)


if __name__ == '__main__':
    unittest.main()
