# ADR-0028 — LOCAL/TEST Finance Charges Identity

Status: **ACCEPTED FOR BOUNDED LOCAL/TEST SOURCE/TEST IMPLEMENTATION**, 03/12/2026.
Authority: Owner Nam's `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, recorded at
[Spec018](../../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-admission-20261203)
in original commit `ee5f733fcaa75a6a3940b0900e9630dd3a395acf`.

Bind the approved immutable FINANCE Staff purpose and explicit
FINANCE_CHARGES_READ to the existing Identity engines and
[producer contract](../../../contracts/finance-charges-authority/README.md).
Extend ADR-0009/0019/0021/0026/0027 only for this isolated audience, request/cookie
context, dedicated SYSTEM IAM workforce target and finite exact scoped grants.
No purpose conversion, authority union, ordinary IAM exclusion change or new
Identity system. Default-off LOCAL/TEST physical bindings and SANDBOX remain required.

The Finance owner consumes only the exact public FinanceChargesAdmission port
and nested types. Its adapter must verify owner-issued authority and its actual
bound physical transaction; current grants/session/version/lease are rechecked
through completion. Cross-domain collaboration uses owning public ports/fixed
owner predicates, with no private foreign SQL or internal-package import.
Canonical scope clarification `877298392e9df0b2c789f76bca93227ae6a3ba3e` binds
FACILITY to the Merchant facility plus its owning Organization; null/unavailable
facility cannot authorize a row. No Carrier Station scope is activated.
Exact Personal/Business obligation namespaces stay distinct. Initial genuine
UAT grants only the two exact accepted obligations, without wildcard/Org-wide scope.

Identity owns authorization/provisioning and its security evidence. Nam owns
read-only Charges list/detail/paging/reload and genuine Personal/Business
obligation/snapshot/UNPAID acceptance. No payment, ledger, collection, COD, credit,
refund, balance, settlement, provider or Production authorization. This bounded
decision does not mark full Spec018, FIN-01.b, a portal or milestone DONE.
