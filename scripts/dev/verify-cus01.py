"""Read-only CUS-01 persistence evidence for an explicitly selected local Compose cohort."""
import argparse
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]


def verify(project, cohort_path):
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]{0,62}", project):
        raise ValueError("EXACT_COMPOSE_PROJECT_REQUIRED")
    cohort = json.loads(Path(cohort_path).read_text(encoding="utf-8"))
    if set(cohort) != {"reference", "accountId", "emailHash", "expiredEmailHash"}:
        raise ValueError("EXACT_CUS01_COHORT_REQUIRED")
    for key in ("reference", "accountId"):
        if not re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", cohort[key]):
            raise ValueError("INVALID_COHORT_REFERENCE")
    for key in ("emailHash", "expiredEmailHash"):
        if not re.fullmatch(r"[a-f0-9]{64}", cohort[key]):
            raise ValueError("HASHED_TEST_IDENTITY_REQUIRED")
    spec = importlib.util.spec_from_file_location("compose_verification", ROOT / "scripts/dev/verify-compose.py")
    compose = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(compose)
    command = [compose.docker_path(), "compose", "-p", project]

    def run(args, source=None):
        result = subprocess.run(command + args, cwd=ROOT, input=source, capture_output=True, text=True)
        if result.returncode:
            raise RuntimeError("CUS01_READBACK_COMMAND_FAILED")
        return result.stdout.strip()

    material = "console.log(require('fs').readFileSync('/run/database/installation.json','utf8'))"
    target = json.loads(run(["run", "--rm", "--no-deps", "--entrypoint", "node", "material", "-e", material]))
    database = target["database"]
    if not re.fullmatch(r"argopost_admin_uat_[a-f0-9]{12}", database):
        raise ValueError("OWNED_LOCAL_COMPOSE_DATABASE_REQUIRED")
    args = ["exec", "-T", "postgres", "psql", "-X", "-U", "argopost_bootstrap", "-d", database,
            "-qAt", "-v", "ON_ERROR_STOP=1", "-v", "account=" + cohort["accountId"],
            "-v", "email_hash=" + cohort["emailHash"], "-v", "expired_hash=" + cohort["expiredEmailHash"]]
    facts = json.loads(run(args, """BEGIN READ ONLY;
SELECT json_build_object(
 'verifiedAccountCount',(SELECT count(*) FROM identity.user_account WHERE id=:'account'::uuid AND status='ACTIVE' AND email_verified AND auth_version>1),
 'activeIdentifierCount',(SELECT count(*) FROM identity.customer_identifier WHERE account_id=:'account'::uuid AND status='ACTIVE' AND encode(sha256(convert_to(exact_email,'UTF8')),'hex')=:'email_hash'),
 'duplicateEmailIdentifierCount',(SELECT count(*) FROM identity.customer_identifier WHERE encode(sha256(convert_to(exact_email,'UTF8')),'hex')=:'email_hash'),
 'expiredAccountCount',(SELECT count(*) FROM identity.user_account WHERE encode(sha256(convert_to(email,'UTF8')),'hex')=:'expired_hash'),
 'expiredUnconsumedProofCount',(SELECT count(*) FROM identity.customer_proof p JOIN identity.customer_enrollment e ON e.id=p.enrollment_id WHERE encode(sha256(convert_to(e.exact_email,'UTF8')),'hex')=:'expired_hash' AND p.purpose='CUSTOMER_ENROLLMENT' AND p.expires_at<=CURRENT_TIMESTAMP AND p.consumed_at IS NULL),
 'customerSessionCount',(SELECT count(*) FROM identity.customer_auth_session WHERE account_id=:'account'::uuid),
 'currentLiveSessionCount',(SELECT count(*) FROM identity.customer_auth_session s JOIN identity.user_account a ON a.id=s.account_id WHERE s.account_id=:'account'::uuid AND s.revoked_at IS NULL AND s.auth_version=a.auth_version AND s.absolute_expires_at>CURRENT_TIMESTAMP AND s.idle_expires_at>CURRENT_TIMESTAMP),
 'systemSessionCount',(SELECT count(*) FROM identity.auth_session WHERE account_id=:'account'::uuid),
 'systemGrantCount',(SELECT count(*) FROM identity.account_grant WHERE account_id=:'account'::uuid),
 'organizationMembershipCount',(SELECT count(*) FROM merchant.membership WHERE account_id=:'account'::uuid)
);
COMMIT;
"""))
    expected = {"verifiedAccountCount": 1, "activeIdentifierCount": 1, "duplicateEmailIdentifierCount": 1,
                "expiredAccountCount": 0, "expiredUnconsumedProofCount": 1, "customerSessionCount": 3,
                "currentLiveSessionCount": 0, "systemSessionCount": 0, "systemGrantCount": 0, "organizationMembershipCount": 0}
    passed = facts == expected
    print(json.dumps({"result": "PASS" if passed else "FAIL", "case": "CUS-01-D01", "reference": cohort["reference"],
                      "readOnlyTransaction": True, "facts": facts, "noSecretsPublished": True}))
    return 0 if passed else 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True)
    parser.add_argument("--cohort", required=True)
    args = parser.parse_args()
    try:
        sys.exit(verify(args.project, args.cohort))
    except Exception:
        print(json.dumps({"result": "FAIL", "case": "CUS-01-D01", "category": "READBACK_OR_TARGET_INVALID", "noSecretsPublished": True}))
        sys.exit(1)
