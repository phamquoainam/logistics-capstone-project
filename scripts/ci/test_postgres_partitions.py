from contextlib import redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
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

    def write_reports(self, lane, *, remove=None, extra=None, unexpected_skip=None, maven_exit=0):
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
            for method in selected:
                case = ET.SubElement(suite, 'testcase', classname=name, name=method)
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


if __name__ == '__main__':
    unittest.main()
