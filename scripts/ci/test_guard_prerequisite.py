"""Guard deduplication must not let required verification checks skip to success."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import textwrap
import unittest


WORKFLOW = Path(__file__).resolve().parents[2] / '.github/workflows/backend-verification.yml'
COMMAND = "python3 -B -m unittest discover -s scripts/ci -p 'test_*.py' -v"


class ReportGuardPrerequisiteTests(unittest.TestCase):
    def setUp(self):
        self.workflow = WORKFLOW.read_text(encoding='utf-8')
        self.verify = self.workflow.split('\n  verify:\n', 1)[1].split('\n  postgres_primary:\n', 1)[0]
        self.postgres = self.workflow.split('\n  postgres:\n', 1)[1]
        self.partition = WORKFLOW.with_name('backend-postgres-partition.yml').read_text(encoding='utf-8')

    def test_all_required_modes_depend_on_one_identical_guard_execution(self):
        self.assertIn('\n  report_guards:\n', self.workflow)
        guard = self.workflow.split('\n  report_guards:\n', 1)[1].split('\n  verify:\n', 1)[0]
        self.assertEqual(1, self.workflow.count(COMMAND))
        self.assertIn(COMMAND, guard)
        self.assertNotIn(COMMAND, self.verify)
        self.assertRegex(self.verify, r'(?m)^    needs: report_guards$')
        self.assertIn("    if: ${{ !cancelled() || needs.report_guards.result == 'cancelled' }}", self.verify)
        self.assertNotIn('continue-on-error:', guard + self.verify)

    def test_required_names_and_explicit_finite_job_limits_are_preserved(self):
        modes = re.findall(r'- mode: (\w+)\n\s+name: ([^\n]+)\n(?:\s+#[^\n]*\n)*\s+timeout_minutes: (\d+)', self.verify)
        self.assertEqual([('architecture', 'Architecture gate', '30'),
                          ('h2', 'Backend default / H2', '30')], modes)
        self.assertIn('name: Backend PostgreSQL 18', self.postgres)
        self.assertIn('timeout-minutes: 10', self.postgres)
        self.assertIn('timeout-minutes: 110', self.partition)
        self.assertIn('bash scripts/ci/run-backend.sh "$VERIFICATION_MODE"', self.verify)
        self.assertIn('cancel-in-progress: true', self.workflow)
        self.assertIn('contents: read', self.workflow)

    def test_postgres_check_requires_both_same_attempt_artifacts_and_cleanup(self):
        self.assertIn('needs: [report_guards, postgres_primary, postgres_identity]', self.postgres)
        self.assertIn("if: ${{ !cancelled() || needs.report_guards.result == 'cancelled' }}", self.postgres)
        self.assertIn('POSTGRES_LANE: ${{ inputs.lane }}', self.partition)
        self.assertIn('steps.evidence.outputs.artifact-id', self.partition)
        cleanup = self.partition.index('cleanup --directory')
        binding = self.partition.index('Bind successful reports')
        upload = self.partition.index('Upload sanitized partition evidence')
        self.assertLess(cleanup, binding)
        self.assertLess(binding, upload)
        self.assertIn('--require-owned', self.partition[cleanup:binding])
        self.assertIn('if: success()', self.partition[binding:upload])
        for lane in ('primary', 'identity'):
            self.assertIn('artifact-ids: ${{ needs.postgres_' + lane + '.outputs.artifact_id }}', self.postgres)
        self.assertEqual(2, self.postgres.count('digest-mismatch: error'))
        self.assertIn('join --ci', self.postgres)
        self.assertNotIn('continue-on-error:', self.postgres + self.partition)

    def test_prerequisite_uses_same_pinned_source_and_no_uploaded_private_artifacts(self):
        self.assertIn('\n  report_guards:\n', self.workflow)
        guard = self.workflow.split('\n  report_guards:\n', 1)[1].split('\n  verify:\n', 1)[0]
        self.assertIn('runs-on: ubuntu-24.04', guard)
        self.assertIn('actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1', guard)
        self.assertIn('persist-credentials: false', guard)
        self.assertNotIn('secrets.', guard)
        self.assertNotIn('upload-artifact', guard)

    def test_obsolete_verification_is_cancellable_without_skipping_a_cancelled_guard(self):
        line = next(line.strip() for line in self.verify.splitlines() if line.strip().startswith('if:'))
        expression = line.removeprefix('if: ${{ ').removesuffix(' }}')
        self.assertEqual("!cancelled() || needs.report_guards.result == 'cancelled'", expression)
        for cancelled, result, expected in [(False, 'success', True), (False, 'failure', True),
                                            (False, 'cancelled', True), (False, 'skipped', True),
                                            (False, '', True), (False, 'unknown', True),
                                            (True, 'success', False), (True, 'failure', False),
                                            (True, 'cancelled', True)]:
            with self.subTest(workflow_cancelled=cancelled, guard_result=result):
                closed = expression.replace('!cancelled()', str(not cancelled)).replace('needs.report_guards.result', repr(result)).replace('||', 'or')
                self.assertEqual(expected, eval(closed, {'__builtins__': {}}, {}))

    @unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'Requires the POSIX CI shell')
    def test_failed_cancelled_skipped_missing_and_unknown_results_fail_closed(self):
        first = self.verify.split('    steps:\n', 1)[1].split('      - name: Checkout source', 1)[0]
        self.assertIn('REPORT_GUARDS_RESULT: ${{ needs.report_guards.result }}', first)
        self.assertNotIn('        if:', first)
        self.assertIn('        run: |\n', first)
        script = textwrap.dedent(first.split('        run: |\n', 1)[1])
        for result in ('success', 'failure', 'cancelled', 'skipped', '', 'unknown', 'success\ninjected'):
            with self.subTest(result=result):
                env = os.environ.copy()
                env['REPORT_GUARDS_RESULT'] = result
                process = subprocess.run(['bash', '-e', '-c', script], env=env,
                                         capture_output=True, text=True, timeout=5)
                self.assertEqual(result == 'success', process.returncode == 0)
                self.assertNotIn('injected', process.stdout + process.stderr)


if __name__ == '__main__':
    unittest.main()
