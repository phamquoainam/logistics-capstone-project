# Quyết định nghiệp vụ — một tài khoản cá nhân trước

ID: OWNER-ACCOUNT-FIRST-2026-10-27. Status: OWNER_DECIDED_BUSINESS_DIRECTION; documentation rebuild authorized. Không phải approval cho runtime, exact schema/wire, provider hoặc feature acceptance. Nguồn: prompt Owner “FULL CANONICAL SDD V3 REBUILD & GROUP A/B PORTAL COMPLETENESS AUDIT”, §§2–3/10–15; supersedes luồng chọn loại tài khoản của reference 8.9 và review Spec003 FIXES_REQUIRED.

## Quyết định có hiệu lực cho target

1. Guest đăng ký **một customer account cá nhân**, không chọn Retail/Merchant. Sau Identity verification/activation và login đủ điều kiện, default là workspace cá nhân.
2. Customer verified/eligible đăng nhập bằng credential của chính mình mới được nộp “Đăng ký trở thành Merchant”. BC132 giữ public personal entry; BC133 giữ ID nhưng actor hiện hành là R18, không Guest submit.
3. Application không cấp Owner. Chỉ review đúng scope + representative-authority verification + controlled atomic organization/initial-membership activation mới có Merchant access. Rejected/suspended application/org không tự disable unrelated Sender access.
4. Mọi Owner/staff dùng personal identity riêng; Merchant là tổ chức; active membership và delegation xét hiện hành mỗi request. Không default SYSTEM/Finance/Courier privilege, không impersonation.
5. Personal workspace luôn tách org. Multi-org chỉ được cấp qua policy explicit và từng membership; không suy quyền từ email, role label hoặc org ID. Owner IAM-CONTEXT-02/POLICY-003-01 đã duyệt explicit multi-org qua approved admission/invitation, policy version và isolation tests; exact technical candidates theo spec003-six-decisions.md.
6. Guest không tạo anonymous online Shipment kể cả có OTP (BC006 deny). Walk-in do authorized Station staff xử lý với verification/payment/receipt/custody. Recipient external không mandatory IAM/Portal (BC085 deny); integration principal tách human secret.

## Precedence và amendment

Latest Owner decision → accepted architecture/security giữ runtime cho tới controlled amendment → canonical target requirements → historical/proposed references → UX examples. D01/D02 business direction đã chốt; Sáu policy đã được Owner duyệt với refinements tại [six decisions](spec003-six-decisions.md); exact technical candidate acceptance và production authorization vẫn pending trước code. Không sửa ADR0009–0013/OpenAPI hay V1–V6 trong rebuild.

Full name, email và/hoặc phone, password/confirmation, consent/version, verification, duplicate handling và Recovery là yêu cầu UX/behavior. Exact transport fields, credential contacts, verification channel/TTL/limits/retention và consent policy cần review. Password confirmation là input UX, không persistence/response. Không tự cho mọi contact có cờ verified.

## Capstone verification

Owner-approved manual/sandbox policy direction: entity-type policy quyết định bộ thông tin và evidence; reviewer có scope và reason; audit rõ MANUAL_SANDBOX, không tuyên bố đã xác minh qua cơ quan nhà nước hay pháp lý production. Không dùng dữ liệu thật trong fixture. Missing/ambiguous evidence → request information/reject; không approve mặc định.

[Identity amendment](../reconciliation/v3/identity-customer-amendment.md) · [Spec003](../../specs/003-sender-merchant-onboarding/spec.md) · [Portal acceptance](../portal/group-ab-acceptance.md).

<a id="merchant-application-policy-v1"></a>
## Merchant Application Policy V1 — Owner Nam, 02/12/2026

Decision reference: `OWNER-MERCHANT-APPLICATION-LOCAL-V1-2026-12-02`. Owner chấp thuận exact policy/consent cho LOCAL/TEST SANDBOX; cấm Production. Quyết định giải phóng nội dung policy của MER-01/MER-02, không cấp quyền vô hạn cho target/operator/Identity/private evidence và không tạo gate hành chính mới.

[V42 machine-readable template](../../specs/003-sender-merchant-onboarding/contracts/merchant-application-policy-v1.template.json) giữ nguyên Vietnamese consent version `1.0.0`, SHA256 UTF-8 `4ccdb305829ad1c2e8c48ccff06eb77c13c9da55a2874fc7374a592cad13982f`. Hai statements accuracy/representation là hai đoạn liên tiếp; nối bằng một dấu cách khôi phục exact consent. UI giữ hai explicit acceptance mặc định false. Canonical BIGINT policy version biểu diễn semantic `1.0.0` bằng p_version `1`, HTTP policyVersion `"1"`; consentVersion vẫn `"1.0.0"`. Không sửa historical evidence/schema/API/enum.

Code `MERCHANT-APPLICATION-LOCAL-V1`; COMPANY/HOUSEHOLD_BUSINESS, required REGISTRATION/REPRESENTATIVE_AUTHORIZATION, TWO_PERSON review. Declared jurisdiction VN chỉ bind synthetic cohort hiện tại, không hardcode thành giới hạn sản phẩm hoặc tuyên bố pháp lý. Chỉ verified ACTIVE eligible Customer submit từ Personal, dùng genuine contact attestation, complete current draft, private synthetic evidence với MIME/size/quota/screening hiện có, explicit current consent. Giữ immutable submission, request-information/resubmit, audit/replay/version/concurrency/rollback và atomic activation; submit không cấp Owner, ACTIVE không tự cấp shipping/COD/credit/negotiated tariff. M1 dùng genuine entitlement cho Business Drop-off non-COD theo policy đã có.

Cho phép canonical `merchant.publish_local_application_policy` và `merchant.configure_local_reviewer_scope` bằng operator authority thật trên target đã được phép. Không operator credential trong Backend runtime, direct SQL giả SUBMITTED/APPROVED/ACTIVE/Owner, sửa migration/ACL hoặc AWS/bucket/Production. Bind validFrom một lần tại publication transaction của target, lưu exact payload/request/policy IDs trước execution cho replay; null trong template chủ động chưa thực thi được. V42 tính published body digest bằng PostgreSQL, không thay bằng consent UTF-8 hash. Exact consentText được giữ immutable trong PUBLISH_POLICY event; submission revision bind applicant/policy/version/consent/contact fact/submitted timestamp theo model hiện hành.

Giữ canonical SYSTEM admission và explicit POLICY scope. Assigner: application.read/application.assign. Reviewer: task.read/application.read/application.review/application.evidence.read/audit.read. Independent decider: task.read/application.read/application.decide/audit.read. Required Identity READ codes theo existing contract; reviewer khác decider/applicant, không Root/R29/R30/R31 hoặc role label thay authority. Lease tối đa24h, actual account/realm/scope IDs do genuine producer/operator cấp; không wildcard/permanent scope. Hoàng cung cấp Identity dependencies trong authority hiện có; không cộng PRICING/ADMIN-read thành business approval authority.

Runtime phải chứng minh contact attestation, draft/reload, upload/actual screening, explicit consent, immutable submit, assignment/review/independent decision, atomic Organization/Owner, context switch và Business entitlement/Quote/Booking/Label; kiểm PostgreSQL/audit và negative owner/reviewer/evidence/consent/stale/revoke/expiry/duplicate/concurrency. Approval/template không thay runtime PASS/required CI/normal merge/postmerge. Tiến độ hiện hành chỉ ở [Task Directory](../tasks/README.md#m1-nam-20261202).


<a id="m1-business-operator-20261203"></a>
## M1 Business operator — Owner Nam, 03/12/2026

Decision `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`: Owner explicitly approves the previously proposed bounded Business LOCAL/TEST operator continuation. [Authenticated execution handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7353147856). Existing non-COD Business policy remains accepted; this extends only the execution scope beyond the two V42 reviewer/policy functions.

On the preserved owned target `nam-m0-pricing-current`, reuse the existing approved application/ACTIVE Organization and its genuine initial OWNER/applicant. In one transaction, set LOCAL operator_environment and use verified existing NOLOGIN owners with transaction-local role changes only. Call existing V35 `merchant.configure_local_workspace` GRANT for exactly dashboard.read, shipment.draft.read, shipment.draft.write, shipment.prepare, shipment.quote, shipment.book, shipment.label.read; then existing V26 `pricing.configure_local_business_contract` ACTIVATE expected0 for the existing ARGO-ROAD-TARIFF-1 standard pilot. Account UUID is the verified applicant, not the Membership UUID. Preserve current Owner binding; no PROVISION/recreated Organization or Owner.

No new login/membership/schema/migration/runtime privilege, raw business DML, negotiated price/COD/credit/payment, provider or Production change. Verify physical installation, current Identity, owners/function definitions and actual resource versions before mutation; persist original request IDs/decision reference, atomic rollback/replay/receipt/audit and postcommit current-authority read-back. Existing legitimate entitlement may persist for the accepted cohort; temporary role changes end with the transaction. Genuine Business UI/API/PG Quote→Booking two Parcels→Label→Station custody/receipt→Customer Tracking, privacy/concurrency/rollback and required CI/integration remain necessary before DoD. No administrative review gate is added.
