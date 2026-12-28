"""Recreate the pinned SQL inventory for the original TEST restore. Never connects to a DB."""
import argparse
from hashlib import sha256
from pathlib import Path

RESOURCES = Path(__file__).resolve().parents[2] / "app/backend/src"
TEST = RESOURCES / "test/resources"
EXTRA = (
    "remittance-workforce", "cod-remittance-migration", "persistent-admin-compatibility",
    "persistent-exception-compatibility", "persistent-reattempt-pod-compatibility",
    "return-recipient-migration", "return-reverse-compatibility", "return-handover-compatibility",
    "return-origin-call-compatibility", "return-reverse-facts-compatibility",
    "return-delivery-read-compatibility",
)
# Immutable historical files. Keep the disposable V109 out of this installation.
OUTPUTS = {
    107: "511c841d171901b1ae5b06821e79da191b67ad00393b5f006319b66a8cf63dbb",
    108: "e1eda397d3bc13df9d27b484166008fe1b801b0e18b6c0a55682c94cbe14b2d7",
    110: "4f1de1caf99304b9835eae5f5df75af3902f180bc41e9d6c79856ac3688206cc",
}


def installation_sql(version):
    source = 109 if version == 110 else version
    path, = (TEST / "road-services-test").glob(f"V{source}__*.sql")
    sql = path.read_text(encoding="utf-8")
    if version == 110:
        name = "V110__test_24443_shared_pickup_and_cod.sql"
        body = sql[sql.index("DO $patch$"):sql.index(" IF current_database()")] + sql[sql.index(" SELECT pg_get_functiondef("):]
    else:
        name = path.name
        body = sql.split("\n\n", 1)[1]
    gate = f"""-- SERVICE-COMPOSE-{2 if version == 110 else 1}. Exact 24443 installation and its offline restore only.
DO $target$ BEGIN
 IF current_database() <> 'argopost_admin_uat_d3ff333adcef'
 OR current_database() IS DISTINCT FROM '${{persistentTestDatabase}}'
 OR current_user <> pg_get_userbyid((SELECT datdba FROM pg_database WHERE datname=current_database()))
 OR pg_has_role('${{runtimeRole}}',current_user,'MEMBER')
 OR (SELECT version FROM platform.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '{source-1}'
 OR EXISTS (SELECT FROM platform.flyway_schema_history WHERE NOT success)
 THEN RAISE EXCEPTION 'UNEXPECTED_SERVICE_INSTALLATION' USING ERRCODE='42501'; END IF;
END $target$;

"""
    content = (gate + body).encode()
    if sha256(content).hexdigest() != OUTPUTS[version]:
        raise ValueError(f"V{version} differs from TEST archive")
    return name, content


def export(directory):
    files = {}
    for folder in (RESOURCES / "main/resources/db/migration", *(TEST / entry for entry in EXTRA)):
        for file in folder.glob("V*__*.sql"):
            files[file.name] = file.read_bytes()
    files.update(installation_sql(v) for v in OUTPUTS)
    versions = {name.split("__")[0] for name in files}
    if len(versions) != 105 or len(files) != 105 or "V109" in versions:
        raise ValueError("Unexpected TEST migration inventory")
    directory.mkdir(exist_ok=False)
    for name, contents in files.items():
        (directory / name).write_bytes(contents)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New directory for TEST migration validation")
    export(parser.parse_args().output)
