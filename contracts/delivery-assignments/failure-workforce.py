"""Build the BC-074 addendum for a disposable TEST database immediately after V91.

No database connection. Use the reviewed V91 definitions, including their owner
and ACL checks. Refuse a different baseline rather than discarding later grants.
"""
import hashlib
from pathlib import Path
import sys

BASE = Path(__file__).resolve().parents[1] / "cod-collection" / "station-scope.sql"
DIGEST = "7b0c47fc0605cf149b08bb42e600ac0f67da305e403f87aec80a957304f2e32c"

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


def build(*, task_c=False):
    sql = BASE.read_text(encoding="utf-8")
    if hashlib.sha256(sql.encode()).hexdigest() != DIGEST:
        raise ValueError("Review the changed V91 Workforce baseline first")
    # Same finite, Courier-only, receiving Station prerequisites. This does
    # not add the permission to any COD operation or grant it implicitly.
    pair = "'COD_COLLECTION_READ','COD_COLLECTION_CONFIRM'"
    if sql.count(pair) != 13:
        raise ValueError("Unexpected Workforce permission lists")
    body = sql[sql.index("DO $owners$"):]
    body = body.replace(pair, pair + ",'DELIVERY_FAILURE_CONFIRM'")
    preflight = PREFLIGHT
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
    task_c = len(args) == 2 and args[0] == "--task-c"
    if (not task_c and len(args) != 1) or args[-1].startswith("-"):
        raise SystemExit("Expected [--task-c] <new isolated SQL output path>")
    sql = build(task_c=task_c)
    with Path(args[-1]).open("xb") as output:
        output.write(sql.encode())
