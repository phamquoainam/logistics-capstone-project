"""Offline regression for the opt-in V91.1 profiles. Never connects to a database."""
import hashlib
from pathlib import Path
import re
import runpy
import unittest

module = runpy.run_path(str(Path(__file__).with_name("failure-workforce.py")))
build = module["build"]


class WorkforceProfiles(unittest.TestCase):
    def test_approved_profiles_are_byte_stable(self):
        for options, expected in [
            ({}, "9884c433ae830fd222aa88a990446e92b796e4151a60bbf626b26d0f4ae36e61"),
            ({"task_c": True}, "5184e2f6b70dbe01359a966f335150cf0fab5edbd68ae674e70156aea01014fd"),
            ({"task_c": True, "handback": True}, "c8c92b5a855f59723a37b81939c33163ae32a9ed840516b7e56dd40785cbea3b"),
        ]:
            self.assertEqual(expected, hashlib.sha256(build(**options).encode()).hexdigest())

    def test_remittance_extends_only_the_five_station_permissions(self):
        source = module["BASE"].read_text(encoding="utf-8")
        profile = build(task_c=True, remittance=True)
        expected = {"COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT",
                    "COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE"}
        checks = r"ADD CONSTRAINT \w+_permission_check CHECK\(permission IN\(([^)]+)\)"
        def permissions(sql):
            return [set(re.findall(r"'([A-Z_]+)'", group)) for group in re.findall(checks, sql)]
        original = permissions(source)
        self.assertEqual(2, len(original))
        self.assertEqual([row | expected for row in original], permissions(profile))
        # The preflight mentions BC-074 only as a negative condition on the existing schema.
        body = profile[profile.index("DO $owners$"):]
        for forbidden in ("DELIVERY_FAILURE_CONFIRM", "DELIVERY_HANDBACK_CONFIRM",
                          "STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM"):
            self.assertNotIn(forbidden, body)
        self.assertEqual("4bfd2a3ee83c06de1d4d20a7cd26ee6e5b529d82613930d991c232a5f50448b9",
                         hashlib.sha256(profile.encode()).hexdigest())

    def test_shift_is_opt_in_and_operations_only(self):
        for options in ({}, {"task_c": True}, {"remittance": True},
                        {"task_c": True, "remittance": True, "handback": True}):
            with self.assertRaises(ValueError):
                build(shift=True, **options)
        base = build(task_c=True, remittance=True)
        shifted = build(task_c=True, remittance=True, shift=True)
        self.assertEqual('7c80d7a92e5127a676b6b330de30ce6bce8cbedc75bab52e54bd7e59d618fb05',
                         hashlib.sha256(shifted.encode()).hexdigest())
        # Two constraints, finite grant, receiving Station, replay, intent and TEST guard.
        self.assertEqual(11, shifted.count("'COD_CASHIER_ASSIGN'"))
        self.assertEqual(base, shifted.replace(",'COD_CASHIER_ASSIGN'", ""))
        for line in shifted.splitlines():
            if ("THEN 'FINANCE'" in line or "sp.purpose='COURIER'" in line
                    or "sp.purpose='FINANCE'" in line or "payload->>'permission'" in line):
                self.assertNotIn("COD_CASHIER_ASSIGN", line)

    def test_team_read_shift_is_pinned_and_preserves_all_eleven_guards(self):
        before = module["BASE"].read_text(encoding="utf-8")
        team = before.replace("'PICKUP_CONFIRM'", "'PICKUP_CONFIRM','PICKUP_TEAM_READ'").replace(
            " IF env IS NULL OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment",
            " IF env IS NULL OR (p_permission='PICKUP_TEAM_READ' AND env<>'TEST') OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment")
        options = dict(task_c=True, remittance=True, shift=True)
        with self.assertRaises(ValueError):
            build(team_v91=team)
        for invalid in (before, team.replace(",'PICKUP_TEAM_READ'", "", 1), team + "-- drift"):
            with self.assertRaises(ValueError):
                build(team_v91=invalid, **options)
        result = build(team_v91=team, **options)
        header, body = result.split("DO $owners$", 1)
        self.assertIn("strpos(pg_get_constraintdef(c.oid), '''PICKUP_TEAM_READ''') > 0", header)
        self.assertEqual(11, body.count(",'PICKUP_TEAM_READ'"))
        self.assertIn("(p_permission='PICKUP_TEAM_READ' AND env<>'TEST')", body)
        self.assertEqual(11, body.count("'COD_CASHIER_ASSIGN'"))
        reduced = body.replace(",'PICKUP_TEAM_READ'", "").replace(
            " OR (p_permission='PICKUP_TEAM_READ' AND env<>'TEST')", "")
        self.assertEqual(build(**options).split("DO $owners$", 1)[1], reduced)

    def test_no_combined_or_non_task_c_remittance_profile(self):
        for options in ({}, {"handback": True}, {"task_c": True, "handback": True}):
            with self.assertRaises(ValueError):
                build(remittance=True, **options)


if __name__ == "__main__":
    unittest.main()
