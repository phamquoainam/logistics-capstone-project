"""No business writes. Test the input adapter and fail-closed local resume."""
import copy
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

# Isolated Python omits the script directory. Trust this checkout, never the working directory.
if __name__ == '__main__' and str(Path(__file__).resolve().parent) not in sys.path:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from plan import BATCHES, catalog, project, select, stage


class DemoTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.people, cls.orders, cls.cases = catalog()

    def test_directory_is_a_scenario_index_not_an_authorization_source(self):
        from plan import ROOT
        import re

        table = (ROOT / 'docs/portal/role-scenarios.md').read_text(encoding='utf8')
        pairs = re.findall(r'^\| (R\d\d) \| (R\d\d) \|', table, re.MULTILINE)
        self.assertEqual(33, len(pairs))
        self.assertEqual({f'R{n:02}' for n in range(1, 34)}, set(dict(pairs)))
        self.assertEqual(set(dict(pairs)), set(dict(pairs).values()))
        self.assertEqual(['R28', 'R29', 'R04', 'R31'],
                         [dict(pairs)[key] for key in ('R25', 'R26', 'R28', 'R29')])
        self.assertEqual(48, len(self.cases))
        self.assertEqual(95, len(self.people))

    def test_demo_scopes_match_the_named_site_leg_and_partner(self):
        from check import read, validate
        for alias, wrong in [('dispatch-o','F'), ('clerk-o','A1'), ('clerk-o','F'),
                             ('clerk-h','PERSONAL'), ('sort-h','B1'), ('driver','F'),
                             ('driver-h','A1'), ('partner','P2'), ('it','AUDIT'),
                             ('cashier','O'), ('finance-a','B'), ('claims','CASES'),
                             ('pricing','REG'), ('warehouse-a','A2'), ('recon','RATE')]:
            with self.subTest(alias=alias, wrong=wrong):
                actors = read('actors')
                person = next(p for p in actors['people'] if p['alias'] == alias)
                person['requested_contexts'][0]['scope'] = wrong
                with self.assertRaises(ValueError):
                    validate(actors, self.orders, 'showcase')

    def test_scope_sets_cannot_hide_a_role_swap_or_missing_leg(self):
        from check import read, validate
        for bad in ('swap', 'missing_leg', 'extra_leg'):
            with self.subTest(bad=bad):
                actors = read('actors')
                people = {p['alias']: p['requested_contexts'] for p in actors['people']}
                if bad == 'swap':
                    left, right = people['linh'][:2]
                    left['scope'], right['scope'] = right['scope'], left['scope']
                elif bad == 'missing_leg':
                    people['driver'].pop()
                else:
                    people['driver'].append({'role': 'R13', 'scope': 'F'})
                with self.assertRaises(ValueError):
                    validate(actors, self.orders, 'showcase')

    def test_role_coverage_rejects_swapped_identities_and_duplicate_contexts(self):
        from check import read, validate
        for bad in ('swap', 'duplicate', 'realm'):
            with self.subTest(bad=bad):
                a = read('actors')
                people = {p['alias']: p['requested_contexts'] for p in a['people']}
                if bad == 'swap':
                    left, right = people['dispatch-o'], people['identity']
                    left[0], right[0] = right[0], left[0]
                elif bad == 'duplicate':
                    people['driver'].append(people['driver'][0])
                else:
                    people['dispatch-o'][0]['scope'] = 'REALM'
                with self.assertRaises(ValueError):
                    validate(a, self.orders, 'small')

    def test_guest_recipient_and_client_cannot_become_login_accounts(self):
        from check import read, validate
        for i, key in enumerate(('account_required', 'account_required', 'relationship_only', 'human_login')):
            with self.subTest(i=i):
                a = read('actors')
                row = a['non_human_or_context'][i]
                row[key] = not row[key]
                with self.assertRaises(ValueError):
                    validate(a, self.orders, 'small')

    def test_wrong_facility_or_swapped_load_cannot_preserve_a_valid_demo(self):
        from check import read, validate
        for bad in ('facility', 'parcel', 'scenario', 'parent'):
            with self.subTest(bad=bad):
                a = read('actors')
                b = copy.deepcopy(self.orders)
                rows = b['orders']
                if bad == 'facility':
                    rows[4].update(actor='operator-a', context='A1')
                elif bad == 'parcel':
                    rows[0]['parcels'].append(rows[1]['parcels'].pop())
                elif bad == 'scenario':
                    rows[0]['scenario'] = 'PERSONAL_DELIVERY'
                else:
                    a['facility_parent']['A2'] = 'B'
                with self.assertRaises(ValueError):
                    validate(a, b, 'small')

    def test_profiles_reject_wrong_pickup_method_and_over_limit_cod(self):
        from check import read, validate
        for reference in ('APD-001', 'APD-003', 'APD-004', 'APD-013'):
            with self.subTest(reference=reference):
                data = copy.deepcopy(self.orders)
                row = next(r for r in data['orders'] if r['reference'] == reference)
                if reference == 'APD-004':
                    row['cod_vnd_requested'] = 10_000_001
                else:
                    row['mode'] = 'DROP_OFF' if row['mode'] == 'PICKUP' else 'PICKUP'
                with self.assertRaisesRegex(ValueError, reference):
                    validate(read('actors'), data, 'showcase')

    def test_network_rejects_wrong_pickup_path_and_over_limit_cod_before_planning(self):
        from extended import verify
        from unittest.mock import patch
        read = verify.read
        for goal, change in [('PICKUP_RECEIVE', {'mode': 'DROP_OFF'}),
                             ('PICKUP_WAIT', {'mode': 'DROP_OFF'}),
                             ('INTAKE', {'mode': 'PICKUP'}),
                             ('COD_COLLECT', {'cod_vnd_requested': 10_000_001})]:
            with self.subTest(goal=goal):
                data = read('requests')
                row = next(r for r in data['requests'] if r['goal'] == goal)
                row.update(change)
                with patch.object(verify, 'read', lambda name: data if name == 'requests' else read(name)):
                    with self.assertRaisesRegex(ValueError, row['reference']):
                        verify.check()

    def test_profiles_are_nested_and_units_match_orders(self):
        small, standard, full = [list(select(self.orders, p)) for p in ('small', 'standard', 'showcase')]
        self.assertEqual(small, standard[:8])
        self.assertEqual(standard, full[:16])
        self.assertEqual([12, 24, 72], [sum(len(r['parcels']) for r, _ in rows)
                                         for rows in (small, standard, full)])
        first = small[0][0]
        self.assertEqual(('bao', 'PERSONAL', 'linh'), (first['actor'], first['context'], first['recipientRelation']))
        source = self.orders['orders'][0]['parcels'][0]
        self.assertEqual(source['dimensions_cm'][0] * 10, first['parcels'][0]['lengthMm'])
        self.assertNotIn('requested_contexts', first)
        self.assertNotIn('email_hint', first)

    def test_isolated_cli_resolves_checked_out_inputs_from_another_directory(self):
        script = Path(__file__).resolve().with_name('plan.py')
        with TemporaryDirectory() as tmp:
            Path(tmp, 'check.py').write_text('raise AssertionError("wrong module")', encoding='utf8')
            result = subprocess.run([sys.executable, '-I', '-B', '-X', 'utf8', str(script), 'plan',
                                     '--profile', 'small'], cwd=tmp, capture_output=True, encoding='utf8')
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(8, sum(line.startswith('APD-') for line in result.stdout.splitlines()))
            self.assertFalse(Path(tmp, '.demo').exists())

    def test_profile_rejects_reference_swapped_across_small_boundary(self):
        changed = copy.deepcopy(self.orders)
        rows = changed['orders']
        rows[7], rows[8] = rows[8], rows[7]
        with self.assertRaisesRegex(ValueError, 'profile order'):
            list(select(changed, 'small'))

    def test_compare_is_quote_only_even_with_overlapping_batches(self):
        quotes = list(select(self.orders, batches=['compare']))
        merged = list(select(self.orders, batches=BATCHES))
        self.assertEqual(6, len(quotes))
        self.assertTrue(all(stop == 'QUOTE' for _, stop in quotes))
        self.assertEqual(1, sum(row['reference'] == 'NET-0088' for row, _ in merged))
        self.assertEqual(quotes, merged[:6])
        self.assertTrue(all(not {'feeVnd', 'expected', 'tariff', 'role'} & row.keys()
                            for row, _ in merged))

    def test_bulk_is_never_also_a_single_preparation(self):
        rows = list(select(self.orders, 'showcase', extended=True))
        self.assertEqual(484, len(rows))
        self.assertEqual(484, len({r['reference'] for r, _ in rows}))
        self.assertEqual(6, sum(r['inputPath'] == 'MER-04' for r, _ in rows))
        self.assertEqual(59, sum(r['requestedCodVnd'] > 0 for r, _ in rows))

    def test_rejects_cod_outside_scope_and_unexpected_parcel_fields(self):
        row = self.orders['orders'][3]
        for change in [{'cod_vnd_requested': 10000001}, {'cod_vnd_requested': True}, {'mode': 'PICKUP'}]:
            with self.assertRaises(ValueError):
                project({**row, **change}, 'argopost-demo-01', row['path'], 'A', False)
        with self.assertRaises(ValueError):
            project(row, 'argopost-demo-01', row['path'], None, False)
        altered = copy.deepcopy(row)
        altered['parcels'][0]['declaredValueVnd'] = row['cod_vnd_requested']
        with self.assertRaises(ValueError):
            project(altered, 'argopost-demo-01', row['path'], 'A', False)

    def test_interrupted_run_resumes_and_refuses_changed_inputs(self):
        items = [r for r, _ in select(self.orders, 'small')]
        with TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            self.assertEqual('missing', stage(items[0], 'verify', root))
            self.assertFalse((root / '.demo').exists())
            for item in items[:3]:
                self.assertEqual('prepared', stage(item, 'prepare', root))
            self.assertEqual(['reused'] * 3 + ['prepared'] * 5,
                             [stage(r, 'prepare', root) for r in items])
            with self.assertRaises(ValueError):
                stage({**items[0], 'actor': 'linh'}, 'prepare', root)
            with self.assertRaises(ValueError):
                stage({**items[0], 'namespace': '../other'}, 'prepare', root)
            self.assertEqual(['reused'] * 8, [stage(r, 'verify', root) for r in items])


if __name__ == '__main__':
    unittest.main()
