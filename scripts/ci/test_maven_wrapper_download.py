"""Offline execution of the real POSIX wrapper; no network or backend mocks."""
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
import zipfile


ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'Requires the POSIX CI shell')
class MavenWrapperDownloadTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='wrapper-download-')
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.work = self.root / 'project with spaces'
        self.work.mkdir()
        shutil.copyfile(ROOT / 'app/backend/mvnw', self.work / 'mvnw')
        self.props = self.work / '.mvn/wrapper/maven-wrapper.properties'
        self.props.parent.mkdir(parents=True)
        self.props.write_text('distributionUrl=https://synthetic.invalid/apache-maven-3.10.0-bin.zip\n')
        self.bin = self.root / 'bin'
        self.bin.mkdir()
        # Real extraction of a tiny, synthetic distribution exercises atomic install.
        payload = b'#!/bin/sh\nprintf "Apache Maven 3.10.0\\n"\n'
        self.zip = self.root / 'distribution.zip'
        with zipfile.ZipFile(self.zip, 'w') as archive:
            entry = zipfile.ZipInfo('apache-maven-3.10.0/bin/mvn')
            entry.external_attr = 0o100755 << 16
            archive.writestr(entry, payload)
        self.tgz = self.root / 'distribution.tar.gz'
        with tarfile.open(self.tgz, 'w:gz') as archive:
            entry = tarfile.TarInfo('apache-maven-3.10.0/bin/mvn')
            entry.size, entry.mode = len(payload), 0o755
            archive.addfile(entry, io.BytesIO(payload))
        self.calls = self.root / 'calls.jsonl'
        client = '''import json,os,sys,shutil
from pathlib import Path
name=Path(sys.argv[0]).name
with open(os.environ['FIXTURE_CALLS'],'a') as f:f.write(json.dumps({'client':name,'args':sys.argv[1:]})+'\\n')
target=Path(sys.argv[sys.argv.index('-O' if name=='wget' else '-o')+1])
code=int(os.environ['FIXTURE_'+name.upper()+'_EXIT'])
if name=='curl' and '--write-out' in sys.argv and os.environ.get('FIXTURE_CURL_HTTP'):
 print(os.environ['FIXTURE_CURL_HTTP'],end='')
if code:
 target.write_bytes(b'partial-untrusted-download')
 raise SystemExit(code)
if name=='curl' and target.exists():raise SystemExit(97)
url=next(v for v in sys.argv[1:] if v.startswith('https://'))
shutil.copyfile(os.environ['FIXTURE_TGZ' if url.endswith('.tar.gz') else 'FIXTURE_ZIP'],target)
'''
        for name in ('wget', 'curl'):
            path = self.bin / name
            path.write_text('#!' + sys.executable + '\n' + client)
            path.chmod(0o755)
        self.env = os.environ.copy()
        for key in ('MVNW_USERNAME', 'MVNW_PASSWORD', 'MVNW_REPOURL', 'MVNW_VERBOSE'):
            self.env.pop(key, None)
        self.env.update(PATH=str(self.bin) + os.pathsep + self.env['PATH'],
                        MAVEN_USER_HOME=str(self.root / 'fresh-maven'),
                        FIXTURE_CALLS=str(self.calls), FIXTURE_ZIP=str(self.zip),
                        FIXTURE_TGZ=str(self.tgz), FIXTURE_WGET_EXIT='0', FIXTURE_CURL_EXIT='0',
                        FIXTURE_CURL_HTTP='')

    def run_wrapper(self):
        result = subprocess.run(['bash', str(self.work / 'mvnw'), '--version'],
                                env=self.env, capture_output=True, text=True, timeout=15)
        calls = [json.loads(v) for v in self.calls.read_text().splitlines()] if self.calls.exists() else []
        return result, calls

    def assert_not_installed(self):
        self.assertEqual([], list((self.root / 'fresh-maven').rglob('bin/mvn')))

    def test_successful_wget_does_not_call_curl(self):
        result, calls = self.run_wrapper()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('Apache Maven 3.10.0', result.stdout)
        self.assertEqual(['wget'], [v['client'] for v in calls])

    def test_network_and_server_failures_fall_back_without_reusing_partial_archive(self):
        for code in (4, 7, 8):
            with self.subTest(code=code):
                self.env['MAVEN_USER_HOME'] = str(self.root / ('fresh-' + str(code)))
                self.env['FIXTURE_WGET_EXIT'] = str(code)
                self.calls.unlink(missing_ok=True)
                result, calls = self.run_wrapper()
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn('Apache Maven 3.10.0', result.stdout)
                self.assertEqual(['wget', 'curl'], [v['client'] for v in calls])
                self.assertEqual([v for v in calls[0]['args'] if v.startswith('https://')],
                                 [v for v in calls[1]['args'] if v.startswith('https://')])
                self.assertNotIn('partial-untrusted-download', result.stdout)

    def test_argument_filesystem_certificate_and_auth_fail_without_fallback(self):
        for code in (1, 2, 3, 5, 6):
            with self.subTest(code=code):
                self.env['FIXTURE_WGET_EXIT'] = str(code)
                self.calls.unlink(missing_ok=True)
                result, calls = self.run_wrapper()
                self.assertNotEqual(0, result.returncode)
                self.assertEqual(['wget'], [v['client'] for v in calls])
                self.assert_not_installed()

    def test_both_clients_fail_without_installing_distribution(self):
        self.env.update(FIXTURE_WGET_EXIT='4', FIXTURE_CURL_EXIT='22')
        result, calls = self.run_wrapper()
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(['wget', 'curl'], [v['client'] for v in calls])
        self.assertIn('curl: Failed to fetch', result.stderr)
        self.assert_not_installed()

    def test_curl_attempts_are_bounded_and_tls_is_not_disabled(self):
        self.env['FIXTURE_WGET_EXIT'] = '4'
        result, calls = self.run_wrapper()
        self.assertEqual(0, result.returncode, result.stderr)
        args = calls[1]['args']
        for flag, value in (('--retry', '2'), ('--retry-delay', '1'), ('--retry-max-time', '90'),
                            ('--connect-timeout', '10'), ('--max-time', '30')):
            self.assertEqual(value, args[args.index(flag) + 1])
        self.assertIn('-f', args)
        self.assertIn('-L', args)
        self.assertNotIn('-k', args)
        self.assertNotIn('--insecure', args)

    def test_failed_curl_reports_exact_http_status_without_installing(self):
        self.env.update(FIXTURE_WGET_EXIT='8', FIXTURE_CURL_EXIT='22', FIXTURE_CURL_HTTP='403')
        result, calls = self.run_wrapper()
        self.assertNotEqual(0, result.returncode)
        self.assertIn('MVNW_DOWNLOAD_FAILURE client=CURL exit_code=22', result.stderr)
        self.assertIn('MVNW_DOWNLOAD_HTTP_STATUS client=CURL status=403', result.stderr)
        self.assertEqual('%{http_code}', calls[1]['args'][calls[1]['args'].index('--write-out') + 1])
        self.assert_not_installed()

    def test_http_status_capture_does_not_echo_malformed_or_private_stdout(self):
        self.env.update(FIXTURE_WGET_EXIT='8', FIXTURE_CURL_EXIT='22')
        for value in ('403\nprivate-token', '403 https://secret.invalid/private-token', '000', '200', '600', '403404'):
            with self.subTest(value=value):
                self.env['FIXTURE_CURL_HTTP'] = value
                result, _ = self.run_wrapper()
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn('MVNW_DOWNLOAD_HTTP_STATUS', result.stderr)
                self.assertNotIn('private-token', result.stdout + result.stderr)
                self.assertNotIn('secret.invalid', result.stdout + result.stderr)
                self.assert_not_installed()

    def test_invalid_archive_never_installs_or_executes_maven(self):
        self.env['FIXTURE_WGET_EXIT'] = '4'
        self.zip.write_bytes(b'not-an-archive')
        self.tgz.write_bytes(b'not-an-archive')
        result, calls = self.run_wrapper()
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(['wget', 'curl'], [v['client'] for v in calls])
        self.assert_not_installed()

    def test_checksum_failure_remains_fatal_after_fallback(self):
        self.env['FIXTURE_WGET_EXIT'] = '4'
        with self.props.open('a') as f:
            f.write('distributionSha256Sum=' + '0' * 64 + '\n')
        result, calls = self.run_wrapper()
        self.assertNotEqual(0, result.returncode)
        self.assertIn('Failed to validate Maven distribution SHA-256', result.stderr)
        self.assertEqual(['wget', 'curl'], [v['client'] for v in calls])
        self.assert_not_installed()

    def test_valid_configured_checksum_still_installs_after_fallback(self):
        self.env['FIXTURE_WGET_EXIT'] = '4'
        archive = self.zip if shutil.which('unzip') else self.tgz
        with self.props.open('a') as f:
            f.write('distributionSha256Sum=' + hashlib.sha256(archive.read_bytes()).hexdigest() + '\n')
        result, calls = self.run_wrapper()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('Apache Maven 3.10.0', result.stdout)
        self.assertEqual(['wget', 'curl'], [v['client'] for v in calls])

    def test_missing_curl_remains_a_failed_download(self):
        (self.bin / 'curl').unlink()
        for name in ('uname', 'dirname', 'basename', 'tr', 'mktemp', 'mkdir', 'rm',
                     'tar', 'gzip', 'mv', 'unzip', 'sha256sum', 'shasum', 'ls'):
            path = shutil.which(name)
            if path:
                (self.bin / name).symlink_to(path)
        self.env.update(PATH=str(self.bin), FIXTURE_WGET_EXIT='4')
        result = subprocess.run([shutil.which('bash'), str(self.work / 'mvnw'), '--version'],
                                env=self.env, capture_output=True, text=True, timeout=15)
        self.assertNotEqual(0, result.returncode)
        self.assertIn('wget: Failed to fetch', result.stderr)
        self.assert_not_installed()

    def test_authenticated_java_downloader_branch_is_unchanged(self):
        java_bin = self.root / 'jdk/bin'
        java_bin.mkdir(parents=True)
        (java_bin / 'javac').write_text('#!/bin/sh\nexit 0\n')
        (java_bin / 'javac').chmod(0o755)
        java = java_bin / 'java'
        java.write_text('#!' + sys.executable + '''
import os,sys,shutil,json
with open(os.environ['FIXTURE_CALLS'],'a') as f:f.write(json.dumps({'client':'java'})+'\\n')
shutil.copyfile(os.environ['FIXTURE_TGZ' if sys.argv[-2].endswith('.tar.gz') else 'FIXTURE_ZIP'],sys.argv[-1])
''')
        java.chmod(0o755)
        self.env.update(JAVA_HOME=str(java_bin.parent), MVNW_USERNAME='synthetic-user',
                        MVNW_PASSWORD='synthetic-secret')
        result, calls = self.run_wrapper()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(['java'], [v['client'] for v in calls])
        self.assertIn('Apache Maven 3.10.0', result.stdout)
        self.assertNotIn('synthetic-user', result.stdout + result.stderr)
        self.assertNotIn('synthetic-secret', result.stdout + result.stderr)



@unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'Requires the POSIX CI shell')
class MainArtifactPreparationTests(unittest.TestCase):
    def execute(self, mode='postgres', package_exit=0, verify_exit=0, private_logs=None):
        source = (ROOT / 'scripts/ci/run-backend.sh').read_text(encoding='utf-8')
        script = source.split('code=0\n# Build the same-checkout Main artifact', 1)[1]
        script = 'code=0\n# Build the same-checkout Main artifact' + script.split(
            "printf 'CI_PHASE_TIMING phase=MAVEN_CLEAN_VERIFY", 1)[0]
        with tempfile.TemporaryDirectory(prefix='main-artifact-') as directory:
            root = Path(directory)
            (root / 'private').mkdir()
            (root / 'mvnw').write_text("""#!/usr/bin/env bash
printf '%s\\n' "$*" >> calls
case " $* " in
  *" package "*)
    if [[ "$PACKAGE_EXIT" != 0 ]]; then
      printf '[ERROR] Could not transfer artifact https://private.invalid/private-canary status code: 429\\n'
      exit "$PACKAGE_EXIT"
    fi
    mkdir -p target
    printf 'same-checkout-main' > target/backend-0.0.1-SNAPSHOT.jar ;;
  *" verify "*)
    [[ " $* " != *" -DskipTests "* ]] || exit 91
    rm -rf -- target
    if [[ "$MODE" == postgres ]]; then
      [[ -f private/backend-main.jar ]] || exit 92
      [[ " $* " == *" -Dtest.pod.full-application=true "* ]] || exit 93
      [[ " $* " == *" -Dtest.pod.full-application-jar=private/backend-main.jar "* ]] || exit 94
    fi
    exit "$VERIFY_EXIT" ;;
  *) exit 95 ;;
esac
""", encoding='utf-8', newline='\n')
            env = os.environ.copy()
            env.update(MODE=mode, PACKAGE_EXIT=str(package_exit), VERIFY_EXIT=str(verify_exit))
            prefix = 'set -euo pipefail\nmode="$MODE"\nprivate=private\nargs=(-B "-Dtest=original-selector")\n'
            result = subprocess.run([shutil.which('bash'), '-c', prefix + script + '\nexit "$code"\n'],
                                    cwd=root, env=env, capture_output=True, text=True, timeout=15)
            calls = (root / 'calls').read_text().splitlines()
            jar = (root / 'private/backend-main.jar')
            if private_logs is not None:
                for name in ('main-artifact.log', 'maven.log'):
                    path = root / 'private' / name
                    private_logs[name] = path.read_text() if path.exists() else None
            return result, calls, jar.read_bytes() if jar.exists() else None

    def test_packaged_same_checkout_artifact_survives_the_mandatory_clean_verify(self):
        result, calls, jar = self.execute()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(2, len(calls))
        self.assertIn('-DskipTests clean package', calls[0])
        self.assertNotIn('-DskipTests', calls[1])
        self.assertTrue(calls[1].endswith('clean verify'))
        self.assertTrue(all('-Dtest=original-selector' in call for call in calls))
        self.assertEqual(b'same-checkout-main', jar)

    def test_packaging_and_verification_failures_are_not_converted_to_success(self):
        result, calls, jar = self.execute(package_exit=23)
        self.assertEqual(23, result.returncode)
        self.assertEqual(1, len(calls))
        self.assertIsNone(jar)
        result, calls, _ = self.execute(verify_exit=24)
        self.assertEqual(24, result.returncode)
        self.assertEqual(2, len(calls))

    def test_other_backend_modes_run_only_full_clean_verify(self):
        for mode in ('h2', 'architecture'):
            result, calls, jar = self.execute(mode=mode)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(['-B -Dtest=original-selector clean verify'], calls)
            self.assertIsNone(jar)

    def test_failed_packaging_keeps_private_diagnostics_without_running_verify_or_echoing_them(self):
        logs = {}
        result, calls, jar = self.execute(package_exit=23, private_logs=logs)
        self.assertEqual(23, result.returncode)
        self.assertEqual(1, len(calls))
        self.assertIsNone(jar)
        self.assertIn('Could not transfer artifact', logs['main-artifact.log'])
        self.assertEqual(logs['main-artifact.log'], logs['maven.log'])
        self.assertNotIn('private-canary', result.stdout + result.stderr)
        self.assertNotIn('private.invalid', result.stdout + result.stderr)


class MavenBootstrapPrivacyTests(unittest.TestCase):
    def diagnostic(self, text):
        source = (ROOT / 'scripts/ci/run-backend.sh').read_text(encoding='utf-8')
        script = source.split("<<'BOOTSTRAP_DIAGNOSTIC'\n", 1)[1].split('\nBOOTSTRAP_DIAGNOSTIC', 1)[0]
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'bootstrap-private.log'
            path.write_text(text, encoding='utf-8')
            env = os.environ.copy()
            env.update(RUNNER_OS='Linux', RUNNER_ARCH='X64')
            return subprocess.run([sys.executable, '-c', script, str(path), '1'],
                                  env=env, capture_output=True, text=True, check=True).stdout

    def test_transport_error_codes_are_finite_and_private_values_are_not_echoed(self):
        result = self.diagnostic('wget: Failed to fetch https://secret.invalid/private-token\n'
                                 'password=private-secret\nMVNW_DOWNLOAD_FAILURE client=WGET exit_code=4\n'
                                 'MVNW_DOWNLOAD_FAILURE client=CURL exit_code=60\n')
        self.assertIn('category=DOWNLOAD_FAILED', result)
        self.assertIn('client=WGET exit_code=4 category=NETWORK_FAILURE', result)
        self.assertIn('client=CURL exit_code=60 category=TLS_VALIDATION_FAILED', result)
        for secret in ('secret.invalid', 'private-token', 'private-secret', 'password', 'https://'):
            self.assertNotIn(secret, result)

    def test_unknown_clients_out_of_range_and_ambiguous_markers_are_not_reported(self):
        for markers in ('client=SECRET exit_code=4', 'client=WGET exit_code=256',
                        'client=WGET exit_code=4 injected-secret',
                        'client=WGET exit_code=4\nMVNW_DOWNLOAD_FAILURE client=WGET exit_code=8'):
            result = self.diagnostic('wget: Failed to fetch https://synthetic.invalid/archive\nMVNW_DOWNLOAD_FAILURE ' + markers + '\n')
            self.assertNotIn('MAVEN_DOWNLOAD_DIAGNOSTIC', result)
            self.assertNotIn('injected-secret', result)

    def test_http_status_is_forwarded_only_as_allowlisted_numbers_and_categories(self):
        for status, category in ((401, 'AUTHENTICATION_REQUIRED'), (403, 'FORBIDDEN'),
                                 (404, 'NOT_FOUND'), (408, 'REQUEST_TIMEOUT'),
                                 (429, 'RATE_LIMITED'), (503, 'SERVER_ERROR')):
            with self.subTest(status=status):
                result = self.diagnostic('curl: Failed to fetch https://secret.invalid/private-token\n'
                                         'Cookie: private-secret\nMVNW_DOWNLOAD_FAILURE client=CURL exit_code=22\n'
                                         f'MVNW_DOWNLOAD_HTTP_STATUS client=CURL status={status}\n')
                self.assertIn(f'MAVEN_HTTP_DIAGNOSTIC client=CURL status_code={status} category={category}', result)
                for secret in ('https://', 'secret.invalid', 'private-token', 'private-secret', 'Cookie'):
                    self.assertNotIn(secret, result)

    def test_http_status_rejects_ambiguity_missing_http_failure_and_injection(self):
        base = 'curl: Failed to fetch https://secret.invalid/archive\n'
        for markers in ('MVNW_DOWNLOAD_HTTP_STATUS client=CURL status=403\n',
                        'MVNW_DOWNLOAD_FAILURE client=CURL exit_code=60\nMVNW_DOWNLOAD_HTTP_STATUS client=CURL status=403\n',
                        'MVNW_DOWNLOAD_FAILURE client=CURL exit_code=22\nMVNW_DOWNLOAD_HTTP_STATUS client=CURL status=600\n',
                        'MVNW_DOWNLOAD_FAILURE client=CURL exit_code=22\nMVNW_DOWNLOAD_HTTP_STATUS client=CURL status=403 private-secret\n',
                        'MVNW_DOWNLOAD_FAILURE client=CURL exit_code=22\nMVNW_DOWNLOAD_HTTP_STATUS client=CURL status=403\nMVNW_DOWNLOAD_HTTP_STATUS client=CURL status=404\n'):
            with self.subTest(markers=markers):
                result = self.diagnostic(base + markers)
                self.assertNotIn('MAVEN_HTTP_DIAGNOSTIC', result)
                self.assertNotIn('private-secret', result)
                self.assertNotIn('secret.invalid', result)

    def test_existing_bootstrap_category_and_oversize_fail_closed(self):
        result = self.diagnostic('failed to unzip\nMVNW_DOWNLOAD_FAILURE client=WGET exit_code=4\n')
        self.assertIn('category=EXTRACT_FAILED', result)
        self.assertNotIn('MAVEN_DOWNLOAD_DIAGNOSTIC', result)
        result = self.diagnostic('private-secret' * 6000)
        self.assertIn('category=UNKNOWN', result)
        self.assertNotIn('private-secret', result)


if __name__ == '__main__':
    unittest.main()
