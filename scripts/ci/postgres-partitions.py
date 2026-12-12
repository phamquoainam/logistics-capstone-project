"""Plan two disjoint PostgreSQL runs and recheck their sanitized evidence as one inventory."""
import argparse
from collections import defaultdict
from hashlib import sha256
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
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
CUSTOMER_BROWSER_REPORT = 'customer-browser-results.json'
BINDING_REPORT = 'partition-binding.json'
BROWSER_RUNTIME = (Path(__file__).resolve().parents[2] / 'app/backend/src/test/java/com/elogistic/backend'
                   / 'identity/internal/infrastructure/S003CustomerBrowserRuntime.java')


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


def read_timings(source, expected):
    payload = json.loads((source / 'performance.json').read_text(encoding='utf-8'))
    cases_count = sum(len(methods) for methods in expected.values())
    metadata = {'schemaVersion': 1, 'mode': 'postgres', 'verification': 'PASS',
                'inventoryComplete': True, 'requiredSuites': len(expected), 'reportedSuites': len(expected),
                'requiredCases': cases_count, 'reportedCases': cases_count}
    if any(payload.get(key) != value for key, value in metadata.items()):
        raise ValueError('PostgreSQL timing inventory does not match the lane')

    def elapsed(record):
        value = record['elapsedMs']
        if value is None or type(value) is int and 0 <= value <= 86_400_000:
            return value
        raise ValueError('Invalid PostgreSQL timing')

    suites = {}
    cases = {}
    for suite in payload['suites']:
        name = suite['class']
        if name not in expected or name in suites:
            raise ValueError('Unexpected PostgreSQL timing suite')
        methods = {}
        for case in suite['cases']:
            method = case['method']
            if method in methods or method not in expected[name]:
                raise ValueError('Unexpected PostgreSQL timing case')
            methods[method] = elapsed(case)
        if methods.keys() != set(expected[name]):
            raise ValueError('Missing PostgreSQL case timings')
        suites[name] = elapsed(suite)
        cases[name] = methods
    if suites.keys() != expected.keys():
        raise ValueError('Missing PostgreSQL suite timings')
    return suites, cases


def git_output(*args):
    return subprocess.check_output(['git', *args], text=True, stderr=subprocess.DEVNULL).strip()


def runner_binding():
    checkout, tree = git_output('rev-parse', 'HEAD', 'HEAD^{tree}').splitlines()
    source = os.environ['SOURCE_REVISION']
    if any(not re.fullmatch('[a-f0-9]{40}', sha) for sha in (source, checkout, tree)):
        raise ValueError('Invalid PostgreSQL revision')
    if checkout != os.environ['GITHUB_SHA']:
        raise ValueError('PostgreSQL checkout differs from the workflow revision')
    event = os.environ['GITHUB_EVENT_NAME']
    if event == 'pull_request':
        headers = git_output('cat-file', 'commit', checkout).split('\n\n', 1)[0]
        parents = re.findall(r'^parent ([a-f0-9]{40})$', headers, re.MULTILINE)
        if len(parents) != 2 or source != parents[1]:
            raise ValueError('PostgreSQL checkout is not the requested PR merge commit')
    elif event not in ('push', 'workflow_dispatch') or source != checkout:
        raise ValueError('PostgreSQL source differs from the workflow revision')
    run_id, attempt = (os.environ[key] for key in ('GITHUB_RUN_ID', 'GITHUB_RUN_ATTEMPT'))
    if any(not re.fullmatch('[1-9][0-9]*', number) for number in (run_id, attempt)):
        raise ValueError('Invalid PostgreSQL workflow attempt')
    return {'source': source, 'checkout': checkout, 'tree': tree,
            'runId': run_id, 'runAttempt': attempt, 'cleanup': 'PASS'}


def bind_lane(lane, output):
    read_lane(output, lane)
    binding = dict(runner_binding(), partition=lane)
    with (output / BINDING_REPORT).open('x', encoding='utf-8') as report:
        report.write(json.dumps(binding, indent=2) + '\n')


def ci_revision(primary, identity):
    binding = runner_binding()
    for lane, path in (('primary', primary), ('identity', identity)):
        actual = json.loads((path / BINDING_REPORT).read_text(encoding='utf-8'))
        if actual != dict(binding, partition=lane):
            raise ValueError('PostgreSQL partition differs from the checked source, lane or workflow attempt')
    return binding['checkout']


def browser_evidence(primary, identity, revision):
    if not re.fullmatch('[a-f0-9]{40}', revision):
        raise ValueError('Invalid expected Browser revision')
    if (identity / CUSTOMER_BROWSER_REPORT).exists():
        raise ValueError('Canonical Browser evidence belongs to the primary lane')
    declaration = re.search(r'List<String>\s+CASES\s*=\s*List\.of\((.*?)\);',
                            BROWSER_RUNTIME.read_text(encoding='utf-8'), re.DOTALL)
    if declaration is None:
        raise ValueError('Canonical Browser inventory is unavailable')
    names = json.loads('[' + declaration.group(1) + ']')
    if not names or any(not isinstance(name, str) or not name for name in names) or len(set(names)) != len(names):
        raise ValueError('Invalid canonical Browser catalog')
    expected = {'revision': revision, 'status': 'PASS', 'category': 'NONE', 'phase': 'CLEANUP',
                'execution': 'REAL_HTTPS_POSTGRES18_SMTP_BROWSER',
                'cases': [{'name': name, 'status': 'passed'} for name in names]}
    actual = json.loads((primary / CUSTOMER_BROWSER_REPORT).read_text(encoding='utf-8'))
    if actual != expected:
        raise ValueError('Canonical Browser evidence does not match the checked revision and inventory')
    return expected


def time_attribute(milliseconds):
    if milliseconds is None:
        return {}
    seconds, remainder = divmod(milliseconds, 1000)
    return {'time': f'{seconds}.{remainder:03d}'}


def join(primary, identity, destination, revision=None):
    if primary.resolve() == identity.resolve():
        raise ValueError('PostgreSQL lanes must be distinct')
    browser = browser_evidence(primary, identity, revision) if revision is not None else None
    combined = defaultdict(dict)
    suite_times = defaultdict(list)
    for lane, source in (('primary', primary), ('identity', identity)):
        case_status = read_lane(source, lane)
        elapsed_suites, elapsed_cases = read_timings(source, partition(lane))
        for name, elapsed in elapsed_suites.items():
            suite_times[name].append(elapsed)
        for (suite, method), skipped in case_status.items():
            if method in combined[suite]:
                raise ValueError('PostgreSQL lane reports overlap')
            combined[suite][method] = (skipped, elapsed_cases[suite][method])

    # Re-run the unchanged full inventory policy over reconstituted canonical names.
    # A suite split across runners retains total measured work, not a wall-clock duration.
    with tempfile.TemporaryDirectory(prefix='postgres-canonical-') as work:
        for name, cases in combined.items():
            measured = suite_times[name]
            elapsed = None if None in measured else sum(measured)
            suite = ET.Element('testsuite', name=name, tests=str(len(cases)),
                               failures='0', errors='0', skipped=str(sum(skipped for skipped, _ in cases.values())),
                               **time_attribute(elapsed))
            for method, (skipped, timing) in cases.items():
                case = ET.SubElement(suite, 'testcase', classname=name, name=method, **time_attribute(timing))
                if skipped:
                    ET.SubElement(case, 'skipped')
            ET.ElementTree(suite).write(Path(work) / ('TEST-' + name + '.xml'), encoding='utf-8')
        passed = REPORTS.verify(work, destination, 'postgres', 0)
    if passed and browser is not None:
        (destination / CUSTOMER_BROWSER_REPORT).write_text(json.dumps(browser) + '\n', encoding='utf-8')
    return passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    select = commands.add_parser('selector')
    select.add_argument('lane', choices=LANES)
    bind = commands.add_parser('bind')
    bind.add_argument('lane', choices=LANES)
    bind.add_argument('--output', required=True, type=Path)
    verify = commands.add_parser('verify-lane')
    verify.add_argument('lane', choices=LANES)
    verify.add_argument('--source', required=True, type=Path)
    verify.add_argument('--output', required=True, type=Path)
    verify.add_argument('--maven-exit', required=True, type=int)
    combine = commands.add_parser('join')
    combine.add_argument('--primary', required=True, type=Path)
    combine.add_argument('--identity', required=True, type=Path)
    combine.add_argument('--output', required=True, type=Path)
    source = combine.add_mutually_exclusive_group()
    source.add_argument('--revision', help='Require canonical Browser evidence from this exact revision')
    source.add_argument('--ci', action='store_true', help='Require both lanes from this workflow attempt and checkout')
    args = parser.parse_args()
    try:
        if args.command == 'selector':
            print(selector(args.lane))
            return 0
        if args.command == 'bind':
            bind_lane(args.lane, args.output)
            return 0
        if args.command == 'verify-lane':
            return 0 if REPORTS.verify(args.source, args.output, 'postgres', args.maven_exit,
                                       inventory=partition(args.lane)) else 1
        revision = ci_revision(args.primary, args.identity) if args.ci else args.revision
        return 0 if join(args.primary, args.identity, args.output, revision) else 1
    except (ValueError, OSError, ET.ParseError, TypeError, KeyError, subprocess.CalledProcessError):
        print('PostgreSQL partition evidence is invalid or incomplete')
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
