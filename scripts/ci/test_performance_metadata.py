"""Timing is useful only if it preserves the existing fail-closed privacy boundary."""
import importlib.util
import contextlib
import io
import json
from pathlib import Path
import tempfile
import subprocess
import sys
import unittest
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('performance_reports', Path(__file__).with_name('verify-reports.py'))
reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reports)


class PerformanceMetadataTests(unittest.TestCase):
    def test_bounded_decimal_seconds_become_integer_milliseconds(self):
        for value, expected in [('0', 0), ('1.234567', 1234), ('86400', 86400000), ('0.000000001', 0)]:
            with self.subTest(value=value):
                self.assertEqual(expected, reports.elapsed_ms(value))

    def test_unsafe_oversized_nonfinite_or_missing_values_are_unavailable(self):
        for value in [None, 1, '', '-1', '+1', 'NaN', 'Infinity', '1e3', ' 1', '1\n',
                      '86400.001', '123456789', '0.' + '1' * 10000,
                      'https://private.invalid/?token=secret', '1 cookie=private']:
            with self.subTest(value=str(value)[:30]):
                self.assertIsNone(reports.elapsed_ms(value))

    def fixture(self, directory):
        source, output = Path(directory) / 'source', Path(directory) / 'output'
        source.mkdir()
        for name, methods in reports.expected_suites('architecture').items():
            suite = ET.Element('testsuite', name=name, tests=str(len(methods)), failures='0', errors='0',
                               skipped='0', time='12.345', hostname='private-host')
            ET.SubElement(suite, 'system-out').text = 'Bearer synthetic-secret merchant private@example.invalid'
            properties = ET.SubElement(suite, 'properties')
            ET.SubElement(properties, 'property', name='password', value='synthetic-secret')
            for method in methods:
                ET.SubElement(suite, 'testcase', classname=name, name=method, time='0.125', private='synthetic-secret')
            ET.ElementTree(suite).write(source / ('TEST-' + name + '.xml'), encoding='utf-8')
        return source, output

    def verify(self, *args):
        with contextlib.redirect_stdout(io.StringIO()):
            return reports.verify(*args)

    def test_actual_validator_exports_only_accepted_names_and_numeric_timing(self):
        with tempfile.TemporaryDirectory() as directory:
            source, output = self.fixture(directory)
            self.assertTrue(self.verify(source, output, 'architecture', 0))
            raw = (output / 'performance.json').read_text(encoding='utf-8')
            result = json.loads(raw)
            self.assertEqual('AVAILABLE', result['timingStatus'])
            self.assertTrue(result['inventoryComplete'])
            self.assertEqual('PASS', result['verification'])
            self.assertEqual(len(reports.expected_suites('architecture')), len(result['suites']))
            for suite in result['suites']:
                self.assertEqual(12345, suite['elapsedMs'])
                self.assertEqual(set(reports.REQUIRED[suite['class']]), {case['method'] for case in suite['cases']})
                self.assertTrue(all(case['elapsedMs'] == 125 for case in suite['cases']))
            for private in ['synthetic-secret', 'private-host', 'private@example.invalid', 'Bearer', 'properties']:
                self.assertNotIn(private, raw)

    def test_invalid_timing_never_changes_test_outcomes_or_leaks_input(self):
        with tempfile.TemporaryDirectory() as directory:
            source, output = self.fixture(directory)
            for path in source.glob('TEST-*.xml'):
                suite = ET.parse(path).getroot()
                suite.set('time', 'NaN password=synthetic-secret')
                for case in suite.findall('testcase'):
                    case.set('time', '-1 private@example.invalid')
                ET.ElementTree(suite).write(path, encoding='utf-8')
            self.assertTrue(self.verify(source, output, 'architecture', 0))
            result = json.loads((output / 'performance.json').read_text(encoding='utf-8'))
            self.assertEqual('UNAVAILABLE', result['timingStatus'])
            self.assertNotIn('synthetic-secret', json.dumps(result))
            self.assertTrue(all(suite['elapsedMs'] is None for suite in result['suites']))

    def test_missing_failed_and_unexpected_reports_still_fail_closed(self):
        for mutation in ['missing', 'failed', 'unexpected', 'maven_exit', 'duplicate']:
            with self.subTest(mutation=mutation), tempfile.TemporaryDirectory() as directory:
                source, output = self.fixture(directory)
                path = next(source.glob('TEST-*.xml'))
                suite = ET.parse(path).getroot()
                if mutation == 'missing':
                    path.unlink()
                elif mutation == 'failed':
                    suite.set('failures', '1')
                    ET.SubElement(suite.find('testcase'), 'failure').text = 'Bearer synthetic-secret'
                    ET.ElementTree(suite).write(path, encoding='utf-8')
                elif mutation == 'unexpected':
                    suite.set('name', 'private@example.invalid')
                    ET.ElementTree(suite).write(path, encoding='utf-8')
                elif mutation == 'duplicate':
                    (source / 'TEST-duplicate.xml').write_bytes(path.read_bytes())
                self.assertFalse(self.verify(source, output, 'architecture', int(mutation == 'maven_exit')))
                raw = (output / 'performance.json').read_text(encoding='utf-8')
                self.assertEqual('FAIL', json.loads(raw)['verification'])
                if mutation in ['missing', 'unexpected']:
                    self.assertFalse(json.loads(raw)['inventoryComplete'])
                    self.assertEqual('PARTIAL', json.loads(raw)['timingStatus'])
                self.assertNotIn('synthetic-secret', raw)
                self.assertNotIn('private@example.invalid', raw)

    def test_each_mode_requires_its_whole_source_inventory_for_complete_timing(self):
        for mode in ['architecture', 'h2', 'postgres', 'foundation']:
            with self.subTest(mode=mode):
                expected = reports.expected_suites(mode)
                suites = [{'class': name, 'elapsedMs': 100,
                           'cases': [{'method': method, 'elapsedMs': 1} for method in methods]}
                          for name, methods in expected.items()]
                complete = reports.performance_report(mode, suites, True)
                self.assertEqual('AVAILABLE', complete['timingStatus'])
                self.assertEqual(sum(map(len, expected.values())), complete['requiredCases'])
                suites[0]['cases'].pop()
                partial = reports.performance_report(mode, suites, False)
                self.assertFalse(partial['inventoryComplete'])
                self.assertEqual('PARTIAL', partial['timingStatus'])
                self.assertEqual('FAIL', partial['verification'])

    def test_cancelled_collection_cli_from_backend_directory_stays_nonzero_with_no_reports(self):
        with tempfile.TemporaryDirectory() as directory:
            source, output = Path(directory) / 'absent', Path(directory) / 'output'
            process = subprocess.run([sys.executable, '-B', str(Path(reports.__file__)),
                                      '--source', str(source), '--output', str(output),
                                      '--mode', 'architecture', '--maven-exit', '1'],
                                     cwd=Path(__file__).resolve().parents[2] / 'app/backend',
                                     capture_output=True, text=True, timeout=10)
            self.assertEqual(1, process.returncode)
            result = json.loads((output / 'performance.json').read_text(encoding='utf-8'))
            self.assertEqual('FAIL', result['verification'])
            self.assertFalse(result['inventoryComplete'])
            self.assertEqual('UNAVAILABLE', result['timingStatus'])


if __name__ == '__main__':
    unittest.main()
