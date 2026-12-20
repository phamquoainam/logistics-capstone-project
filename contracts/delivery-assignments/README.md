# Native delivery assignments and complete load

Owner: Triết / Dispatch. Accepted scope is the [LOCAL/TEST assignment
increment](../../specs/014-delivery-dispatch-and-route/design.md#owner-approved-localtest-assignment-increment-2026-12-06).
This contract supplies DSP-01 and the assignment predicate for CUR-03/OPS-09.b.
Actual Station Release, custody movement and Delivery/POD remain separate commands.

## Public source and registration

`dispatch.api.DeliveryAssignments` is the owning command/current-load port.
`DeliveryAssignmentConfiguration` registers `JdbcDeliveryAssignments` under the
existing `customer & identity` profile. `DeliveryAssignmentWorkflowConfiguration`
registers the command composition. `DeliveryAssignmentLoadReads` renders every
immutable Orders label through the distinct assignment-issued proof supplied by
PR129, rather than substituting a held/Trip/receipt proof.

Activation defaults OFF. Set all three `ARGOPOST_DELIVERY_ASSIGNMENTS_*` values:
`ENABLED=true`, `POLICY_REFERENCE=M4-DELIVERY-ASSIGNMENT-LOCAL-20261206`,
`POLICY_VERSION=1`. Existing LOCAL/TEST environment, SANDBOX rollout, compatible
current-delivery source policy and actual owning physical/Orders gates are also
mandatory. Invalid requested activation fails closed. This configuration does
not provision any actor, permission, target or physical window.

V72 integrates the exact [Hoàng compatibility fragment](../identity-access/assignment-native-permissions.sql)
once, retaining the original sixteen codes and adding only assignment READ/WRITE.
It creates exactly two append-only Dispatch tables: `delivery_assignment` and
`delivery_assignment_item`. Header versions carry immutable command/receipt/audit
provenance and the complete versioned set. Runtime has SELECT/INSERT on these new
tables. The writer adds no runtime function EXECUTE. The separately approved
candidate-read supplement adds exactly one scoped read EXECUTE, described below.
Existing table/function ACL and historical migration bytes remain protected by
fresh/upgrade checks.

The original V61 Identity snapshot is reused inside the new owning trigger kernel.
It verifies the actual current Courier account/principal/environment/credential,
retains its private versions, and rechecks through commit. Private snapshot fields
are excluded from API DTOs. V70 supplies the exact current physical path, Site,
Shipment/Parcel, receiving and custody version; its complete result is retained
privately and checked again through commit. The workflow additionally composes
the original booked route, current V69 restrictions and terminal source. Missing
source or historical revision is unavailable. No missing row/NULL becomes NONE.

[Exact OpenAPI wire schema](../openapi/delivery-assignments.yaml) is validated with
the repository pinned strict configuration.

## Native HTTP

All responses use no-store. Ops uses genuine OPS admission and finite exact-Site
scope. Courier uses genuine COURIER admission and can read only its own current
assignment. Courier WRITE has no endpoint or allowed permission.

| Method and path | Request | Result |
| --- | --- | --- |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignment-candidates` | Optional after/limit1..50 | Minimal current eligible Courier ID/displayName and nextAfter |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignments` | Optional canonical `after` UUID and `limit` 1..50, default25 | Current summaries and nextAfter |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}` | No query/body | Complete Assignment and ordered immutable labels |
| POST `/api/v1/ops/sites/{siteId}/delivery-assignments` | Idempotency-Key, JSON `{courierId,items:[{parcelId,shipmentId,custodyVersion}]}` | 201 Assignment + immutable receipt, ETag |
| POST `.../{assignmentId}/reassign` | Idempotency-Key, If-Match, JSON `{courierId}` | 200 new version + receipt, ETag |
| POST `.../{assignmentId}/revoke` | Idempotency-Key, If-Match, JSON `{}` | 200 REVOKED version + receipt, ETag |
| GET `/api/v1/courier/delivery-assignments` | Optional after/limit | Own current ASSIGNED summaries |
| GET `/api/v1/courier/delivery-assignments/{assignmentId}` | No query/body | Own complete current load and labels |

UUIDs must be canonical, nonzero. If-Match is one quoted positive safe-integer
version, for example `"2"`; a missing version returns428. Bodies reject unknown
fields, duplicate JSON keys, trailing tokens and more than64KiB. Actor/session,
authority, assignment version and replacement Parcel sets are never accepted in
reassign/revoke bodies. Request custody versions are optimistic locators and must
match the actual owning physical proof. They do not establish custody.

Failures retain400 validation,401 session,403 authority,404 absent/foreign own
resource,409 state/idempotency conflict,412 stale version and503 unavailable.
No unavailable source is represented by a successful empty assignment list.

## Current candidate discovery

The explicitly user-approved Spec014 supplement implements exactly
`dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER)`.
The existing Dispatch NOLOGIN owner owns its SECURITY DEFINER body with fixed
pg_catalog search_path. PUBLIC remains denied; runtime receives this one EXECUTE,
while private Identity snapshot/credential helpers remain inaccessible. No extra
role, membership, table, login, permission code or target provisioning is added.

Original native Ops account/session/security version/environment, active receiving
Station and exact finite actor SITE_READ plus DELIVERY_ASSIGNMENT_READ are mandatory.
Candidate same-Site grants and actual private V61 COURIER Identity truth are filtered
before bounded UUID-text pagination. Only ID/displayName and cursor leave SQL.
Ops staff, foreign environment, missing/expired/revoked grants and incompatible
Identity truth cannot become candidates.

`DeliveryAssignmentCandidates.list` is the single owning reader. The HTTP adapter
projects its minimal accountId to the published id field; no raw Identity truth
leaves this boundary. Native Identity population then registry locks remain held;
original resource/physical connection/thread, enabled policy, private session and
selected eligible page are checked through commit, including real grant expiry
after the public native callback closes. Empty current pages
are distinct from unavailable/forbidden. Discovery has no assignment/custody effect
and copied IDs never authorize a future command. The writer revalidates actual
current candidate truth and all physical/Orders/terminal/assignment predicates.
The assignment feature/policy remains default OFF.

## Version, replay and currentness

Create requires explicit authoritative current NONE for every exact binding.
Reassign/revoke require the expected current ASSIGNED version and the unchanged
whole set still valid at its Site, before any actual release. All header/items and
ACTIVE/NONE source revisions commit atomically. Same actor/environment/Site/key
and canonical payload replay the original receipt without another effect.
Changed payload conflicts. A historical receipt does not restore old authority.

The original synchronized writable READ_COMMITTED holder, physical connection and
thread are mandatory. Native Identity population precedes registry/physical/
Orders predicates, then terminal source, assignment Site/ID and per-Parcel source
locks in canonical UUID-text order. Public callback proofs expire. Owning private
checks survive to commit and verify the expected new assignment state rather than
requiring the intentionally replaced old NONE/current version.

## Complete-load consumers

`detail`/`courierDetail` issue a live `View` over current identity/version, Site,
assigned Courier and the entire canonical Parcel+Shipment set. List pagination
never truncates this set. `DeliveryAssignmentLoadReads` renders all labels in
bounded100-item Orders batches and denies any incomplete/reordered/foreign result.
An old Courier loses access after reassignment/revocation. Assignment-time custody
versions are observations, not proof of present release or possession.

A release consumer must first discover the requested load, then revalidate that
exact reference inside its own original native command after its physical/Orders
and terminal prefix, before issuing the assignment proof. Do not acquire later
physical/terminal locks from inside an assignment-read callback or reuse a copied
DTO/ETag as authority. Two-sided scans/confirmations, actual release/custody and
their race/rollback/receipt semantics belong to the separate owning release writer.

## Verification boundary

Scoped source/label/policy/load/HTTP and architecture tests cover exact binding,
explicit absence, latest assignment/revocation, proof expiry/substitution, full201
load batching, strict bodies and native adapter delegation. V71→V72 preservation
and the supplied native permission compatibility execute on isolated PostgreSQL.
The clean genuine Booking/two-leg/assignment fixture additionally exercises the
actual producer with native issued Ops/Courier contexts; its token verifier and
scan observations are component fixtures. None of these tests alone is genuine
Mobile acceptance or proof that shared M3/M4, release or Delivery/POD is complete.

The independently supplied strict projection regression from ca0bc6d8 is retained
against the surviving JdbcDeliveryAssignmentCandidates decoder. The overlapping
DeliveryAssignments.candidates implementation is removed. V72 embeds the exact
forward fragment once; private function invocation remains denied to runtime.


## Superseded supporting-source history

The following describes the earlier ca0 revision only. Current candidate engine is the single supplied provider integrated on19499; its adapted five strict projection identities are retained. Do not restore a competing reader from the historical paragraph.

### Candidate projection compatibility correction — Hoang support, 2026-12-06

Hoang PR133 now supports the owning unified `DeliveryAssignments.candidates`
reader from `ea9a0ca4`; the earlier standalone reader/SQL fragment is retired in
preserved Git history, not composed as a duplicate engine or extra EXECUTE.
The existing id/displayName/nextAfter wire, original callback/currentness, SQL,
V72 and native HTTP remain. A candidate-specific strict JsonMapper rejects
unknown fields at either level, missing creator properties and trailing JSON;
invalid/duplicate/unordered/oversized pages and inconsistent cursors remain
ASSIGNMENT_UNAVAILABLE, while a genuinely current empty page stays successful.

Five projection regressions are mandatory in both database CI catalogs; the
inherited case union/skips remain. Scoped verification: 34 Java/HTTP/architecture
PASS plus the affected genuine fresh Booking/two-leg/native-issued assignment PG
case PASS on its prerequisite-corrected rerun; 10 affected report guards PASS.
The first five-case run retained two strictness failures. The first combined
35-case run retained 34PASS/one missing-Web-build prerequisite failure; it is not
reported as one clean 35-case execution. Original reports and source fingerprints
are retained privately. This is source/component verification, not Mobile/shared-
target acceptance, final-head CI, merge/postmerge or parent DSP01/OPS09 DONE.

## BC-074 · Xác nhận giao thất bại tại Station

[Phạm vi đã chốt](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7797883988)
chỉ dùng cho SOURCE/TEST cô lập. Giữ nguyên cấu hình Spring và ACL Runtime.
Dùng hai factory `JdbcWorkforceCommands.forDeliveryFailure` và
`JdbcWorkforceSiteAssignments.forDeliveryFailure` trong cùng fixture Workforce.
Admin thực hiện GRANT_SITE và REVOKE_SITE qua lệnh có sẵn. Không có quyền ngầm từ
DELIVERY_CONFIRM, Pickup hay COD. Cấp cho Courier trong khoảng hữu hạn tại Station
đang hoạt động có SITE_READ và LINEHAUL_RECEIVING. Khi tra lệnh cấp lại, kiểm tra
đúng grant và Station hiện hành đến commit. Thu hồi vẫn dùng đường cũ kể cả khi
trạm mất khả năng nhận.

### Chạy trên bản ghép sau V91

- Nền `eed5f87058e12857fedabd588dcd9cf5df5364f9`, PostgreSQL 18 TEST riêng,
  role và DB tạm theo fixture admin UAT, đã bind Staff TEST. V91 LF có SHA256
  `7CA32337CA889606A4DE754D2212721B7E6FD62EFB1B95AE4301928DE4A981A0`.
- Chạy `python contracts/delivery-assignments/failure-workforce.py <output>`
  với file mới `V91_1__delivery_failure_workforce.sql` **chỉ** trong thư mục
  Flyway tạm của fixture. Dùng transaction Flyway và placeholder runtimeRole
  hiện có. SHA256 đầu ra `9884C433AE830FD222AA88A990446E92B796E4151A60BBF626B26D0F4AE36E61`.
  Chưa ghép với SQL phụ Team Read, V92–V96 hoặc bất kỳ thay đổi khác sau V91.
  Không sao chép vào migration mặc định hoặc chạy trên target dùng chung.
- Dùng đúng ba grant SITE_READ, DELIVERY_ASSIGNMENT_READ và DELIVERY_FAILURE_CONFIRM
  của cùng Courier tại cùng Station. Trong callback admission gọi
  `DeliveryFailureSiteScope.require`. Khi commit đối chiếu transaction, assignment
  và tập grant mới đọc bằng `requireUnchanged`. Identity tự kiểm tra session ở
  beforeCommit. Không giữ callback access sau khi kết thúc admission.

### Bằng chứng giới hạn

25/25 kiểm thử Workforce, cấu hình COD và scope của Triết tại
`9e90b2bdcb046178bd1f70248f7cf4c0a55b0486`. Trên PG18, áp dụng một lần rồi
chạy lại không có thay đổi. Qua Workforce controller với request tổng hợp và
JDBC thật, từ chối Ops, Hub, Station thiếu khả năng nhận và COD. Tra cùng khóa
không nhân đôi, đổi payload bị từ chối. Đăng nhập Courier thật trong fixture,
2/3 quyền bị từ chối, 3/3 hợp lệ với assignment tổng hợp. Thu hồi làm mất
hiệu lực phiên cũ, phiên mới thiếu quyền và lệnh cấp cũ đều bị từ chối.
Sau cleanup còn 0 grant ACTIVE. SHA256 log PG18
`779BE180DA7FCBCF11128493F5A09937951D80D64C170785846CE031922022BE`.

Chưa chứng minh assignment thật, holder, attempt, receipt Orders hoặc Mobile.
Các bước này cần kiểm tra lại trên cùng cohort khi tích hợp CUR-07 và OPS-11.

### Biến thể cho chủ sở hữu TEST Task C

Theo [yêu cầu của Triết](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798171775),
dùng `python contracts/delivery-assignments/failure-workforce.py --task-c <output>`
thay cho lệnh mặc định khi dùng IsolatedAdminTestDatabase. Giữ cùng tên file,
vị trí và thứ tự. Chỉ tạo một trong hai biến thể. SHA256 của SQL Task C
`5184E2F6B70DBE01359A966F335150CF0FAB5EDBD68AE674E70156AEA01014FD`.
Chỉ chấp nhận owner_[a-f0-9]{32} là chủ DB thực. Tên DB vẫn dùng hậu tố
12 ký tự hex độc lập. Giữ binding TEST, giới hạn V91, Team Read và ACL.
Đầu ra mặc định giữ nguyên từng byte.

Đã kiểm với hai bootstrap Java Staff và Admin gốc trên cụm PostgreSQL 18
cô lập có quy ước tên Task C, không chạy Testcontainers. Đã áp dụng, chạy
lại không đổi, kiểm grant, replay, admission, revoke như trên và thu hồi hết.
SHA256 log `5C2323C850B567150E440F7673400B72B03F08910E5C669129258F6FD70AA4E6`.

### BC-077 · Cấp và thu hồi quyền nhận trả trong TEST

Chỉ dùng khi thử giao lại hoặc nhận trả. Tạo một file duy nhất với
`python contracts/delivery-assignments/failure-workforce.py --task-c --handback <output>`
tại vị trí tạm đã mô tả ở trên trước V92. Không áp dụng chồng hai file.
SHA256 `C8C92B5A855F59723A37B81939C33163AE32A9ED840516B7E56DD40785CBEA3B`.
Hai biến thể BC-074 cũ giữ nguyên SHA256. Dùng hai factory `forHandback`
riêng trong fixture. Cả hai vẫn tắt trong ứng dụng. Dùng `forDeliveryFailure`
riêng cho cấp quyền báo thất bại. Một quyền không bao hàm quyền còn lại.

Courier cần SITE_READ và DELIVERY_HANDBACK_CONFIRM. Ops cần SITE_READ và
STATION_HANDBACK_READ, thêm STATION_HANDBACK_CONFIRM khi quét và chốt.
Giữ nguyên Station hoạt động đúng khả năng nhận, thời hạn hữu hạn và xử lý
thu hồi ngay cả khi trạm mất khả năng nhận.

26 kiểm thử Java đạt. PostgreSQL 18 tạm với V91, bổ sung trên, V93/V94
và bốn bảng private V95 đang phát triển. Đã kiểm cấp đúng vai trò, từ chối
trạm sai, phát lại nguyên bản, từ chối cả ba quyền khi trạm mất khả năng
nhận, thu hồi và phát lại thu hồi. Còn 0 quyền ACTIVE. Không kiểm chuyển
custody hoặc tích hợp Mobile trong ca này. SHA256 log
`BF0E72A62047375377EFE1593191A4A709383763805F48299ABDC97FB4B5180B`.

### FIN03-WORKFORCE-ISOLATED-1 · cấp và thu hồi tại Station

[Phạm vi của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/78391414da1603b99765cc6a833a9a84e0da1559/specs/017-cod-collection-cashier-remittance/spec.md#fin03-workforce)
đã chốt cho SOURCE/TEST cô lập. Chỉ ghép hai factory `forRemittance` của
JdbcWorkforceCommands và JdbcWorkforceSiteAssignments trong fixture riêng.
Giữ các constructor mặc định và cấu hình ứng dụng hiện hành. Không tạo quyền
Finance qua đường mời này. Dùng quy trình mời và kích hoạt Staff đã có.

Trên DB Task C TEST mới, sau V91 dùng duy nhất một V91.1 được tạo bằng
`python contracts/delivery-assignments/failure-workforce.py --task-c --remittance <output>`.
SHA256 `4BFD2A3EE83C06DE1D4D20A7CD26EE6E5B529D82613930D991C232A5F50448B9`.
Sau đó dùng V96 từ 78391414 trong test location. Không thay thế migration đã áp dụng.
Không thêm ACL. Các quyết định cấp quyền vẫn đi qua SYSTEM, intent, receipt và audit.
V57 giữ nguyên kiểm tra Finance. V91.1 chỉ cho phép FINANCE nhận ba quyền Cashier.

| Purpose | Đọc | Ghi riêng biệt |
|---|---|---|
| COURIER | SITE_READ + COD_REMITTANCE_READ | COD_REMITTANCE_SUBMIT |
| FINANCE | COD_CASHIER_READ | COD_CASHIER_COUNT hoặc COD_CASHIER_CLOSE |

Trước khi tách profile, 27 kiểm thử Java và hai ca kiểm kê CI đạt. PG18 thử V91, V91.1, V96 và áp lại
V96 không phát sinh thay đổi. Đã kiểm sai purpose, Hub, trạm thiếu khả năng nhận,
sáu grant hữu hạn, replay nguyên bản và xung đột, chặn replay cả năm quyền khi
trạm mất khả năng nhận, thu hồi và replay thu hồi. Còn 0 grant ACTIVE, đã dừng PG.
SHA256 log `082AF6E7A15F6C69BAAFDC236142859AA4F8A007B25B9EA262163E178A4E6224`.
Cấp quyền chưa xác nhận giao dịch nộp tiền. Còn kiểm issuer với phiên, CSRF theo
V57, phiên bản quyền và ca của Finance trong cùng transaction đến commit.

#### Ghép issuer với Finance

Dùng [RemittanceAccess của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/78391414da1603b99765cc6a833a9a84e0da1559/app/backend/src/main/java/com/elogistic/backend/finance/api/RemittanceAccess.java)
nguyên bản. Khi ghép nhánh đã có file này, giữ đúng một bản. Chỉ dùng trong
fixture SOURCE/TEST, không thêm bean tự bật hay endpoint.

1. Giữ nguyên `JdbcCourierAdmission` và transport COURIER. Với FINANCE dùng
   verifier của Finance, `JdbcIdentityBrowserState` FINANCE và
   `ProductionStaffRequestAdmission.finance(browser, origin)` trên request đó.
   Truyền `requests::authorizeCashier` cho `JdbcFinanceChargesAdmission.cashier`.
   Bắt buộc HTTPS, Origin và CSRF gắn đúng phiên kể cả tra biên nhận.
   Dùng POST cho ghi. Không dùng quyền đọc cước để cấp quyền trạm.
2. Ghép `JdbcStationReceivingScope.remittanceStations(source, enabled)` và hai
   admission vào `RemittanceWorkflow`. Tất cả dùng cùng DataSource và cùng
   ConnectionHolder READ_COMMITTED. Mỗi operation chọn hằng Action nội bộ.
   Gọi `courier` hoặc `cashier` rồi chuyển actor và proof trong callback cho
   Finance kiểm bằng `Action.requireScope`. Không lưu proof sau callback.
3. Finance vẫn phải kiểm ca, phân công, version, người, khoản thu và khóa gốc
   đến commit. Chỉ công bố kết quả sau khi giao dịch ngoài trả về thành công.

Trên bản trước khi tách profile, đã kiểm 51 ca Station, Workforce, COD và 3 ca Finance, hai ca kiểm kê CI.
PG18 V96 thử hai phiên thật với tài khoản tổng hợp, token tách audience và
CSRF có bản ghi, servlet request mô phỏng. Cả năm Action đạt tới requireScope.
Đã chặn nhầm audience, actor, trạm, resource, tái dùng proof và dùng COUNT
thay CLOSE hoặc ngược lại. Mất CSRF hay tắt cờ trước commit đều bị chặn.
Trạm mất khả năng nhận chặn cả năm Action. Thu hồi xong còn 0 ACTIVE và đã
dừng PG. SHA256 log `5B8B6E06EE2B6AA266BACA2BB1670E3F1D678CD990CD2B5A88A6ED42CFB8DF21`.
Chưa chạy ghi sổ Finance, xác nhận ca, Android, HTTP thật hoặc M5.3-02.

#### Tách danh sách quyền SQL theo phản hồi của Nam

[Phát hiện của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7800040770)
trên fb231e80 và 4667d048. Bản V91.1 cũ có thêm DELIVERY_FAILURE_CONFIRM
trong danh sách SQL mặc dù Java chặn. Không dùng digest 0ee4681d cho FIN-03.
Không đổi lịch sử trên DB đã chạy. Chỉ tạo profile đã sửa trên DB Task C TEST mới.

Kiểm bằng `python contracts/delivery-assignments/test_failure_workforce.py`.
Hai CHECK chỉ thêm đúng năm quyền vào V91. Không còn BC-074 và BC-077 trong
intent hoặc replay của remittance. Không ghép với --handback. Ba biến thể cũ
giữ nguyên digest. PG18 đã kiểm trực tiếp cả bốn mã ngoài phạm vi qua SYSTEM,
đều bị từ chối 23514 trước khi tạo grant. Đã chạy lại đủ năm Action, tách
COUNT và CLOSE, chặn sai resource, mất cờ và CSRF trước commit, đổi capability,
revoke và replay. 0 ACTIVE, cụm thử đã dừng. SHA256 log `5593CF2C2060BF9C06F571213B5DE84EF8D08BC2237C0B8E9711E2D48982A409`.

#### Fixture kiểm thử FIN-03 cho Nam

Dùng [RemittanceWorkforceFixture](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/RemittanceWorkforceFixture.java)
và [RemittanceIssuerFixture](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/web/RemittanceIssuerFixture.java)
trong DB Task C mới do test sở hữu. Dùng đúng V91.1 tách riêng ở trên và V96.
Chuẩn bị Staff TEST, SYSTEM IAM từ fixture quản trị, Station đang hoạt động có
SITE_READ và LINEHAUL_RECEIVING, hàng đợi mời rỗng. Không cần tạo sẵn Courier,
Cashier, grant hay token. Gọi từ ngoài transaction. Dùng cùng DataSource runtime
với JdbcStaffAdministration, cùng requestId SYSTEM và protection của fixture.

```java
RemittanceWorkforceFixture.verify(source, admin, fixture.protection(), requestId, stationId, session -> {
    var actor = session.execute(RemittanceAccess.Action.CASHIER_HISTORY, (cashier, access) -> {
        var resource = TransactionSynchronizationManager.getResource(session.source());
        RemittanceAccess.Action.CASHIER_HISTORY.requireScope(resource, access, cashier, session.station());
        return cashier;
    });
    assertEquals(session.cashier(), actor);
    assertNotEquals(session.courier(), actor);
});
```

Trong callback, chuyển access cho Finance cùng actor, Station, ca và selection
đúng operation. Không tạo transaction mới trong callback. Mỗi lần execute tạo
request mới trên một trong hai phiên. COURIER_HISTORY và CASHIER_HISTORY dùng GET,
SUBMIT, COUNT và CLOSE dùng POST. Mỗi lần ghi hoặc tra phải dùng đúng Action nội bộ.
Phiên có login, JWT tách audience và CSRF của Finance. Request servlet mô phỏng.
Chỉ dùng cho test. Sáu grant cùng hạn tối đa 300 giây, không tự gia hạn.
Kết thúc kiểm tra thu hồi grant và xác minh cả hai phiên đã vô hiệu.

PG18 đã gọi cả năm Action trên cùng Station. Gây rollback từ consumer,
chặn proof đã thoát, giao dịch mới thành công. Còn 0 phiên và 0 grant ACTIVE
của hai actor. PG đã dừng. SHA256 log `CD3BB2138DEDBC1BE097591AE9215B4F336FB35084B8EECF74C0BEC46E07B9C9`. Chưa ghi tiền hay xác nhận ca.

### FIN03-SHIFT-ISOLATED-2 · cấp quyền phân ca

Chỉ dùng trên Task C TEST cô lập mới. Giữ nguyên cấu hình năm quyền ở trên nếu không thử phân ca.
Với V91 có Team Read từ #220 `5e6a0166`, chỉ dùng profile sau trên Task C TEST cô lập mới
sau V91 và trước V96. Truyền đúng file `contracts/cod-collection/station-scope.sql` của #220.
Không chạy chồng hai bản V91.1.

`python contracts/delivery-assignments/failure-workforce.py --team-read-v91 <station-scope.sql> --task-c --remittance --shift <output>`

Bản này kiểm SHA-256 nguồn sau chuẩn hóa LF, yêu cầu cả hai CHECK có Team Read,
giữ giới hạn TEST và 11 danh sách quyền. SHA-256 đầu ra
`17923907e5314f5b81e87dc50ee2cf1006a49e6a1e8f73e05d3dfab084adf3b7`.

Với V91 cũ chưa có Team Read, tạo **một** V91.1 riêng bằng
`python contracts/delivery-assignments/failure-workforce.py --task-c --remittance --shift <output>`.
SHA-256 `7c80d7a92e5127a676b6b330de30ce6bce8cbedc75bab52e54bd7e59d618fb05`.
Sau đó dùng V96 trong test location. Không đổi file đã áp dụng hay ghép với Handback.

Hai factory `forCashierShift` của JdbcWorkforceCommands và JdbcWorkforceSiteAssignments
chỉ thêm COD_CASHIER_ASSIGN cho OPERATIONS tại một Station có LINEHAUL_RECEIVING,
có thời hạn. Quyền này không tự cấp SITE_READ và không cho phép tự mở ca.
Chạy `RemittanceWorkforceFixture.verifyCashierAssignment` với SYSTEM TEST, Station đủ điều kiện,
Hub và Station thiếu chức năng nhận. PG18 đã kiểm cấp, phát lại, thu hồi và từ chối
phát lại sau thu hồi, sai purpose, sai điểm, hạn vô hạn và cấu hình cũ.
Không còn grant phân ca ACTIVE và không ghi dữ liệu Finance.
Đây mới là bước cấp quyền. Khi thực hiện lệnh vẫn phải kiểm SITE_READ, quản lý R19,
thu ngân R23 và toàn bộ lịch sử người phân ca ở cùng giao dịch.

### FIN03-SHIFT-ISOLATED-2 · ghép lệnh của Finance

[Issuer 91516944](https://github.com/phamquoainam/logistics-capstone-project/commit/9151694429d08fd2fd64bebf95afbfc20b356cc1)
dùng đúng CashierShiftAccess từ #229 ở 99f96902. Giữ một bản interface khi ghép.
Không có bean mặc định. Mỗi lần gọi dùng một phiên, một giao dịch READ_COMMITTED
và đúng Station. Người được chỉ định phải có đủ READ, COUNT, CLOSE.
Phân ca và đổi người dùng phiên OPS của R19. Mở ca dùng phiên FINANCE của R23.
Kiểm đếm yêu cầu READ và COUNT độc lập với CLOSE.

- `RemittanceWorkforceFixture.verifyShift` tạo nhân sự TEST và cấp quyền hữu hạn.
  Truyền callback `(session, people) -> CashierShiftProofChecks.verify(source, session, people)`
  cho ca kiểm quyền riêng. Fixture thu hồi tám grant và kiểm session trong khối cleanup.
- Khi ghép với Finance, dùng một cohort mới. Đăng ký membership R19 cho
  `session.manager()` và R23 cho `session.cashier()` bằng `people.append`
  với hai mã người tổng hợp khác nhau, revision 1 và hạn hữu hạn.
  Chỉ fixture TEST được lập liên kết này. Không lấy từ request hoặc dữ liệu demo.
- Gọi `session.execute(Action.ASSIGN, ...)`, REASSIGN hoặc OPEN với callback nhận
  actor và CashierShiftAccess. Gọi `session.count(...)` để nhận đồng thời
  cashierId, RemittanceAccess và CashierShiftAccess. Không gọi lồng phiên.
  Finance truyền toàn bộ lịch sử người phân ca theo thứ tự revision, kể cả lặp.
  Đọc lại bằng khóa gốc trong giao dịch mới nếu mất phản hồi.

PG18 cô lập đã kiểm từ chối khác trạm, hết hạn, hai tài khoản cùng người, thiếu lịch sử,
rút membership trước commit và dùng lại proof ngoài callback. Một lượt COUNT ban đầu
quá thời hạn do đọc lặp thông tin phiên. Sau khi chỉ đọc ID bất biến một lần và giữ
kiểm tra phiên hiện hành, ca trên đạt với nguyên timeout.
SHA-256 `4DFDDDFF631E936914A7EA8B577FDFED3CBF0DFE72AF7ECEAB6ACFA501B539BC`.

Ghép V96.1 cùng JdbcCashierShiftCommands từ #229 trên PG18 TEST khác.
Rút R23 ngay trước commit đã rollback bản ghi ASSIGN từ 1 về 0.
Sau đó ASSIGN, tra biên nhận, OPEN, tra lại và phát lại OPEN chỉ tạo hai revision.
Đã kiểm thu hồi và dừng PG. SHA-256 `873D6A2BF7A6A377809C8D279A13D0CC40526F18F0986B3A5487F7BABF816FEA`.
Chưa chứng minh lệnh đổi người bằng Finance JDBC, kiểm đếm tiền, thiết bị, HTTP hay
bằng chứng danh tính sau khi khởi động lại. Không dùng fixture thay cho Workforce lưu bền.

### FIN03-CASHIER-JOURNAL-HTTP-1

[Phạm vi #229](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7814779484)
và [mã Identity/Dispatch](https://github.com/phamquoainam/logistics-capstone-project/commit/2dd2f45964a2e1ed0ac1e2983fcc9e476ac7bac7).
Chỉ SOURCE/TEST cô lập. Cần cấu hình Workforce và Finance HTTPS hiện hành,
profile customer, identity, postgres, test, customer.rollout=SANDBOX,
identity.finance-charges.enabled=true, identity.finance-charges.environment=TEST,
shipping.pilot.environment=TEST và shipping.pilot.cashier-journal-enabled=true.
Cờ cuối mặc định tắt. Không có migration, ACL hay quyền mới.

Chỉ POST JSON `/api/v1/finance-operations/sites/{stationId}/remittances/journal`.
UUID dạng chuẩn chữ thường. Same-origin HTTPS, FINANCE bearer và CSRF, no-store.
Không query, Idempotency-Key hay If-Match. Login và refresh trả accountId.
Không lấy quyền sổ ca từ /me hoặc từ quyền cước.

Controller của Finance dùng `@Qualifier("financeRequests") StaffRequestContext`
và bean RemittanceWorkflow duy nhất trên cùng DataSource. Lấy request hiện hành rồi gọi
`workflow.cashier(request.encodedAccess(), request.requestId(), stationId, RemittanceAccess.Action.CASHIER_HISTORY, work)`.
Trong work, Finance xác minh proof, ca OPEN và phân công hiện hành khi đọc current/list,
kiểm lại tới commit. Trả kết quả sau khi workflow kết thúc. Xử lý từ chối Station
trước khi trả dữ liệu. Không khởi tạo giao dịch ngoài, không gọi COUNT/CLOSE hoặc
giữ proof sau callback. Phía Web không dùng /me làm điều kiện mở sổ.

Ngày 18/12, 6/6 JUnit và kiểm tra số ca bắt buộc ở cả hai chế độ đạt.
Gọi RemittanceWorkforceFixture.verifyJournal trên PostgreSQL 18 cô lập, dùng servlet
request/response mô phỏng với guard, cookie, CSRF, login, refresh, phiên, grant và
giao dịch thật. Chỉ cấp một COD_CASHIER_READ hữu hạn tại Station. Cả hai lần
đọc tới proof đạt, /me và charges trả 403. Chặn đổi trạm trong callback, COUNT,
CLOSE. Tắt cờ ở beforeCommit trả 403 và xác minh STATUS_ROLLED_BACK. Logout,
thu hồi, không còn phiên hoặc grant của fixture, không ghi Finance, cluster đã dừng.
SHA-256 log `A130CB034D38240CDA6AECA1C8F5F54CF681035EFC48D906C8391069292D8336`.
Chưa kiểm controller/list, phân công ca trên trình duyệt, TLS thật hoặc E2E.

### FIN03 R19 cashier candidates

[Internal TEST request](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7828869484).
Reuse the isolated shift issuer and original V91.1 shift profile. No route, grant,
schema, Spring registration or change to the Finance commands. Call
`CashierShiftWorkflow.candidates(encoded, request, station)` inside the original
OPS request admission. Both directory adapters must exist. The TEST adapter
uses the synthetic R19/R23 memberships already supplied to the fixture.

Return an immutable list of `CashierShiftPeople.Candidate(accountId, displayName)`.
The actor needs current R19 membership, SITE_READ and COD_CASHIER_ASSIGN at the Station.
The selected R23 needs a different underlying person, an eligible Finance account,
active membership and finite READ, COUNT and CLOSE grants there. Keep the same
transaction and revalidate the selected identities, memberships and grants before
commit. No person reference is returned. Recheck with `withAssignment` on submission.

For isolated PG18 verification use `RemittanceWorkforceFixture.verifyShift` with
`CashierShiftProofChecks.verify`. Exercise `verifySamePerson` on an independent
synthetic membership set for the same session pair. The combined test rejected
missing membership and the wrong Station, filtered expired and revoked Cashiers,
returned one current target and rejected revoked manager access. It also excluded
two accounts for one person. All eight original test grants were revoked and no
Finance rows were written. Private run log SHA-256
`6E68ADA21AA1E31F40278C32FAA05F60FF3F9A9FAE6E917566D286DF2BB10BA8`.
This evidence concerns R19/R23 only. Courier versus R23 is a separate check.

### FIN03 Cashier closing issuer

[Consumer contract](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829075503).
Only the isolated TEST host with the existing FINANCE admission, exact HTTPS origin,
CSRF and `shipping.pilot.cashier-closing-enabled=true` issues this callback.
Default off. Use one `CashierClosingWorkflow` and the existing Station adapter.

| POST under /api/v1/finance-operations/sites/{stationId}/remittances/closing/ | Key | Current R23 grants |
| --- | --- | --- |
| review | none | READ + CLOSE |
| confirm | one original UUID | READ + CLOSE |
| receipt | one original UUID | READ |

Reject query strings, duplicate keys, cross-operation calls, wrong Station,
invalid session and late key changes. Finance must verify the original actor,
shift and receipt, and prove custody for outstanding amounts before closing.
The admission does not grant /me, Charges, assignment, journal or count.

Run `RemittanceWorkforceFixture.verifyClosing` with false then true in isolated
PG18 V96. READ alone admitted receipt and denied review and confirm. READ plus
CLOSE admitted all three. Key change before commit rolled back. Logout and grant
cleanup passed. No Finance row was written. Log SHA-256
`9B91DBCFFA437920BA64B1566037FCC16D8E648AD35183F521C2D5998F1A9E27`.
This checks the issuer with servlet request fixtures. The Finance controller,
actual close command and Web acceptance remain separate.

### FIN03 R19 Station history and assignment admission

Only the isolated test profile with both Operations and shipping pilot in TEST
may opt in with `shipping.pilot.cashier-assignment-enabled=true`. Default off.
The OPS filter accepts these five JSON POSTs under
`/api/v1/ops/sites/{stationId}/cashier-shifts/` with HTTPS, exact Origin and
session-bound CSRF. No query, If-Match or additional route is accepted.

| Operation | Idempotency-Key | Consumer |
| --- | --- | --- |
| candidates | absent | candidates, account ID and display name only |
| list, history | absent | withDirectory, even when no R23 qualifies |
| confirm, receipt | one original nonzero canonical UUID | Finance checks the original payload and actor |

The request keeps its path, method and key through reauthorization.
Use `CashierShiftWorkflow.withDirectory` and call the supplied check on the
same resource and Station inside the Finance transaction. Do not use candidate
presence as authority. Active R19 membership, SITE_READ and COD_CASHIER_ASSIGN
must hold through commit. Use withAssignment for the target-specific command.

Filter and configuration tests passed 19/19 including Finance regressions.
The signed OPS servlet fixture used real PG18 V96 via verifyShift and
CashierShiftProofChecks. Empty roster, incorrect resource, wrong Station,
escaped callback and R19 withdrawal before commit were checked. All eight
temporary grants were revoked. No Finance row was created. Isolated log SHA-256
`0DC8B3A75DE457D835341F96CD613F20107F740BBBFD257AA18EA04B0620FBBC`.
The controller, Finance persistence and integrated browser acceptance on
[PR 229](https://github.com/phamquoainam/logistics-capstone-project/pull/229)
remain separate.
