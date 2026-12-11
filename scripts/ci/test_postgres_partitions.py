from contextlib import redirect_stdout
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET


spec = importlib.util.spec_from_file_location(
    'pg_partitions', Path(__file__).with_name('postgres-partitions.py'))
PARTITIONS = importlib.util.module_from_spec(spec)
spec.loader.exec_module(PARTITIONS)


def methods(inventory):
    return {(suite, test) for suite, tests in inventory.items() for test in tests}


class PostgresPartitionTests(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix='pg-partition-test-')
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.primary = self.root / 'primary'
        self.identity = self.root / 'identity'
        self.output = self.root / 'combined'

    def write_reports(self, lane, *, remove=None, extra=None, unexpected_skip=None, maven_exit=0, timing=False):
        reports = Path(tempfile.mkdtemp(prefix=f'{lane}-raw-', dir=self.root))
        for name, cases in PARTITIONS.partition(lane).items():
            selected = [method for method in cases if (name, method) != remove]
            if extra and name == extra[0]:
                selected.append(extra[1])
            skipped = set(selected) if name in PARTITIONS.REPORTS.FOUNDATION_ONLY else set()
            if unexpected_skip and name == unexpected_skip[0]:
                skipped.add(unexpected_skip[1])
            suite = ET.Element('testsuite', name=name, tests=str(len(selected)), failures='0',
                               errors='0', skipped=str(len(skipped)))
            if timing:
                suite.set('time', '12.105' if lane == 'primary' else '5.203')
            for method in selected:
                case = ET.SubElement(suite, 'testcase', classname=name, name=method)
                if timing:
                    case.set('time', '0.125' if lane == 'primary' else '0.300')
                if method in skipped:
                    ET.SubElement(case, 'skipped')
            ET.ElementTree(suite).write(reports / f'TEST-{name}.xml', encoding='utf-8')
        return PARTITIONS.REPORTS.verify(reports, self.root / lane, 'postgres', maven_exit,
                                        inventory=PARTITIONS.partition(lane))

    def test_partitions_cover_the_full_catalog_and_emit_complementary_selectors(self):
        expected = methods(PARTITIONS.REPORTS.expected_suites('postgres'))
        primary = methods(PARTITIONS.partition('primary'))
        identity = methods(PARTITIONS.partition('identity'))
        self.assertEqual(expected, primary | identity)
        self.assertFalse(primary & identity)
        self.assertIn((PARTITIONS.REPORTS.IDENTITY_GRANTS, PARTITIONS.BROWSER_METHOD), primary)
        self.assertEqual({PARTITIONS.REPORTS.IDENTITY_GRANTS}, {suite for suite, method in identity})
        select = PARTITIONS.selector('identity')
        self.assertTrue(PARTITIONS.selector('primary').endswith(',!' + select))
        self.assertEqual({method for suite, method in identity}, set(select.split('#', 1)[1].split('+')))

    def test_join_uses_full_existing_catalog_and_only_existing_skips(self):
        self.assertTrue(self.write_reports('primary'))
        self.assertTrue(self.write_reports('identity'))
        self.assertTrue(PARTITIONS.join(self.primary, self.identity, self.output))
        summary = json.loads((self.output / 'summary.json').read_text(encoding='utf-8'))
        expected = methods(PARTITIONS.REPORTS.expected_suites('postgres'))
        skips = sum(suite in PARTITIONS.REPORTS.FOUNDATION_ONLY for suite, _ in expected)
        self.assertEqual(len(expected), summary['discovered'])
        self.assertEqual(skips, summary['skipped'])
        self.assertEqual('PASS', summary['status'])

    def test_reports_with_missing_wrong_lane_or_unexpected_skips_fail(self):
        foreign = (PARTITIONS.REPORTS.IDENTITY_GRANTS, PARTITIONS.BROWSER_METHOD)
        actual = sorted(methods(PARTITIONS.partition('identity')))[0]
        for kw in ({'remove': actual}, {'extra': foreign}, {'unexpected_skip': actual}, {'maven_exit': 1}):
            with self.subTest(kw=kw):
                with redirect_stdout(io.StringIO()):
                    self.assertFalse(self.write_reports('identity', **kw))

    def test_join_rejects_duplicate_reports_even_with_plausible_counts(self):
        self.assertTrue(self.write_reports('primary'))
        self.assertTrue(self.write_reports('identity'))
        target = self.identity / 'tests.xml'
        artifact = ET.parse(target)
        suite = artifact.getroot()
        suite[-1].attrib.update(suite[0].attrib)
        artifact.write(target, encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'duplicated'):
            PARTITIONS.join(self.primary, self.identity, self.output)


    def test_join_preserves_checked_case_timings_and_total_suite_work(self):
        self.assertTrue(self.write_reports('primary', timing=True))
        self.assertTrue(self.write_reports('identity', timing=True))
        self.assertTrue(PARTITIONS.join(self.primary, self.identity, self.output))
        report = json.loads((self.output / 'performance.json').read_text(encoding='utf-8'))
        self.assertEqual('AVAILABLE', report['timingStatus'])
        self.assertTrue(report['inventoryComplete'])
        self.assertEqual(report['requiredCases'], report['reportedCases'])
        identity = next(suite for suite in report['suites'] if suite['class'] == PARTITIONS.REPORTS.IDENTITY_GRANTS)
        self.assertEqual(17308, identity['elapsedMs'])
        for method in identity['cases']:
            primary = method['method'] in PARTITIONS.partition('primary')[identity['class']]
            self.assertEqual(125 if primary else 300, method['elapsedMs'])

    def test_join_refuses_foreign_or_non_numeric_timing_metadata(self):
        self.assertTrue(self.write_reports('primary', timing=True))
        self.assertTrue(self.write_reports('identity', timing=True))
        p = self.identity / 'performance.json'
        report = json.loads(p.read_text(encoding='utf-8'))
        case = report['suites'][0]['cases'][0]
        old = case.copy()
        for field, value, error in (('method', 'foreignTiming', 'timing case'),
                                    ('elapsedMs', 'synthetic-secret', 'Invalid PostgreSQL timing'),
                                    ('elapsedMs', True, 'Invalid PostgreSQL timing')):
            with self.subTest(field=field, value=value):
                case.update(old)
                case[field] = value
                p.write_text(json.dumps(report), encoding='utf-8')
                with self.assertRaisesRegex(ValueError, error):
                    PARTITIONS.join(self.primary, self.identity, self.output)
        self.assertFalse(self.output.exists())

    def test_workflow_binding_requires_two_distinct_lanes_from_exact_checkout_and_attempt(self):
        self.assertTrue(self.write_reports('primary'))
        self.assertTrue(self.write_reports('identity'))
        commit = 'a' * 40
        source = 'b' * 40
        tree = 'c' * 40
        base = 'd' * 40
        env = {'GITHUB_SHA': commit, 'SOURCE_REVISION': source, 'GITHUB_EVENT_NAME': 'pull_request',
               'GITHUB_RUN_ID': '327', 'GITHUB_RUN_ATTEMPT': '2'}
        parents = f'tree {tree}\nparent {base}\nparent {source}\n\nMerge message'
        with patch.dict(os.environ, env), patch.object(PARTITIONS, 'git_output') as git:
            git.side_effect = lambda command, *args: f'{commit}\n{tree}' if command == 'rev-parse' else parents
            PARTITIONS.bind_lane('primary', self.primary)
            PARTITIONS.bind_lane('identity', self.identity)
            self.assertEqual(commit, PARTITIONS.ci_revision(self.primary, self.identity))
            with self.assertRaisesRegex(ValueError, 'source, lane or workflow attempt'):
                PARTITIONS.ci_revision(self.identity, self.primary)
            binding_file = self.identity / PARTITIONS.BINDING_REPORT
            binding = json.loads(binding_file.read_text(encoding='utf-8'))
            for key, value in (('runAttempt', '1'), ('runId', '326'), ('source', base), ('checkout', base),
                               ('tree', base), ('cleanup', 'FAIL'), ('partition', 'primary')):
                with self.subTest(key=key):
                    binding_file.write_text(json.dumps(dict(binding, **{key: value})), encoding='utf-8')
                    with self.assertRaisesRegex(ValueError, 'source, lane or workflow attempt'):
                        PARTITIONS.ci_revision(self.primary, self.identity)
            binding_file.unlink()
            with self.assertRaises(FileNotFoundError):
                PARTITIONS.ci_revision(self.primary, self.identity)
            with patch.dict(os.environ, {'SOURCE_REVISION': base}):
                with self.assertRaisesRegex(ValueError, 'requested PR merge commit'):
                    PARTITIONS.runner_binding()

    def test_required_temporary_postgres_cleanup_checks_independent_absence(self):
        path = Path(__file__).with_name('prepare-postgres.py')
        spec = importlib.util.spec_from_file_location('prepare_postgres', path)
        prepare = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(prepare)
        with self.assertRaisesRegex(RuntimeError, 'Missing owned'):
            prepare.cleanup(self.root, require_owned=True)
        run = 'a' * 12
        name = 'elogistics-ci-postgres-' + run
        state = {'name': name, 'run': run}
        (self.root / 'postgres-state.json').write_text(json.dumps(state), encoding='utf-8')
        inspect = json.dumps([{'Config': {'Labels': {prepare.LABEL: run}}}])
        for observed in ('', 'still-present\n'):
            with self.subTest(observed=observed), patch.object(prepare, 'docker') as docker:
                docker.side_effect = [inspect, name, observed]
                if observed:
                    with self.assertRaisesRegex(RuntimeError, 'still present'):
                        prepare.cleanup(self.root, require_owned=True)
                else:
                    prepare.cleanup(self.root, require_owned=True)
                docker.assert_called_with('ps', '-aq', '--filter', f'label={prepare.LABEL}={run}')

    def test_browser_export_requires_exact_revision_inventory_and_primary_lane(self):
        self.assertTrue(self.write_reports('primary'))
        self.assertTrue(self.write_reports('identity'))
        runtime = self.root / 'S003CustomerBrowserRuntime.java'
        runtime.write_text('private static final List<String> CASES = List.of("First real case", "Second real case");',
                           encoding='utf-8')
        browser = {'revision': 'a' * 40, 'status': 'PASS', 'category': 'NONE', 'phase': 'CLEANUP',
                   'execution': 'REAL_HTTPS_POSTGRES18_SMTP_BROWSER',
                   'cases': [{'name': name, 'status': 'passed'} for name in ('First real case', 'Second real case')]}
        primary = self.primary / PARTITIONS.CUSTOMER_BROWSER_REPORT
        primary.write_text(json.dumps(browser), encoding='utf-8')
        with patch.object(PARTITIONS, 'BROWSER_RUNTIME', runtime):
            self.assertTrue(PARTITIONS.join(self.primary, self.identity, self.output, 'a' * 40))
            combined = self.output / PARTITIONS.CUSTOMER_BROWSER_REPORT
            self.assertEqual(browser, json.loads(combined.read_text(encoding='utf-8')))
            bad_output = self.root / 'ineligible'
            with self.assertRaisesRegex(ValueError, 'checked revision'):
                PARTITIONS.join(self.primary, self.identity, bad_output, 'b' * 40)
            self.assertFalse(bad_output.exists())
            (self.identity / PARTITIONS.CUSTOMER_BROWSER_REPORT).write_text(json.dumps(browser), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'primary lane'):
                PARTITIONS.join(self.primary, self.identity, bad_output, 'a' * 40)

if __name__ == '__main__':
    unittest.main()
