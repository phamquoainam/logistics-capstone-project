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


class BiaReviewDiagnosticTests(unittest.TestCase):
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
            self.assertEqual({'SAFE_FAILURE_KINDS', 'SAFE_BROWSER_FAILURES', 'SAFE_MAVEN_PROGRESS'}, set(records))
            self.assertEqual(3, len(run.stdout.splitlines()))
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


if __name__ == '__main__':
    unittest.main()
