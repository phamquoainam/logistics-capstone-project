# ADR-0027 — Local/Test scoped Pricing publication Identity

Status: **ACCEPTED FOR LOCAL/TEST SOURCE/TEST**, Owner01/12/2026.
Authority: Owner's explicit **“Chốt R28 LOCAL/TEST, triển khai producer”**, approving
the [concrete producer contract](../../../contracts/pricing-publication-authority/README.md)
in response to [Nam PR74](https://github.com/phamquoainam/logistics-capstone-project/pull/74#issuecomment-7316069141).

Add immutable PRICING Staff purpose and isolated PRICING browser session/audience
with existing Identity credential/proof/outbox/session/key algorithms. Add explicit
current TARIFF_PROPOSE/DRAFT/PUBLISH capabilities scoped to canonical service,
dataset and route; R29 cannot publish and no job label, Customer, Admin READ or
temporary IAM grant creates publication authority. Preserve R25/delegation/SoD.

Identity issues callback-scoped current authority on one owned physical transaction;
Pricing owns tariff facts. Grant/version/revocation/audit and context lifetime are
checked through commit. Real invitation/activation/provision/revoke flow is required;
no live SQL fixture constitutes acceptance. Only new migrations, fixed SQL/ACL,
isolated LOCAL/TEST/SANDBOX/default-off configuration, no production/provider change.

This bounded amendment extends ADR-0009/0019/0021 for the exact purpose, APIs,
resource capability and tested public collaboration in the contract. It does not
change the four already-approved Nam business decisions, implement Nam's publisher,
mark PRC-01.a DONE, union issuer/session contexts or restore retired approval packages.
