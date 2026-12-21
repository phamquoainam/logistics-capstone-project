"""Print finite failure kinds, never raw Surefire messages, stacks or properties.

Diagnostic only: the existing report collector remains the acceptance authority.
This program cannot turn a failed/cancelled verification into a success.
"""
import argparse
import importlib.util
import json
import os
import re
import stat
from pathlib import Path
import xml.etree.ElementTree as ET


KINDS = (
    ('TEST_DATABASE_IN_USE', ('test_database_still_connected', 'is being accessed by other users')),
    ('TEST_DATABASE_OWNER_CHANGED', ('test_database_owner_changed',)),
    ('TEST_DATABASE_TARGET_DENIED', ('owned_test_database_required', 'owned_test_database_binding_required')),
    ('PG_SHARED_MEMORY', ('out of shared memory',)),
    ('DISK_FULL', ('no space left on device',)),
    ('PG_CONNECTION_LIMIT', ('remaining connection slots are reserved', 'too many clients already')),
    ('OS_MEMORY', ('cannot allocate memory', 'java.lang.outofmemoryerror')),
    ('FILE_LIMIT', ('too many open files',)),
    ('PG_LOCK_TIMEOUT', ('canceling statement due to lock timeout',)),
    ('PG_STATEMENT_TIMEOUT', ('canceling statement due to statement timeout',)),
    ('PG_DEADLOCK', ('deadlock detected',)),
    ('PG_PERMISSION', ('error: permission denied',)),
    ('PG_UNDEFINED_RELATION', ('does not exist', 'undefined_table')),
    ('MIGRATION_VALIDATE', ('flywayvalidateexception',)),
    ('CONNECTION_FAILURE', ('connection refused', 'connection has been closed', 'the connection attempt failed')),
    ('TEST_TIMEOUT', ('test timeout of ', 'timeoutexception')),
    ('BROWSER_RUNTIME', ('customer_browser_runtime_failed', 'staff_browser_runtime_failed', 'claim_browser_runtime_failed')),
    ('ASSERTION', ('assertionfailederror', 'assertionerror')),
)

# Literal test-stage/check labels only. Never serialize a caller-supplied value.
BIA_STAGES = frozenset(('CUSTOMER_LOGIN', 'APPLICATION_DRAFT', 'CONTACT_VERIFICATION',
    'EVIDENCE', 'SUBMISSION', 'ASSIGNMENT', 'REVIEW', 'APPROVAL', 'DASHBOARD',
    'AUDIT_AND_NOTICES', 'EXPLICIT_SHIPPING_SETUP', 'BUSINESS_QUOTE_BOOKING',
    'GENUINE_OPS_VERIFICATION', 'BUSINESS_SCAN_ACCEPTANCE', 'BUSINESS_AT_STATION_VERIFIED', 'UNKNOWN'))
BIA_CHECKS = frozenset(('LABEL_PAGES', 'LABEL_UNPAID', 'LABEL_SIMULATION',
    'LABEL_BARCODES', 'SMTP_MESSAGES', 'SCANNER_REQUESTS'))
BIA_SUITE = 'com.elogistic.backend.identity.internal.infrastructure.IdentityGrantApplicationTests'
BIA_CASES = frozenset(('biaRealHttpsCustomerApplicationToBusinessStation',
    'adminCoreRealHttpsCustomerToIndependentActivation'))


def bounded_browser_kind(suite, method, text, original):
    if suite != BIA_SUITE or method not in BIA_CASES or original not in ('ASSERTION', 'BROWSER_RUNTIME', 'TEST_TIMEOUT'):
        return original
    markers = set(re.findall(r'\bBIA_SAFE_(STAGE|CHECK)_([A-Z_]+)\b', text))
    if len(markers) != 1:
        return original
    category, value = next(iter(markers))
    if value not in (BIA_STAGES if category == 'STAGE' else BIA_CHECKS):
        return original
    return 'BIA_' + category + '_' + value


def kind(text):
    lowered = text.lower()
    return next((code for code, markers in KINDS if any(marker in lowered for marker in markers)), 'UNCLASSIFIED')


def network_failure_location(suite, method, text):
    """One bounded owning Java frame; never the assertion message or stack.

    This locates a failed observation, without claiming its cause or changing
    the required test result. Network HTTPS includes a separate browser child.
    """
    if suite != BIA_SUITE or method not in (
            'networkGenuineHttpsRegistryLifecycle', 'networkRegistryMutationsAreVersionedAtomicAndReplaySafe'):
        return None
    allowed = {
        ('TariffPublisherPostgresCases', 'networkReaderTracksGenuinePublicationCutover'): 250,
        ('NetworkHttpsRuntime', 'run'): 250,
        ('NetworkHttpsRuntime', 'browser'): 250,
        ('NetworkHttpsRuntime', 'login'): 250,
        ('NetworkRegistryPostgresCases', 'mutationsAreVersionedAtomicAndReplaySafe'): 300,
        ('NetworkRegistryPostgresCases', 'genuineOpenBookingAndCustodyRejectNetworkChanges'): 300,
    }
    pattern = (r'at com\.elogistic\.backend\.identity\.internal\.infrastructure\.'
               r'([A-Za-z]+)\.([A-Za-z]+)\(([A-Za-z]+)\.java:([0-9]{1,3})\)')
    for line in text.splitlines():
        match = re.fullmatch(pattern, line.strip())
        if match is None:
            continue
        owner, operation, filename, number = match.groups()
        if owner == filename and 0 < int(number) <= allowed.get((owner, operation), 0):
            return {'source': owner + '.java', 'line': int(number)}
    return None


_BROWSER_SOURCES = {
    'genuine HTTPS SYSTEM reviewer uses scoped queue, immutable facts and current PG18 checklist': ('GOVERNANCE', 'admin-governance.spec.ts'),
    'Customer submission through independent review activates real Organization and reconciles Dashboard Work and Audit': ('CORE', 'admin-core.spec.ts'),
    'real SMTP invitation activates through HTTPS without session restore or automatic login': ('DASHBOARD_ACTIVATION', 'admin-dashboard.spec.ts'),
    'real SYSTEM HTTPS login reads confirmed PostgreSQL counts and exact unpaid obligations': ('DASHBOARD_COUNTS', 'admin-dashboard.spec.ts'),
    'real KPI drill-through preserves snapshot filters and contributing shipments': ('DASHBOARD_KPI', 'admin-dashboard.spec.ts'),
    'real refresh cookies restore the Admin session and mobile dashboard fits the viewport': ('DASHBOARD_VIEWPORT', 'admin-dashboard.spec.ts'),
    'real logout invalidates the cookie-bound session and denies unauthenticated APIs': ('DASHBOARD_LOGOUT', 'admin-dashboard.spec.ts'),
    'real masked shipment detail reads immutable Parcel identities and intake without private Customer data': ('DASHBOARD_DETAIL', 'admin-dashboard.spec.ts'),
}

_CUSTOMER_FACILITY = 'merchant facilities persist real site-bound parcel preparation and internal handover without Carrier acceptance'
# Last entered group only. Never treat the cleanup marker as proof of success.
_FACILITY_STAGES = frozenset(('SITE_CREATE', 'SITE_FORM', 'SITE_CONTACT', 'SITE_METADATA',
    'SITE_SAVE', 'SITE_TEAM', 'SITE_BOOKING', 'MERCHANT_TOOLS_QUOTE', 'MERCHANT_TOOLS_LOOKUP',
    'ORGANIZATION_SUPPORT_HUB', 'MERCHANT_TOOLS_LABELS', 'PREPARATION', 'HANDOVER'))
_CUSTOMER_STATION_SOURCES = {
    'station staff scans all parcel labels and atomically accepts custody with visible Personal tracking':
        ('CUSTOMER_STATION', 'customer-entry.spec.ts'),
}


_CUSTOMER_SOURCES = {**_CUSTOMER_STATION_SOURCES, _CUSTOMER_FACILITY: ('CUSTOMER_FACILITY', 'customer-entry.spec.ts')}


# Only the last entered operation group, never completed-state evidence or DOM.
_CUSTOMER_STATION_PHASES = frozenset(('LABEL_READ', 'SESSION', 'CONTEXT', 'FIRST_SCAN',
    'FIRST_SCAN_RECOVERY', 'SECOND_SCAN', 'ACCEPT', 'ACCEPT_RECOVERY', 'RELOAD',
    'LOGOUT', 'TRACKING', 'ANALYTICS'))


def _customer_station_observation(value):
    # Finite observer state only; never business outcome or actual resource cleanup proof.
    extra = {'cleanupState', 'logoutStep', 'operationFailed'}
    if (not isinstance(value, dict)
            or not set(value) <= {'phase', 'path', 'headings', 'alerts'} | extra
            or not isinstance(value.get('phase'), str) or value['phase'] not in _CUSTOMER_STATION_PHASES):
        return None
    result = {'lastEnteredPhase': value['phase']}
    if set(value) & extra:
        if (not extra <= set(value)
                or value['cleanupState'] not in ('NOT_STARTED', 'STARTED', 'COMPLETED')
                or value['logoutStep'] not in ('NOT_STARTED', 'CURRENT_AUTH', 'SUBMIT', 'RESPONSE',
                    'REVOKED_AUTH', 'LOGIN_VIEW', 'COMPLETE')
                or type(value['operationFailed']) is not bool):
            return None
        result.update(contextCleanupState=value['cleanupState'], logoutStep=value['logoutStep'],
                      operationFailed=value['operationFailed'])
    return result

_OPERATIONS_SOURCES = {
    'verified Operations Staff accepts both real Customer parcels at its assigned Station without changing UNPAID':
        ('OPERATIONS', 'operations-entry.spec.ts'),
}
_NETWORK_SOURCES = {
    'READ-only Admin can inspect scheduled history and has no Network write actions': ('NETWORK', 'network.spec.ts'),
    'explicit writer creates Station and Hub, revises latest committed history, and creates directed link through genuine UI': ('NETWORK', 'network.spec.ts'),
    'guest uses the existing public quotation page to inspect genuine published coverage and station hours': ('NETWORK', 'network.spec.ts'),
}



def notice_failure_context(suite, method, text, stack):
    """Bounded context for the observed storage case; never raw diagnostics.

    An unavailable classification locates the failed observation, not its cause.
    It cannot change the report verifier's failed result or authorize a retry.
    """
    if (suite != 'com.elogistic.backend.demo.PostgresTestcontainersTests' or
            method != 'shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency'):
        return {}
    result = {}
    if re.search(r'(?<![A-Z_])NOTICE_SOURCE_UNAVAILABLE(?![A-Z_])', text):
        result['kind'] = 'NOTICE_SOURCE_UNAVAILABLE'
    allowed = frozenset(('freshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency',
        'scopedCommands', 'noticeOwnerBindings', 'initialOwnerReadScope', 'retainedConsumerSqlBindings'))
    pattern = (r'at com\.elogistic\.backend\.workflow\.internal\.web\.'
        r'ShipmentNoticePersistencePostgresCases\.([A-Za-z]+)'
        r'\(ShipmentNoticePersistencePostgresCases\.java:([0-9]{1,3})\)')
    for line in stack.splitlines():
        match = re.fullmatch(pattern, line.strip())
        if match is not None and match[1] in allowed and 0 < int(match[2]) <= 450:
            result['location'] = {'source': 'ShipmentNoticePersistencePostgresCases.java', 'line': int(match[2])}
            break
    return result


def operations_failure_locations(directory):
    """Read only fixed failure enums and allowlisted owning source locations."""
    result = {'cases': [], 'unavailable': 0}
    allowed = frozenset(('JdbcOperationalStaffAdmission', 'JdbcIdentityGrantStore', 'JdbcIdentitySessionStore',
                         'JdbcStationIntake', 'JdbcPilotHandling', 'OperationalStationHttp', 'JdbcPilotCoverage'))
    try:
        path = directory / 'operations-admission-safe.txt'
        if not path.exists():
            return result
        if directory.is_symlink() or path.is_symlink() or not path.is_file():
            raise ValueError('UNAVAILABLE')
        with path.open('rb') as stream:
            data = stream.read(65537)
        if len(data) > 65536:
            raise ValueError('UNAVAILABLE')
        for line in data.decode('ascii').splitlines()[-32:]:
            code, separator, frames = line.partition(' ')
            if separator != ' ' or code not in ('SERVICE_UNAVAILABLE', 'OTHER'):
                continue
            locations = []
            for frame in frames.split(',')[:16]:
                match = re.fullmatch(r'com\.elogistic\.backend\.(?:identity|orders|dispatch|merchant|workflow)\.internal\.(?:infrastructure|application|web)\.([A-Za-z]+)(?:\$[0-9]+)?:([0-9]{1,4})', frame)
                if match and match[1] in allowed and 0 < int(match[2]) <= 4096:
                    locations.append({'source': match[1] + '.java', 'line': int(match[2])})
            if locations:
                result['cases'].append({'code': code, 'locations': locations})
    except (OSError, ValueError, UnicodeError):
        result['unavailable'] = 1
    return result


# These labels name only the three already-allowlisted owning Network cases.
# Never derive a public label from a supplied title, message or fixture value.
_NETWORK_SCENARIOS = {
    'READ-only Admin can inspect scheduled history and has no Network write actions': 'READ_ONLY',
    'explicit writer creates Station and Hub, revises latest committed history, and creates directed link through genuine UI': 'WRITER',
    'guest uses the existing public quotation page to inspect genuine published coverage and station hours': 'PUBLIC',
}


def _network_observation_lines(errors):
    """Bounded own-source observations, never a culprit or acceptance claim.

    A helper and its caller can both appear in one assertion stack. Keep their
    permitted coordinates without turning ambiguity into a guessed line.
    Foreign/malformed TypeScript frames invalidate the observation set.
    """
    locations = set()
    frames = set()
    for error in errors:
        stack = error.get('stack', '')
        if not isinstance(stack, str):
            return []
        stack = re.sub(r'\x1b\[[0-9;]*m', '', stack)
        for frame in stack.splitlines():
            frame = frame.strip()
            if not frame.startswith('at '):
                continue
            location = frame[3:]
            if location.endswith(')') and '(' in location:
                location = location.rsplit('(', 1)[1][:-1]
            match = re.fullmatch(r'(?:[^\r\n]*[/\\])?([^/\\:]+\.tsx?):([0-9]{1,4}):([0-9]{1,4})', location)
            if match is None:
                if re.search(r'\.tsx?\b', location):
                    return []
                continue
            filename, line, column = match.groups()
            if filename not in ('network.spec.ts', 'network-coverage-recovery.ts') or not 0 < int(line) <= 2000 or int(column) == 0:
                return []
            frames.add((filename, int(line)))
            if len(frames) > 8:
                return []
            # The exact shared helper is trusted but its coordinates belong to
            # another file. Emit only owning case coordinates, never helper paths.
            if filename == 'network.spec.ts':
                locations.add(int(line))
    return sorted(locations)

def _customer_station_fence_lines(lines):
    """Derive only the unique literal Station test's top-level source boundaries."""
    if not isinstance(lines, list) or len(lines) > 4096 or len(_CUSTOMER_STATION_SOURCES) != 1:
        return None
    name = next(iter(_CUSTOMER_STATION_SOURCES))
    return _customer_case_fence_lines(lines, name)


def _customer_case_fence_lines(lines, name):
    if name not in _CUSTOMER_SOURCES or not isinstance(lines, list) or len(lines) > 4096:
        return None
    prefix = "test('" + name + "',"
    starts = [i for i, line in enumerate(lines) if isinstance(line, str) and line.startswith(prefix)]
    if len(starts) != 1:
        return None
    start = starts[0]
    for end in range(start + 1, len(lines)):
        if not isinstance(lines[end], str) or lines[end].startswith('test('):
            return None
        if lines[end] == '});':
            return start + 1, end + 1
    return None


def _customer_station_fence():
    return _customer_case_fence(next(iter(_CUSTOMER_STATION_SOURCES)))


def _customer_case_fence(name):
    """Read the fixed trusted checkout source, never a path from a report."""
    root = Path(__file__).resolve().parents[2]
    path = root / 'app/frontend/web/runtime-tests/customer-entry.spec.ts'
    try:
        if path.is_symlink() or not path.resolve().is_relative_to(root) or not path.is_file():
            return None
        with path.open('rb') as stream:
            raw = stream.read(262145)
        if len(raw) > 262144:
            return None
        return _customer_case_fence_lines(raw.decode('utf-8').splitlines(), name)
    except (OSError, UnicodeError, ValueError, RuntimeError):
        return None


def _customer_station_line(errors):
    return _customer_case_line(errors, _customer_station_fence())


def _customer_case_line(errors, fence):
    """Only one in-case TypeScript stack location, never messages or snippets.

    A line locates an observation; it is not a culprit or physical-outcome claim.
    Conflicting, foreign or malformed TypeScript frames fail closed to null.
    """
    if fence is None:
        return None
    locations = set()
    for error in errors:
        stack = re.sub(r'\x1b\[[0-9;]*m', '', error.get('stack', ''))
        for frame in stack.splitlines():
            frame = frame.strip()
            if not frame.startswith('at '):
                continue
            location = frame[3:]
            if location.endswith(')') and '(' in location:
                location = location.rsplit('(', 1)[1][:-1]
            match = re.fullmatch(r'(?:[^\r\n]*[/\\])?([^/\\:]+\.tsx?):([0-9]{1,4}):([0-9]{1,4})', location)
            if match is None:
                if re.search(r'\.tsx?\b', location):
                    return None
                continue
            filename, line, column = match.groups()
            if filename != 'customer-entry.spec.ts' or not fence[0] <= int(line) <= fence[1] or int(column) == 0:
                return None
            locations.add(int(line))
    return next(iter(locations)) if len(locations) == 1 else None

REVIEW_STEPS = frozenset(('REVIEW_LOGIN', 'REVIEW_OPEN', 'REVIEW_BEGIN', 'REVIEW_DISCLOSE',
    'REVIEW_CHECKLIST', 'REVIEW_COMPLETE', 'REVIEW_REPLAY', 'REVIEW_LOGOUT', 'REVIEW_DONE',
    'APPROVAL_OPEN', 'APPROVAL_STEPUP', 'APPROVAL_COMMAND', 'APPROVAL_DONE'))
REVIEW_OPERATIONS = frozenset(('CONTEXT', 'DETAIL', 'REVISIONS', 'BEGIN', 'DISCLOSE', 'REVIEW', 'SESSION', 'STEPUP', 'APPROVAL'))
RESOURCE_REASONS = frozenset(operation + '_' + reason for operation in ('APPROVAL', 'STEPUP', 'REVIEW', 'OTHER')
    for reason in ('READ_LOCK_BUSY', 'SQL_CHECK', 'SQL_FK', 'SQL_UNIQUE', 'SQL_DENIED', 'SQL_DEADLOCK', 'SQL_TIMEOUT', 'SQL_OTHER')) | frozenset(
    operation + '_BLOCKED_BY_' + holder for operation in ('APPROVAL', 'STEPUP', 'REVIEW', 'OTHER')
    for holder in ('APPROVAL', 'STEPUP', 'REVIEW', 'ADMIN_SESSION', 'CUSTOMER_REQUEST', 'DETAIL', 'REVISIONS', 'CONTEXT', 'CANDIDATES', 'ADMIN_REQUEST', 'IDENTITY_SESSION', 'CUSTOMER_ADMISSION', 'ADMIN_READ', 'ADMIN_COMMAND', 'OTHER', 'UNKNOWN'))
REVIEW_CODES = frozenset(('NONE', 'OTHER', 'SERVICE_UNAVAILABLE', 'ACCESS_DENIED', 'STATE_CONFLICT',
    'PRECONDITION_STALE', 'SESSION_INVALID', 'RESPONSE_INVALID', 'RESOURCE_NOT_FOUND'))
REVIEW_STATES = frozenset(('UNKNOWN', 'SUBMITTED', 'UNDER_REVIEW', 'NEEDS_INFORMATION', 'APPROVED', 'REJECTED', 'WITHDRAWN'))


def review_diagnostic(value):
    """Exact finite schema. Never derive public values from private error strings."""
    def require(condition):
        if not condition:
            raise ValueError('UNAVAILABLE')
    def http(value):
        return value is None or type(value) is int and 100 <= value <= 599
    require(isinstance(value, dict) and set(value) == {'schema', 'correlation', 'step', 'assertion', 'expected', 'actual', 'cleanup', 'events'})
    require(type(value['schema']) is int and value['schema'] == 1)
    require(isinstance(value['correlation'], str) and re.fullmatch(r'diag_[a-f0-9]{32}', value['correlation']) is not None)
    require(value['step'] in REVIEW_STEPS and value['cleanup'] in ('NOT_STARTED', 'CLOSED', 'CLOSE_FAILED'))
    require(value['assertion'] in ('NONE', 'REVIEW_COMPLETE_HTTP', 'REVIEW_HELD_HTTP', 'REVIEW_REPLAY_HTTP', 'APPROVAL_STEPUP_HTTP', 'APPROVAL_HTTP'))
    require(http(value['expected']) and http(value['actual']))
    require((value['assertion'] == 'NONE') == (value['expected'] is None and value['actual'] is None))
    require(isinstance(value['events'], list) and len(value['events']) <= 16)
    for event in value['events']:
        require(isinstance(event, dict) and set(event) == {'step', 'operation', 'status', 'code', 'state', 'version'})
        require(event['step'] in REVIEW_STEPS and event['operation'] in REVIEW_OPERATIONS)
        require(type(event['status']) is int and http(event['status']) and event['code'] in REVIEW_CODES and event['state'] in REVIEW_STATES)
        require(event['version'] is None or type(event['version']) is int and 0 < event['version'] <= 1000000)
        require(event['state'] != 'UNKNOWN' or event['version'] is None)
    # JSON primitives only, reconstructed after strict validation.
    return {key: value[key] for key in ('schema', 'correlation', 'step', 'assertion', 'expected', 'actual', 'cleanup', 'events')}


def _business_return(value):
    # One isolated browser directory per run. Never export raw timing or request data.
    if (not isinstance(value, dict) or set(value) != {'step', 'requests', 'elapsedMs'}
            or value['step'] not in ('NAVIGATE', 'UNPAID', 'OPEN_TRACKING', 'STATION_EVENT', 'VERIFIED')
            or type(value['elapsedMs']) is not int or not 0 <= value['elapsedMs'] <= 210000
            or not isinstance(value['requests'], list) or len(value['requests']) > 24):
        raise ValueError('UNAVAILABLE')
    responses = []
    previous = 0
    for event in value['requests']:
        if (not isinstance(event, dict) or set(event) != {'source', 'status', 'ms'}
                or event['source'] not in ('SESSION', 'SHIPMENT', 'PREPARATION', 'MANAGEMENT')
                or type(event['status']) is not int or not 100 <= event['status'] <= 599
                or type(event['ms']) is not int or not previous <= event['ms'] <= value['elapsedMs']):
            raise ValueError('UNAVAILABLE')
        previous = event['ms']
        responses.append({'source': event['source'], 'status': event['status']})
    return {'step': value['step'], 'responses': responses}


def browser_failures(directory):
    """Reduce private diagnostics to fixed labels, bounded source lines and HTTP codes.

    Never publish names, paths, messages, snippets, stacks, DOM, request or fixture
    values. This diagnostic cannot modify the acceptance result.
    """
    result = {'cases': [], 'unavailable': 0}
    if not directory.is_dir() or directory.is_symlink():
        result['unavailable'] = 1
        return result
    directories = sorted(set(directory.glob('admin-browser-*')) | set(directory.glob('admin-core-browser-*'))
                         | set(directory.glob('customer-browser-*')) | set(directory.glob('operations-browser-*'))
                         | set(directory.glob('network-https-*')))
    budget = 16 * 1024 * 1024
    def read(path, limit=512 * 1024):
        nonlocal budget
        if path.is_symlink() or not path.is_file() or path.stat().st_size > min(limit, budget):
            raise ValueError('UNAVAILABLE')
        with path.open('rb') as stream:
            data = stream.read(min(limit, budget) + 1)
        if len(data) > min(limit, budget):
            raise ValueError('UNAVAILABLE')
        budget -= len(data)
        return json.loads(data)
    for child in directories[:64]:
        try:
            if child.is_symlink() or not child.is_dir():
                raise ValueError('UNAVAILABLE')
            report = read(child / 'safe-browser-results.json')
            if not isinstance(report, dict) or not isinstance(report.get('cases'), list) or len(report['cases']) > 100:
                raise ValueError('UNAVAILABLE')
            customer = child.name.startswith('customer-browser-')
            # Playwright can hit the suite deadline before any case records a failure.
            if customer and report.get('status') == 'timedout':
                result['customerSuiteTimeouts'] = result.get('customerSuiteTimeouts', 0) + 1
            sources = (_CUSTOMER_SOURCES if customer else _OPERATIONS_SOURCES if child.name.startswith('operations-browser-')
                       else _NETWORK_SOURCES if child.name.startswith('network-https-') else _BROWSER_SOURCES)
            failed = [c for c in report['cases'] if isinstance(c, dict) and isinstance(c.get('name'), str) and c['name'] in sources and c.get('status') in ('failed', 'timedOut', 'interrupted')]
            if not failed:
                continue
            diagnostics = read(child / 'browser-private-diagnostics.json')
            if not isinstance(diagnostics, list) or len(diagnostics) > 20:
                raise ValueError('UNAVAILABLE')
            if any(not isinstance(d, dict) or not isinstance(d.get('errors'), list) or len(d['errors']) > 20 for d in diagnostics):
                raise ValueError('UNAVAILABLE')
            for case in failed[:20]:
                source, filename = sources[case['name']]
                errors = [e for d in diagnostics if isinstance(d, dict) and d.get('name') == case['name'] for e in d.get('errors', []) if isinstance(e, dict)]
                if customer and any(not isinstance(e.get(key, ''), str) for e in errors for key in ('message', 'stack')):
                    raise ValueError('UNAVAILABLE')
                text = '\n'.join(str(e.get('message', '')) + '\n' + str(e.get('stack', '')) for e in errors)
                text = re.sub(r'\x1b\[[0-9;]*m', '', text)
                category = next((label for label, needle in (
                    ('STRICT_SELECTOR', 'strict mode violation'), ('TEST_TIMEOUT', 'Test timeout of'),
                    ('ACTION_TIMEOUT', 'TimeoutError'), ('SECURITY_ORIGIN', 'SecurityError')) if needle in text), 'ASSERTION_OR_OTHER')
                lines = {int(v) for v in re.findall(re.escape(filename) + r':([0-9]{1,4}):[0-9]{1,4}\b', text) if 0 < int(v) <= 2000}
                entry = {'source': source, 'status': case['status'], 'kind': category, 'line': next(iter(lines)) if len(lines) == 1 else None}
                if source == 'NETWORK':
                    observations = _network_observation_lines(errors)
                    entry['scenario'] = _NETWORK_SCENARIOS[case['name']]
                    entry['observedLines'] = observations
                    entry['line'] = observations[0] if len(observations) == 1 else None
                if source == 'CUSTOMER_FACILITY':
                    entry['line'] = _customer_case_line(errors, _customer_case_fence(_CUSTOMER_FACILITY))
                    try:
                        marker = read(child / 'facility-stage.json', 4096)
                        if (isinstance(marker, dict) and set(marker) == {'stage'}
                                and isinstance(marker['stage'], str) and marker['stage'] in _FACILITY_STAGES):
                            entry['stage'] = marker['stage']
                    except (OSError, ValueError, RecursionError):
                        pass
                elif customer:
                    entry['line'] = _customer_station_line(errors)
                    try:
                        observation = _customer_station_observation(read(child / 'station-page-private.json', 4096))
                    except (OSError, ValueError, KeyError, TypeError):
                        observation = None
                    if observation is not None:
                        entry.update(observation)
                codes = {}
                for label in ('Expected', 'Received'):
                    values = {int(v) for v in re.findall(r'^\s*' + label + r':\s*([1-5][0-9]{2})\s*$', text, re.M)}
                    if len(values) == 1:
                        codes[label.lower()] = next(iter(values))
                if not customer and len(codes) == 2:
                    entry['httpComparison'] = codes
                if source == 'CORE' and (child / 'safe-business-return.json').exists():
                    try:
                        entry['businessReturn'] = _business_return(read(child / 'safe-business-return.json', 4096))
                    except (OSError, ValueError, TypeError, RecursionError):
                        result['unavailable'] += 1
                if source == 'CORE' and (child / 'safe-core-review.json').exists():
                    try:
                        entry['review'] = review_diagnostic(read(child / 'safe-core-review.json', 8192))
                        if (child / 'safe-core-harness.json').exists():
                            harness = read(child / 'safe-core-harness.json', 1024)
                            if (not isinstance(harness, dict) or set(harness) not in ({'schema', 'correlation', 'setup', 'browser', 'exitCode'}, {'schema', 'correlation', 'setup', 'browser', 'exitCode', 'resources'})
                                or type(harness['schema']) is not int or harness['schema'] != 1
                                or harness['correlation'] != entry['review']['correlation'] or harness['setup'] != 'HOST_STARTED'
                                or harness['browser'] not in ('EXITED', 'TIMED_OUT')
                                or not (harness['exitCode'] is None if harness['browser'] == 'TIMED_OUT' else type(harness['exitCode']) is int and 0 <= harness['exitCode'] <= 255)):
                                raise ValueError('UNAVAILABLE')
                            if 'resources' in harness and (not isinstance(harness['resources'], list) or len(harness['resources']) > 8
                                or any(not isinstance(code, str) or code not in RESOURCE_REASONS for code in harness['resources'])):
                                raise ValueError('UNAVAILABLE')
                            entry['harness'] = harness
                    except (OSError, ValueError, KeyError, TypeError):
                        entry.pop('review', None);entry.pop('harness', None)
                        result['unavailable'] += 1
                if len(result['cases']) < 20:
                    result['cases'].append(entry)
        except (OSError, ValueError, KeyError, TypeError):
            result['unavailable'] += 1
    result['unavailable'] += max(0, len(directories) - 64)
    return result


def classify(source, inventory, max_file_bytes=32 * 1024 * 1024):
    result = {'cases': [], 'unknown_cases': 0, 'unavailable_reports': 0}
    if not source.is_dir() or source.is_symlink():
        result['unavailable_reports'] = 1
        return result
    remaining = 64 * 1024 * 1024
    files = sorted(source.glob('TEST-*.xml'))
    for path in files[:128]:
        try:
            if path.is_symlink() or not path.is_file():
                raise ValueError('UNAVAILABLE')
            with path.open('rb') as stream:
                data = stream.read(min(max_file_bytes, remaining) + 1)
            if len(data) > min(max_file_bytes, remaining):
                raise ValueError('UNAVAILABLE')
            remaining -= len(data)
            suite = ET.fromstring(data)
            for case in suite.iter('testcase'):
                error = case.find('error')
                if error is None:
                    error = case.find('failure')
                if error is None:
                    continue
                name, method = case.get('classname'), case.get('name')
                if method not in inventory.get(name, ()):
                    result['unknown_cases'] += 1
                    continue
                if len(result['cases']) >= 100:
                    result['unknown_cases'] += 1
                    continue
                # Message/stack are examined in memory only; never serialized.
                text = ' '.join((error.get('type', ''), error.get('message', ''), error.text or ''))
                entry = {'suite': name, 'test': method,
                    'kind': bounded_browser_kind(name, method, text, kind(text))}
                location = network_failure_location(name, method, error.text or '')
                if location is not None:
                    entry['location'] = location
                entry.update(notice_failure_context(name, method, text, error.text or ''))
                result['cases'].append(entry)
        except (OSError, ValueError, ET.ParseError):
            result['unavailable_reports'] += 1
    result['unavailable_reports'] += max(0, len(files) - 128)
    return result


# Diagnostic bounds, independent of all verification/acceptance limits.
MAVEN_MAX_FILE_BYTES = 64 * 1024 * 1024
MAVEN_MAX_READ_BYTES = 256 * 1024
MAVEN_MAX_LINE_BYTES = 2048
MAVEN_MAX_MARKERS = 4096
# OPS-06 extends the trusted REQUIRED inventory to129 classes. Keep a finite
# catalog capacity; raw marker, pending-list and output-byte bounds are unchanged.
MAVEN_MAX_SUITES = 256
MAVEN_MAX_PENDING = 16
MAVEN_MAX_OUTPUT_BYTES = 8192
_MAVEN_SUITE = r'[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+'
_MAVEN_START = re.compile(r'\[INFO\] Running (?P<suite>' + _MAVEN_SUITE + r')')
_MAVEN_COMPLETION = re.compile(
    r'\[(?:INFO|WARNING|ERROR)\] Tests run: (?P<tests>[0-9]{1,7}), Failures: (?P<failures>[0-9]{1,7}), '
    r'Errors: (?P<errors>[0-9]{1,7}), Skipped: (?P<skipped>[0-9]{1,7}), Time elapsed: '
    r'[0-9]{1,7}(?:\.[0-9]{1,9})? s(?: <<< (?:FAILURE|ERROR)!)? -- in (?P<suite>' + _MAVEN_SUITE + r')')
_MAVEN_SGR = re.compile(r'\x1b\[[0-9;]{0,32}m')


def _empty_maven_progress(reason):
    return {'availability': 'UNAVAILABLE', 'reason': reason, 'scope': 'TAIL_OBSERVATION_ONLY',
            'tailTruncated': False, 'markersTruncated': False, 'pendingTruncated': False,
            'lastStartedSuite': None, 'lastCompletedSuite': None,
            'observedStarts': 0, 'observedCompletions': 0,
            'pendingKnownCount': 0, 'pendingKnownSuites': []}


def _maven_reparse(info):
    return bool(getattr(info, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400))


def _read_maven_tail(directory):
    """Read one literal regular file through a verified handle, never follow links."""
    root = directory.absolute()
    original_root = root.lstat()
    if (not stat.S_ISDIR(original_root.st_mode) or _maven_reparse(original_root)
            or root.resolve(strict=True) != root):
        raise ValueError('UNSAFE_INPUT')
    path = root / 'maven.log'
    original = path.lstat()
    if not stat.S_ISREG(original.st_mode) or _maven_reparse(original) or original.st_nlink != 1:
        raise ValueError('UNSAFE_INPUT')
    if not 0 <= original.st_size <= MAVEN_MAX_FILE_BYTES:
        raise ValueError('FILE_LIMIT')
    flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0)
    descriptor = os.open(path, flags)
    try:
        with os.fdopen(descriptor, 'rb') as stream:
            descriptor = None
            opened = os.fstat(stream.fileno())
            current_root = root.lstat()
            current = path.lstat()
            if (not stat.S_ISREG(opened.st_mode) or opened.st_nlink != 1
                    or (opened.st_dev, opened.st_ino) != (original.st_dev, original.st_ino)
                    or (current.st_dev, current.st_ino) != (opened.st_dev, opened.st_ino)
                    or not stat.S_ISREG(current.st_mode) or _maven_reparse(current)
                    or (current_root.st_dev, current_root.st_ino) != (original_root.st_dev, original_root.st_ino)
                    or not stat.S_ISDIR(current_root.st_mode) or _maven_reparse(current_root)
                    or root.resolve(strict=True) != root):
                raise ValueError('UNSAFE_INPUT')
            if not 0 <= opened.st_size <= MAVEN_MAX_FILE_BYTES:
                raise ValueError('FILE_LIMIT')
            length = min(opened.st_size, MAVEN_MAX_READ_BYTES)
            offset = opened.st_size - length
            stream.seek(offset)
            data = stream.read(length)
            if len(data) != length:
                raise ValueError('CHANGED_INPUT')
    finally:
        if descriptor is not None:
            os.close(descriptor)
    if offset:
        # Conservatively discard the first boundary line, even if the cut was exact.
        data = data.partition(b'\n')[2]
    # A writer may have been interrupted mid-line; never interpret that suffix.
    lines = data.split(b'\n')[:-1]
    return lines, bool(offset)


# Closed vocabulary only; no private line, goal coordinate, path, URL or message is serialized.
_BUILD_HEADER = re.compile(r"\[INFO\] --- (?:(?:maven-)?(?P<plugin>clean|resources|compiler|surefire|failsafe|jar|spring-boot)(?:-plugin)?):[A-Za-z0-9_.+-]{1,40}:(?P<goal>[A-Za-z-]{1,32}) \([A-Za-z0-9_. -]{1,80}\) @ [A-Za-z0-9_.-]{1,80} ---")
_BUILD_PHASES = {('clean', 'clean'): 'CLEAN', ('resources', 'resources'): 'MAIN_RESOURCES',
    ('resources', 'testResources'): 'TEST_RESOURCES', ('compiler', 'compile'): 'MAIN_COMPILE',
    ('compiler', 'testCompile'): 'TEST_COMPILE', ('surefire', 'test'): 'UNIT_TEST_BOOTSTRAP',
    ('failsafe', 'integration-test'): 'INTEGRATION_TEST_BOOTSTRAP', ('failsafe', 'verify'): 'INTEGRATION_VERIFY',
    ('jar', 'jar'): 'PACKAGE', ('spring-boot', 'repackage'): 'PACKAGE'}
_BUILD_ERRORS = (
    ('COMPILATION_FAILURE', re.compile(r'COMPILATION ERROR|Compilation failure')),
    ('DEPENDENCY_RESOLUTION', re.compile(r'Could not resolve dependencies|Could not transfer artifact|Could not find artifact|Failed to collect dependencies')),
    ('PLUGIN_RESOLUTION', re.compile(r'Plugin .* could not be resolved|No plugin found for prefix|Error resolving version for plugin')),
    ('PROJECT_MODEL', re.compile(r'Some problems were encountered while processing the POMs|Non-resolvable parent POM|The build could not read')),
    ('PLUGIN_EXECUTION', re.compile(r'Failed to execute goal')),
)
_BUILD_TRANSPORT = (
    ('HTTP_UNAUTHORIZED', re.compile(r'(?:status code|HTTP Status): 401(?:\D|$)')),
    ('HTTP_FORBIDDEN', re.compile(r'(?:status code|HTTP Status): 403(?:\D|$)')),
    ('HTTP_RATE_LIMITED', re.compile(r'(?:status code|HTTP Status): 429(?:\D|$)')),
    ('HTTP_SERVER_ERROR', re.compile(r'(?:status code|HTTP Status): 5[0-9]{2}(?:\D|$)')),
    ('TLS_FAILURE', re.compile(r'PKIX path building failed|SSLHandshakeException')),
    ('CONNECTION_FAILURE', re.compile(r'Connection refused|UnknownHostException|Connect timed out|Read timed out')),
)


def _maven_pre_report(lines):
    """Bounded tail observations, not proof of root cause or authority to retry/change trust."""
    phase = 'UNKNOWN'
    failures, transports = set(), set()
    for raw in lines:
        if len(raw) > MAVEN_MAX_LINE_BYTES:
            continue
        try:
            line = _MAVEN_SGR.sub('', raw.removesuffix(b'\r').decode('ascii'))
        except UnicodeDecodeError:
            continue
        header = _BUILD_HEADER.fullmatch(line)
        if header:
            phase = _BUILD_PHASES.get((header['plugin'], header['goal']), phase)
        if not line.startswith('[ERROR] '):
            continue
        observed = {code for code, pattern in _BUILD_ERRORS if pattern.search(line)}
        failures.update(observed)
        if observed:
            transports.update(code for code, pattern in _BUILD_TRANSPORT if pattern.search(line))
    return {'scope': 'BOUNDED_PRE_REPORT_MARKERS_ONLY', 'lastObservedPhase': phase,
            'failureMarkers': sorted(failures), 'transportMarkers': sorted(transports),
            'rootCauseEstablished': False}


def maven_progress(directory, inventory):
    """Observe bounded known-suite markers, not test success, completeness or cause.

    Only canonical literals from the existing trusted report inventory can leave
    this function. Pending means an observed start without a later observed end
    in this tail, not proof that that suite is currently running or responsible.
    """
    if (not isinstance(inventory, dict) or not 0 < len(inventory) <= MAVEN_MAX_SUITES
            or any(type(name) is not str or len(name) > 256 or re.fullmatch(_MAVEN_SUITE, name) is None for name in inventory)):
        return _empty_maven_progress('INVALID_INVENTORY')
    canonical = {name: name for name in inventory}
    try:
        if not isinstance(directory, Path):
            return _empty_maven_progress('UNSAFE_INPUT')
        lines, truncated = _read_maven_tail(directory)
        result = _empty_maven_progress('NO_KNOWN_MARKERS')
        result.update(availability='AVAILABLE', tailTruncated=truncated)
        pending = set()
        for raw in lines:
            if len(raw) > MAVEN_MAX_LINE_BYTES:
                continue
            try:
                line = _MAVEN_SGR.sub('', raw.removesuffix(b'\r').decode('ascii'))
            except UnicodeDecodeError:
                continue
            start = _MAVEN_START.fullmatch(line)
            completion = _MAVEN_COMPLETION.fullmatch(line)
            match = start or completion
            if match is None or match['suite'] not in canonical:
                continue
            if completion and sum(int(completion[key]) for key in ('failures', 'errors', 'skipped')) > int(completion['tests']):
                continue
            if result['observedStarts'] + result['observedCompletions'] >= MAVEN_MAX_MARKERS:
                result['markersTruncated'] = True
                break
            suite = canonical[match['suite']]
            if start:
                result['observedStarts'] += 1
                result['lastStartedSuite'] = suite
                pending.add(suite)
            else:
                result['observedCompletions'] += 1
                result['lastCompletedSuite'] = suite
                pending.discard(suite)
        result['pendingKnownCount'] = len(pending)
        result['pendingKnownSuites'] = sorted(pending)[:MAVEN_MAX_PENDING]
        result['pendingTruncated'] = len(pending) > MAVEN_MAX_PENDING
        if result['observedStarts'] or result['observedCompletions']:
            result['reason'] = 'OBSERVED'
        if not result['observedStarts'] and not result['observedCompletions']:
            result['buildObservation'] = _maven_pre_report(lines)
        if len(json.dumps(result, sort_keys=True).encode('ascii')) > MAVEN_MAX_OUTPUT_BYTES:
            return _empty_maven_progress('OUTPUT_LIMIT')
        return result
    except FileNotFoundError:
        return _empty_maven_progress('MISSING_INPUT')
    except ValueError as error:
        reason = next((code for code in ('UNSAFE_INPUT', 'FILE_LIMIT', 'CHANGED_INPUT') if error.args == (code,)), 'UNSAFE_INPUT')
        return _empty_maven_progress(reason)
    except OSError:
        return _empty_maven_progress('IO_ERROR')
    except Exception:
        # Diagnostic failure must not replace the existing classification/exit.
        return _empty_maven_progress('DIAGNOSTIC_UNAVAILABLE')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--browser-private', type=Path)
    args = parser.parse_args()
    spec = importlib.util.spec_from_file_location('report_inventory', Path(__file__).with_name('verify-reports.py'))
    reports = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(reports)
    print('SAFE_FAILURE_KINDS ' + json.dumps(classify(args.source, reports.REQUIRED), sort_keys=True))
    if args.browser_private is not None:
        print('SAFE_BROWSER_FAILURES ' + json.dumps(browser_failures(args.browser_private), sort_keys=True))
        print('SAFE_OPERATIONS_FAILURES ' + json.dumps(operations_failure_locations(args.browser_private), sort_keys=True))
        print('SAFE_MAVEN_PROGRESS ' + json.dumps(maven_progress(args.browser_private, reports.REQUIRED), sort_keys=True))
