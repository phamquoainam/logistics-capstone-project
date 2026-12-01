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
                        FIXTURE_TGZ=str(self.tgz), FIXTURE_WGET_EXIT='0', FIXTURE_CURL_EXIT='0')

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

    def test_existing_bootstrap_category_and_oversize_fail_closed(self):
        result = self.diagnostic('failed to unzip\nMVNW_DOWNLOAD_FAILURE client=WGET exit_code=4\n')
        self.assertIn('category=EXTRACT_FAILED', result)
        self.assertNotIn('MAVEN_DOWNLOAD_DIAGNOSTIC', result)
        result = self.diagnostic('private-secret' * 6000)
        self.assertIn('category=UNKNOWN', result)
        self.assertNotIn('private-secret', result)


if __name__ == '__main__':
    unittest.main()
