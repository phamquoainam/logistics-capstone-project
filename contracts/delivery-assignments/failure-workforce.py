"""Build the BC-074 addendum for a disposable TEST database immediately after V91.

No database connection. Use the reviewed V91 definitions, including their owner
and ACL checks. Refuse a different baseline rather than discarding later grants.
"""
import hashlib
from pathlib import Path
import sys

BASE = Path(__file__).resolve().parents[1] / "cod-collection" / "station-scope.sql"
DIGEST = "7b0c47fc0605cf149b08bb42e600ac0f67da305e403f87aec80a957304f2e32c"

# #220 5e6a0166, contracts/cod-collection/station-scope.sql, normalized LF.
TEAM_DIGEST = "f73d4919f65e4044086df44a376735c029e9f0d7ac781c3b1a760a933fafd02f"

PREFLIGHT = """-- BC-074 isolated TEST only, one transaction. Not a default Flyway migration.
DO $baseline$
BEGIN
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='91' AND success)
       OR EXISTS (SELECT FROM platform.flyway_schema_history WHERE installed_rank >
          (SELECT max(installed_rank) FROM platform.flyway_schema_history WHERE version='91' AND success))
       OR current_user !~ '^elogistics_test_owner_[a-f0-9]{12}$'
       OR (SELECT count(*) FROM pg_catalog.pg_constraint c
           WHERE (c.conrelid,c.conname) IN (
              ('dispatch.operational_site_assignment'::regclass,'operational_site_assignment_permission_check'),
              ('dispatch.workforce_assignment_receipt'::regclass,'workforce_assignment_receipt_permission_check'))
           AND pg_get_constraintdef(c.oid) LIKE '%COD_COLLECTION_CONFIRM%'
           AND pg_get_constraintdef(c.oid) NOT LIKE '%DELIVERY_FAILURE_CONFIRM%'
           AND pg_get_constraintdef(c.oid) NOT LIKE '%PICKUP_TEAM_READ%') <> 2
    THEN RAISE EXCEPTION 'BC074_TEST_V91_REQUIRED' USING ERRCODE='42501'; END IF;
END $baseline$;
SET LOCAL ROLE identity_staff_writer;
DO $bound$
BEGIN
    IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
    THEN RAISE EXCEPTION 'BC074_TEST_BINDING_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner)
        FROM pg_catalog.pg_namespace WHERE nspname='identity'));
END $bound$;
"""


def with_remittance(body, pair, *, shift=False):
    """Extend only the pinned V91 TEST profile, preserving the V57 Finance guard."""
    courier = "'COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT'"
    cashier = "'COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE'"
    manager = ",'COD_CASHIER_ASSIGN'" if shift else ""
    # Courier lists include the replay discriminator and both purpose predicates.
    # Cashier is neither Operations nor Courier and may receive no legacy Site grant.
    rows = body.splitlines(keepends=True)
    purpose = ("CASE WHEN p_input->>'permission'", "sp.purpose='COURIER' AND p_input")
    if sum(line.count(pair) for line in rows if any(k in line for k in purpose)) != 3:
        raise ValueError("Review the V91 purpose checks")
    body = "".join(line.replace(pair, pair + "," + courier +
                                ("" if any(k in line for k in purpose) else "," + cashier + manager)) for line in rows)
    body = body.replace("THEN 'COURIER' ELSE 'OPERATIONS' END",
                        f"THEN 'COURIER' WHEN p_input->>'permission' IN({cashier}) THEN 'FINANCE' ELSE 'OPERATIONS' END")
    body = body.replace("sp.purpose NOT IN('OPERATIONS','COURIER')",
                        "sp.purpose NOT IN('OPERATIONS','COURIER','FINANCE')")
    body = body.replace(" IF action='GRANT_SITE' AND a.auth_version", f""" IF action='GRANT_SITE' AND (
    ((p_input->>'permission' IN({cashier})) IS DISTINCT FROM (sp.purpose='FINANCE'))
    OR (p_input->>'permission' IN({courier},{cashier}{manager}) AND p_environment IS DISTINCT FROM 'TEST'))
 THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version""")
    anchor = "CREATE OR REPLACE FUNCTION identity.prepare_workforce_site_change"
    if body.count(anchor) != 1 or body.count("THEN 'FINANCE'") != 1 or body.count("sp.purpose='FINANCE'") != 1:
        raise ValueError("Unexpected V91 Workforce preparation")
    return body.replace(anchor, f"""ALTER TABLE identity.workforce_scope_intent
 DROP CONSTRAINT workforce_scope_intent_purpose_check,
 ADD CONSTRAINT workforce_scope_intent_purpose_check CHECK (
    purpose IN('OPERATIONS','COURIER') OR (purpose='FINANCE' AND
      (payload->>'operation'='REVOKE_SITE' OR (payload->>'operation'='GRANT_SITE'
       AND payload->>'permission' IN({cashier}))) IS TRUE));

""" + anchor)


def build(*, task_c=False, handback=False, remittance=False, shift=False, team_v91=None):
    if shift and not (task_c and remittance):
        raise ValueError("Cashier assignment requires the isolated Task C remittance profile")
    if team_v91 is not None and not (task_c and remittance and shift):
        raise ValueError("The Team Read baseline is only approved for the Task C shift profile")
    sql = BASE.read_text(encoding="utf-8") if team_v91 is None else team_v91
    if hashlib.sha256(sql.encode()).hexdigest() != (DIGEST if team_v91 is None else TEAM_DIGEST):
        raise ValueError("Review the changed V91 Workforce baseline first")
    # Same finite, Courier-only, receiving Station prerequisites. This does
    # not add the permission to any COD operation or grant it implicitly.
    pair = "'COD_COLLECTION_READ','COD_COLLECTION_CONFIRM'"
    if sql.count(pair) != 13:
        raise ValueError("Unexpected Workforce permission lists")
    body = sql[sql.index("DO $owners$"):]
    if remittance and handback:
        raise ValueError("Remittance and handback require separate isolated databases")
    if not remittance:
        body = body.replace(pair, pair + ",'DELIVERY_FAILURE_CONFIRM'")
    if handback:
        # Both Station permissions follow the same site and lifetime checks,
        # but never the Courier-only purpose lists (intent, grant and replay).
        courier = pair + ",'DELIVERY_FAILURE_CONFIRM'"
        common = courier + ",'DELIVERY_HANDBACK_CONFIRM'"
        ops = ",'STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM'"
        rows = body.splitlines(keepends=True)
        courier_only = ("CASE WHEN p_input->>'permission'", "sp.purpose='COURIER' AND p_input")
        if sum(line.count(courier) for line in rows if any(k in line for k in courier_only)) != 3:
            raise ValueError("Review the V91 purpose checks")
        body = "".join(line.replace(courier, common if any(k in line for k in courier_only)
                                    else common + ops) for line in rows)
    if remittance:
        if not task_c:
            raise ValueError("Remittance requires an isolated Task C TEST database")
        body = with_remittance(body, pair, shift=shift)
    preflight = PREFLIGHT
    if team_v91 is not None:
        if body.count(",'PICKUP_TEAM_READ'") != 11:
            raise ValueError("Unexpected Team Read permission lists")
        preflight = preflight.replace("pg_get_constraintdef(c.oid) NOT LIKE '%PICKUP_TEAM_READ%'",
                                      "strpos(pg_get_constraintdef(c.oid), '''PICKUP_TEAM_READ''') > 0")
    if task_c:
        # The Task C bootstrap uses an independent 32-hex role suffix.
        # Keep the default output byte-for-byte unchanged and never union the profiles.
        preflight = preflight.replace(
            "current_user !~ '^elogistics_test_owner_[a-f0-9]{12}$'",
            """current_user !~ '^owner_[a-f0-9]{32}$'
       OR current_user IS DISTINCT FROM (SELECT pg_get_userbyid(datdba)
            FROM pg_catalog.pg_database WHERE datname=current_database())""",
        )
    return preflight + body


if __name__ == "__main__":
    args = sys.argv[1:]
    team_v91 = None
    if args[:1] == ["--team-read-v91"] and len(args) >= 3:
        team_v91 = Path(args[1]).read_text(encoding="utf-8")
        args = args[2:]
    options = args[:-1]
    if (not args or args[-1].startswith("-") or len(options) != len(set(options))
            or set(options) - {"--task-c", "--handback", "--remittance", "--shift"}):
        raise SystemExit("Expected [--team-read-v91 <V91 SQL>] [--task-c] [--handback] [--remittance [--shift]] <new isolated SQL output path>")
    sql = build(task_c="--task-c" in options, handback="--handback" in options,
                remittance="--remittance" in options, shift="--shift" in options, team_v91=team_v91)
    with Path(args[-1]).open("xb") as output:
        output.write(sql.encode())
