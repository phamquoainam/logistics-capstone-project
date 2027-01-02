# ADR-0029 — One COD obligation per shipment in isolated TEST

Owner decision, 2027-01-01. Accepted for Goal 4.1 LOCAL/TEST implementation.
This amendment covers only the explicit TEST profile on its own restored V122
database. It does not change defaults on earlier installations, add a user
grant, authorize commercial payments or change the default DEC-19 daily cutoff.

## Beneficiary and ownership

In the enabled profile a verified Personal shipper may book 1–5,000,000 VND
and an entitled Merchant 1–10,000,000 VND, whole VND per shipment, via
eligible Pickup or Drop-off. Keep service eligibility, contract, capacity,
Pickup surcharge and the original Quote snapshot. No COD fee or amendment
after Booking. Pickup never collects COD. Only successful delivery with all
required parcel proofs permits one collection. A valid pre-intake cancellation
excludes that obligation without deleting its history. Conflicting cash
evidence blocks reconciliation.

V123 in the TEST migration path adds an immutable beneficiary identity.
Merchant retains its Organization UUID. Personal has a distinct internal UUID
bound to the verified owner account. The Finance journal's legacy
`organization_id` identifies the beneficiary in this profile. It is never
proof of Organization membership. Orders and freight retain real ownership.
Do not accept a replacement beneficiary from a client. Reject ambiguous
bindings, missing proof, cross-account reads and revoked access.

## Authority and transaction boundaries

Reuse the FIN-02–05 journals, original receipts, controlled assignments and
independent CONTROL and BALANCE evidence. On the isolated database, keep
the established BL501 Finance access boundaries. Runtime gets SELECT and
INSERT on the new beneficiary registry and SELECT on the cancellation view,
no new direct mutation of legacy tables. Statement access requires current
ownership or current scoped Merchant entitlements. Approval and simulated
payment are separate acts by different people. A successful payment requires
a committed receipt. Never derive net payout from a client total.

V124 enables the existing offline TEST operator to grant or revoke
`cod.statement.read` for the active initial owner of an active TEST
Merchant. A grant requires an existing organization-level dashboard grant.
The migration assigns nothing, preserves function privileges and leaves
team delegation unchanged. No equivalent organization grant is needed
for a verified Personal owner.

The baseline still closes a Vietnam business day only after its exclusive
end. The owner approved one exception for the isolated unified TEST profile at
`https://localhost:44443` with V125. The Goal 4.2B amendment approved by Nam on 2027-01-02
also permits the isolated D04 fixture at exactly `https://localhost:45443`.
The default remains off. The configured cutoff origin must match the deployment
origin exactly. One environment cannot use the other environment's binding. The current-day Finance preview captures
PostgreSQL time as an exclusive end. Only its actor and beneficiary may
close that snapshot. A superseded or lost preview requires another preview.
An uncertain close requires lookup of its original receipt first.
One period per beneficiary and business date remains the limit. The next
period starts at the previous early cutoff. Late items carry forward.
There is no client-selected time, simulated clock, DEC-09 activation or additional
counter payment flow. See [Spec017](../../../specs/017-cod-collection-cashier-remittance/spec.md)
and [Spec019](../../../specs/019-cod-reconciliation-merchant-settlement/design.md).
Migration tests and channel tests are separate from same-shipment acceptance.
