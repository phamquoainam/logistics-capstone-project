"""Checks for the same public POM/JAR copier used in CI and the Docker builder."""
import hashlib
import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / 'scripts/ci/maven-public.sh'
LOCK = SCRIPT.with_suffix('.sha256')


class MavenPublicInputs(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.script = self.root / SCRIPT.name
        shutil.copyfile(SCRIPT, self.script)
        self.source = self.root / 'source'
        self.output = self.root / 'fresh repo'
        self.jar = 'org/example/lib/1/lib-1.jar'
        self.pom = 'org/example/lib/1/lib-1.pom'
        self.files = {self.jar: b'jar', self.pom: b'pom'}
        for name, body in self.files.items():
            path = self.source / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(body)
        self.lock = self.root / LOCK.name
        self.records = ''.join(hashlib.sha256(data).hexdigest() + '  ' + path + '\n'
                               for path, data in self.files.items())
        self.lock.write_bytes(self.records.encode())

    def invoke(self, success=False):
        result = subprocess.run(['bash', str(self.script), str(self.source), str(self.output)],
                                capture_output=True, timeout=20)
        self.assertEqual(success, result.returncode == 0, result.stderr)
        self.assertEqual([], list(self.root.glob('fresh repo.tmp.*')))

    def test_only_verified_public_inputs_are_copied(self):
        for extra in ('settings.xml', '_remote.repositories', 'unlisted.jar', 'tests.xml'):
            (self.source / extra).write_bytes(b'private')
        self.invoke(True)
        self.assertEqual(self.files, {p.relative_to(self.output).as_posix(): p.read_bytes()
                                     for p in self.output.rglob('*') if p.is_file()})
        self.invoke()  # never overlay a working repository

    def test_missing_or_changed_dependency_never_installs(self):
        (self.source / self.jar).write_bytes(b'wrong')
        self.invoke()
        self.assertFalse(self.output.exists())
        (self.source / self.jar).unlink()
        self.invoke()
        self.assertFalse(self.output.exists())

    def test_link_is_not_followed_even_if_content_matches(self):
        jar = self.source / self.jar
        outside = self.root / 'outside'
        jar.rename(outside)
        jar.symlink_to(outside)
        self.invoke()
        self.assertFalse(self.output.exists())

    def test_reject_ambiguous_or_unsafe_lock_before_copy(self):
        for name in ('../x.jar', 'a/../b.pom', '/x.jar', 'a/x-SNAPSHOT.jar',
                     'a/settings.xml', 'a/b.jar other', self.pom, '-a/x.pom'):
            with self.subTest(name=name):
                self.lock.write_bytes(self.records.replace(self.jar, name).encode())
                self.invoke()
                self.assertFalse(self.output.exists())

    def test_docker_context_keeps_only_locked_maven_build_paths(self):
        rules = (ROOT / '.dockerignore').read_text(encoding='utf-8').splitlines()
        prefix = '!scripts/ci/.maven-public/'
        paths = [line[66:] for line in LOCK.read_text(encoding='ascii').splitlines()]
        expected = [prefix + path for path in paths if 'build' in path.split('/')[:-1]]
        self.assertCountEqual(expected, [rule for rule in rules if rule.startswith(prefix)])
        for rule in expected:
            self.assertGreater(rules.index(rule), rules.index('**/build'))

    def test_pinned_inputs_and_cold_mode(self):
        records = LOCK.read_text(encoding='ascii').splitlines()
        self.assertTrue(records)
        self.assertEqual(len(records), len({row[66:] for row in records}))
        for row in records:
            self.assertRegex(row, r'^[a-f0-9]{64}  [A-Za-z0-9_./+-]+\.(pom|jar)$')
            self.assertNotIn('SNAPSHOT', row)
        for workflow in ('backend-verification','backend-postgres-partition','portable-baseline'):
            body = (ROOT / '.github/workflows' / (workflow + '.yml')).read_text()
            self.assertIn("github.event_name != 'workflow_dispatch'", body)
            self.assertIn("hashFiles('scripts/ci/maven-public.sha256')", body)
            self.assertNotIn('restore-keys:', body)
            self.assertRegex(body, r'actions/cache/restore@[0-9a-f]{40}\b')

    def test_manual_cache_is_explicit_and_cold_remains_the_default(self):
        workflows = ROOT / '.github/workflows'
        backend = (workflows / 'backend-verification.yml').read_text()
        partition = (workflows / 'backend-postgres-partition.yml').read_text()
        self.assertIn('type: choice\n        default: cold\n        options: [cold, verified-cache]', backend)
        self.assertIn('maven_mode:\n        type: string\n        default: cold', partition)
        selected = "${{ github.event_name == 'workflow_dispatch' && inputs.maven_mode || 'verified-cache' }}"
        self.assertEqual(3, backend.count(selected))  # shell plus both reusable PG jobs
        self.assertIn('MAVEN_INPUT_MODE: ${{ inputs.maven_mode }}', partition)
        for body in (backend, partition):
            for name in ('Restore public Maven inputs', 'Select and verify public dependencies',
                         'Save only the locked public POM'):
                step = body.split('- name: ' + name, 1)[1].split('\n      - name:', 1)[0]
                expression = re.search(r'(?m)^        if: (.+)$', step).group(1)
                cache_miss = "steps.public_maven.outputs.cache-matched-key == ''"
                if name.startswith(('Select', 'Save')):
                    self.assertIn(cache_miss, expression)
                for event, mode, hit, expected in (
                        ('pull_request', '', False, True), ('push', '', False, True),
                        ('workflow_dispatch', 'cold', False, False),
                        ('workflow_dispatch', 'cold', True, False),
                        ('workflow_dispatch', 'verified-cache', False, True),
                        ('workflow_dispatch', 'verified-cache', True, name.startswith('Restore'))):
                    with self.subTest(step=name, event=event, mode=mode, hit=hit):
                        resolved = expression.replace('github.event_name', repr(event)).replace(
                            'inputs.maven_mode', repr(mode)).replace(cache_miss, repr(not hit)).replace(
                                '||', 'or').replace('&&', 'and')
                        self.assertEqual(expected, eval(resolved, {'__builtins__': {}}, {}))
        portable = (workflows / 'portable-baseline.yml').read_text()
        self.assertNotIn('maven_mode', portable)

    @unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'Requires the POSIX CI shell')
    def test_cold_cache_hit_and_invalid_mode_fail_before_touching_maven(self):
        script = ROOT / 'scripts/ci/run-backend.sh'
        for mode, hit in (('cold', 'true'), ('private-injected-mode', ''), ('cold\nprivate-injected-mode', '')):
            with self.subTest(mode=mode, hit=hit):
                temporary = self.root / 'runner-not-created'
                env = dict(os.environ, MAVEN_INPUT_MODE=mode, PUBLIC_MAVEN_HIT=hit,
                           RUNNER_TEMP=str(temporary))
                result = subprocess.run(['bash', str(script), 'h2'], env=env,
                                        capture_output=True, text=True, timeout=5)
                self.assertEqual(2, result.returncode)
                self.assertFalse(temporary.exists())
                self.assertNotIn('private-injected-mode', result.stdout + result.stderr)
