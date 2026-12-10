"""Plan two disjoint PostgreSQL runs and recheck their sanitized evidence as one inventory."""
import argparse
from collections import defaultdict
from hashlib import sha256
import importlib.util
import json
from pathlib import Path
import re
import tempfile
import xml.etree.ElementTree as ET


def load_report_verifier():
    path = Path(__file__).with_name('verify-reports.py')
    spec = importlib.util.spec_from_file_location('verify_reports', path)
    verifier = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(verifier)
    return verifier


REPORTS = load_report_verifier()
LANES = ('primary', 'identity')
BROWSER_METHOD = 'customerEntryBrowserUsesActualHttpsPostgresAndSmtp'
TEST_PATTERNS = 'Test*,*Test,*Tests,*TestCase'


def partition(lane):
    full = REPORTS.expected_suites('postgres')
    identity = full[REPORTS.IDENTITY_GRANTS]
    if BROWSER_METHOD not in identity:
        raise ValueError('Canonical Customer Browser case is missing')
    if len(set(identity)) != len(identity) or any(not re.fullmatch('[A-Za-z][A-Za-z0-9]*', method) for method in identity):
        raise ValueError('Identity catalog is incompatible with Surefire method selection')

    # Choose a stable bit based on the observed balance of artifact 16407986518.
    # Additive cases do not move old methods. The canonical Browser exporter runs once.
    secondary = [m for m in identity if m != BROWSER_METHOD and sha256(m.encode('ascii')).digest()[0] & 8]
    if not secondary or len(secondary) >= len(identity):
        raise ValueError('Both PostgreSQL lanes must have Identity methods')
    if lane == 'identity':
        return {REPORTS.IDENTITY_GRANTS: secondary}
    if lane != 'primary':
        raise ValueError('Unknown PostgreSQL lane')
    selected = set(secondary)
    return dict(full, **{REPORTS.IDENTITY_GRANTS: [m for m in identity if m not in selected]})


def selector(lane):
    if lane not in LANES:
        raise ValueError('Unknown PostgreSQL lane')
    split_methods = '+'.join(partition('identity')[REPORTS.IDENTITY_GRANTS])
    identity_selector = REPORTS.IDENTITY_GRANTS + '#' + split_methods
    return identity_selector if lane == 'identity' else TEST_PATTERNS + ',!' + identity_selector


def read_lane(source, lane):
    expected = {(suite, method) for suite, methods in partition(lane).items() for method in methods}
    summary = json.loads((source / 'summary.json').read_text(encoding='utf-8'))
    if summary.get('mode') != 'postgres' or summary.get('status') != 'PASS' or summary.get('problems') != []:
        raise ValueError('PostgreSQL lane did not pass')
    suite = ET.parse(source / 'tests.xml').getroot()
    if suite.tag != 'testsuite' or suite.get('name') != 'CI-postgres':
        raise ValueError('Unexpected PostgreSQL evidence')
    seen = {}
    for case in suite:
        key = (case.get('classname'), case.get('name'))
        if case.tag != 'testcase' or key not in expected or key in seen:
            raise ValueError('Unexpected, duplicated or misplaced PostgreSQL case')
        should_skip = key[0] in REPORTS.FOUNDATION_ONLY
        if [tag.tag for tag in case] != (['skipped'] if should_skip else []):
            raise ValueError('Unexpected PostgreSQL case outcome')
        seen[key] = should_skip
    if set(seen) != expected:
        raise ValueError('PostgreSQL case inventory is incomplete')
    count, skipped = len(seen), sum(seen.values())
    if any(type(summary.get(key)) is not int or summary[key] != number for key, number in
           {'discovered': count, 'executed': count - skipped, 'passed': count - skipped,
            'skipped': skipped, 'failure': 0, 'error': 0}.items()):
        raise ValueError('PostgreSQL lane summary does not match the observed cases')
    if any(suite.get(key) != str(number) for key, number in
           {'tests': count, 'failures': 0, 'errors': 0, 'skipped': skipped}.items()):
        raise ValueError('PostgreSQL lane XML counts do not match the observed cases')
    return seen


def join(primary, identity, destination):
    if primary.resolve() == identity.resolve():
        raise ValueError('PostgreSQL lanes must be distinct')
    combined = defaultdict(dict)
    for lane, source in (('primary', primary), ('identity', identity)):
        for (suite, method), skipped in read_lane(source, lane).items():
            if method in combined[suite]:
                raise ValueError('PostgreSQL lane reports overlap')
            combined[suite][method] = skipped

    # Re-run the unchanged full inventory policy over reconstituted canonical names.
    with tempfile.TemporaryDirectory(prefix='postgres-canonical-') as work:
        for name, cases in combined.items():
            suite = ET.Element('testsuite', name=name, tests=str(len(cases)),
                               failures='0', errors='0', skipped=str(sum(cases.values())))
            for method, skipped in cases.items():
                case = ET.SubElement(suite, 'testcase', classname=name, name=method)
                if skipped:
                    ET.SubElement(case, 'skipped')
            ET.ElementTree(suite).write(Path(work) / ('TEST-' + name + '.xml'), encoding='utf-8')
        return REPORTS.verify(work, destination, 'postgres', 0)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    select = commands.add_parser('selector')
    select.add_argument('lane', choices=LANES)
    verify = commands.add_parser('verify-lane')
    verify.add_argument('lane', choices=LANES)
    verify.add_argument('--source', required=True, type=Path)
    verify.add_argument('--output', required=True, type=Path)
    verify.add_argument('--maven-exit', required=True, type=int)
    combine = commands.add_parser('join')
    combine.add_argument('--primary', required=True, type=Path)
    combine.add_argument('--identity', required=True, type=Path)
    combine.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    try:
        if args.command == 'selector':
            print(selector(args.lane))
            return 0
        if args.command == 'verify-lane':
            return 0 if REPORTS.verify(args.source, args.output, 'postgres', args.maven_exit,
                                       inventory=partition(args.lane)) else 1
        return 0 if join(args.primary, args.identity, args.output) else 1
    except (ValueError, OSError, ET.ParseError):
        print('PostgreSQL partition evidence is invalid or incomplete')
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
