# M0-v1 — Courier/native và quyền ghi Network/Staff

Ngày: 01/12/2026. Base: `fafae52a3ccf365ff5cfca6bb508c03dbce48eca`.

**ACCEPTED FOR LOCAL/TEST SOURCE/TEST IMPLEMENTATION — Owner01/12/2026.**
Quyết định Owner trong chat: **“Chốt M0-v1 LOCAL/TEST, triển khai tiếp”**, trả lời
trực tiếp câu hỏi chốt bốn quyết định M0-NATIVE/M0-STAFF/M0-NETWORK/M0-ENV.
Controlled amendment: [ADR-0026](../../docs/architecture/decisions/ADR-0026-m0-native-workforce-network.md).
Đây là quyền triển khai theo contract, không phải bằng chứng code/runtime đã có,
quyền production hoặc lý do để tick task DONE trước nghiệm thu.

## 1. Quyết định cần chốt một lần

| ID | Contract M0-v1 đề xuất |
|---|---|
| M0-NATIVE | Purpose `COURIER`, JWT audience `COURIER`; opaque refresh trong OS secure storage, gửi bằng JSON qua HTTPS, không dùng cookie browser. |
| M0-STAFF | Current exact SYSTEM `IDENTITY_MANAGEMENT` + scope `IDENTITY` của Realm được mời, khóa/mở Staff và cấp/thu hồi explicit site scope qua API riêng. Không đổi target exclusions của API ordinary IAM. |
| M0-NETWORK | Dedicated SYSTEM Admin có `ADMIN_DASHBOARD_READ` + `ADMIN_NETWORK_READ` + **grant mới, explicit** `ADMIN_NETWORK_WRITE` trong cùng Realm được ghi site/link/coverage. READ không suy ra WRITE. |
| M0-ENV | Chỉ source/test và môi trường LOCAL/TEST cô lập, các flag mặc định false; mail SANDBOX. Không chọn production provider hoặc cấp tài khoản thật. |

Reuse engine Identity/session/proof/outbox/password và Station custody hiện hữu.
Không tạo auth engine, registry, coverage calculator hoặc custody truth thứ hai.

Flags mới đề xuất: `identity.courier-native.enabled`,
`identity.workforce-management.enabled`, `dispatch.network-write.enabled`,
`merchant.network-coverage-write.enabled`, tất cả default false. Enabling chỉ hợp
lệ với LOCAL/TEST, physical bindings/trusted HTTPS/SANDBOX hiện hữu; thiếu một
prerequisite phải fail closed, không fallback sang Demo hoặc operator credentials.

Các delta cần chốt:

- [ADR-0009](../../docs/architecture/decisions/ADR-0009-production-identity-lifecycle.md): thêm native transport; giữ nguyên browser JWT/cookie/CSRF.
- [ADR-0019 NWS](../../docs/architecture/decisions/ADR-0019-dedicated-operations-staff-foundation.md): thêm Courier purpose/admission và runtime registry/site-assignment commands.
- [ADR-0021](../../docs/architecture/decisions/ADR-0021-local-staff-directory.md): thêm workforce write/read surface riêng; giữ nguyên SUPPORT-only GET và quyết định paused list cũ.
- Dedicated Admin registration/grant allowlist chỉ thêm `ADMIN_NETWORK_WRITE` sau explicit provisioning. Ordinary IAM account vẫn giữ exact IAM pair, không union với Admin/Staff.

## 2. Courier/native

### 2.1. Identity và transport

- Tài khoản mới do Staff invitation tạo, purpose bất biến `COURIER`. Không chuyển
  Customer/SUPPORT/OPERATIONS/SYSTEM sang Courier, không public self-registration.
- Audience `COURIER` độc lập với SYSTEM/STAFF/OPS/Customer; server kiểm purpose,
  account ACTIVE + verified, session, auth version, expiry/revocation mỗi request.
  JWT signature hoặc role/name từ client không tạo authority.
- Reuse giới hạn đã accepted: access tối đa900s, absolute session28800s,
  meaningful-activity idle1800s; JWT không vượt session deadlines.
- Access chỉ trong memory. Opaque refresh lưu OS secure storage có bảo vệ bởi
  Keychain/Keystore; không AsyncStorage/plaintext/log/URL/clipboard. Không lưu password.
  Contract không chọn một Expo SDK API chưa được kiểm chứng cho SDK57 của repo.
- Native auth POST không nhận Cookie/Origin/Authorization và không trả Set-Cookie;
  transport lẫn browser trả403 `NATIVE_TRANSPORT_REQUIRED`. Đây là chống lẫn context,
  không phải chứng minh một ứng dụng/device đáng tin. HTTPS kiểm chain + hostname;
  không trust-all, không hardcode production key/provider hoặc app secret.
- Refresh single-flight, atomic rotate, strict replay revoke family, không grace
  hoặc blind retry. Mất response refresh hoặc lỗi persist refresh mới: xóa local
  credentials, yêu cầu login; không gửi lại refresh cũ. Refresh/me polling không
  gia hạn idle. Backend mới là authority về thời gian.
- Logout ACK204 mới chứng minh server revoke. Mất response: xóa local credentials,
  hiện kết quả server chưa xác nhận, không báo chắc đã revoke. Disable/reset/revoke
  scope phía Admin phải revoke sessions trong transaction và request tiếp theo deny.
- Invitation single-use24h và recovery single-use15min, dùng proof/hash/outbox
  hiện hữu; password policy15 Unicode code points, tối đa72 UTF-8 bytes, không trim.

### 2.2. HTTP native (base `/api/v1`)

JSON object đóng, reject field lạ/duplicate key; auth body tối đa8KiB; không query
token. Error flat `{ "code": "..." }`; `X-Request-Id` do server sinh và
`Cache-Control: no-store`. Refresh canonical base64url32bytes; JWT không xuất ra logs.

| Method/path | Request JSON | Thành công |
|---|---|---|
| POST `/courier-auth/activation` | `{token, password}`; purpose lấy từ proof record | 204, không auto-login |
| POST `/courier-auth/login` | `{email, password}` theo exact identity hiện hữu | 200 `NativeSession` |
| POST `/courier-auth/refresh` | `{refreshToken}` | 200 `NativeSession`, token cũ consumed |
| POST `/courier-auth/logout` | `{refreshToken}` | 204, idempotent family revoke |
| GET `/courier-auth/me` | Một `Authorization: Bearer <access>`; không Cookie/Origin/body/query | 200 `CourierSubject` |
| POST `/courier-auth/recovery` | `{email}` | 202 generic dù account không tồn tại/sai purpose |
| POST `/courier-auth/recovery/confirm` | `{token, password}` | 204, revoke mọi session cũ |
| GET `/courier/sites` | Một Courier bearer; không body; current Dispatch scope | 200 `{items:[{id,code,name,type,version}]}` |
| GET `/courier/sites` với `Accept: application/vnd.argopost.courier-sites.v2+json` | Cùng scope, chỉ grants Courier hiện hành của chính tài khoản tại từng điểm | Thêm `permissions` để lọc menu. Vẫn kiểm quyền từng hành động, phân công, phiên bản, ca và nguồn dữ liệu. |

`NativeSession = {accountId, accessToken, refreshToken, expiresAt, absoluteExpiresAt}`.
Native proof `token` có encoding `v1.<proofId>.<verifier>`: proofId canonical nonzero
UUID và verifier canonical base64url của32 random bytes (43 ký tự). Locator không
phải authority; backend xác minh purpose/subject/expiry/current principal + HMAC.
Activation/recovery-confirm dùng proofId làm operation key nội bộ, fingerprint có
key bind token + password + purpose. Exact retry còn hợp lệ trả204; payload khác
trả409, không activate/reset lần nữa. Không cần client gửi actor/purpose/realm.
Courier recovery reuse `RECOVERY`15m hiện hữu, HMAC/AAD label riêng cho Courier,
sealed outbox format3/no Realm; không mở generic invitation verifier cho recovery.
Invitation format1/Staff format2 và byte binding hiện hữu được giữ nguyên.
Wire contract cho client: [Courier native OpenAPI](../openapi/courier-native-auth.yaml).

`CourierSubject = {accountId, displayName, securityVersion}`. IDs canonical nonzero
UUID, times RFC3339 UTC. DTO đóng, không roles do client chọn. Login sai/expired/
revoked/replay trả401; malformed400; proof invalid/expired400
`TOKEN_INVALID_OR_EXPIRED`; rate limit429; dependency503. Không leak email existence.
GET sites trả current ACTIVE + effective SITE_READ grants của đúng Courier;
principal hợp lệ chưa được cấp site nhận danh sách rỗng. Không trả assignment/POD
hoặc claim Courier đã nhận custody từ việc login/được cấp site.

## 3. Staff write contract

### 3.1. Actor, target và scope

- Actor là current exact SYSTEM IAM pair `IDENTITY_MANAGEMENT/IDENTITY/<realmId>`.
  Browser commands giữ Bearer + exact trusted Origin + HTTPS như IAM commands hiện
  hữu; cookie không làm command authority. Browser auth/activation giữ nguyên CSRF
  binding + `X-CSRF-Token` hiện hữu, không áp native transport lên browser.
  Không cho Customer/SUPPORT/OPS/COURIER gọi API quản trị.
- Target mới chỉ `SUPPORT`, `OPERATIONS`, `COURIER` trong cùng physically bound
  LOCAL/TEST Realm. Không target Root, dedicated Admin, ordinary IAM, Customer,
  chính actor; không purpose conversion hoặc tự cấp quyền quản trị.
- Provision chỉ tạo pending account + invitation intent/audit/receipt atomic;
  không mặc định site/business grant. Sau activation, Admin cấp site riêng.
- Inviter có authority toàn Realm, chỉ cấp site thuộc chính bound registry đó,
  explicit UUID và effective interval. Không wildcard/region inheritance, không
  cấp domain permission ngoài allowlist/capability của target purpose/site.
- OPERATIONS: `SITE_READ`, `STATION_INTAKE` theo NWS hiện tại; INTAKE chỉ STATION
  có capability tương ứng. COURIER: `SITE_READ` cho foundation. SUPPORT: không
  nhận Dispatch site permission qua contract này. Ticket/Finance/POD grants tách biệt.
- Bounded Station M2 amendment03/12, accepted
  [NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843):
  OPERATIONS thêm explicit `STATION_INVENTORY_READ`, `STATION_SORT_WRITE`,
  `STATION_MANIFEST_READ`, `STATION_MANIFEST_WRITE`, `STATION_MANIFEST_SEAL` tại
  exact active STATION có physical STATION_INTAKE capability. Mỗi quyền độc lập;
  Inventory cần cả SITE_READ, không tự có từ Intake hoặc chức danh. Giữ finite
  Workforce grants/receipt/audit/version/session revoke; không cấp tự động hoặc
  mở rộng COURIER/SUPPORT/Hub/Production. Xem
  [accepted contract](../station-inventory/README.md); policy không là runtime PASS.
- Grant/revoke và account-state change bump security version/revoke affected
  sessions trong cùng transaction. Revoke giữ lịch sử; grant mới có ID mới.
  Mở lại chỉ verified account đã DISABLED; không kích hoạt pending hoặc hồi sinh session.

### 3.2. HTTP Staff (SYSTEM browser, base `/api/v1`)

API mới `/admin/workforce` tránh đổi semantics/capture route của frozen
`GET /admin/staff[/{id}]` và `/admin/users`.

| Method/path | Request | Thành công |
|---|---|---|
| GET `/admin/workforce` | Query `purpose?`, `state?`, `after?`, `limit?` (default20, max50); không body | 200 `WorkforcePage` |
| GET `/admin/workforce/{accountId}` | không body/query | 200 `StaffRecord` + ETag |
| POST `/admin/workforce/invitations` | `{displayName,email,purpose,reason}` | 201 `CommandReceipt` |
| POST `/admin/workforce/{id}/invitation/resend` | `{reason}` + If-Match | 200 `CommandReceipt` |
| POST `/admin/workforce/{id}/invitation/cancel` | `{reason}` + If-Match | 200 `CommandReceipt` |
| PUT `/admin/workforce/{id}/state` | `{state:"ACTIVE"\|"DISABLED",reason}` + If-Match | 200 `CommandReceipt` |
| GET `/admin/workforce/{id}/sites` | không body/query | 200 `{items:[SiteGrant]}` |
| POST `/admin/workforce/{id}/sites` | `{siteId,permission,effectiveFrom,effectiveTo,reason}` + If-Match Staff ETag | 201 `CommandReceipt` |
| POST `/admin/workforce/{id}/sites/{grantId}/revoke` | `{reason}` + If-Match grant ETag | 200 `CommandReceipt` |

`StaffRecord = {accountId,displayName,maskedEmail,purpose,accountStatus,version}`;
accountStatus là `PENDING_ACTIVATION|ACTIVE|DISABLED` hiện hữu, không employment/HR facts.
`WorkforcePage = {items:[StaffRecord],nextCursor}`; cursor opaque bind actor/Realm/
filters/snapshot, current authority recheck mỗi page. `SiteGrant = {id,accountId,
siteId,permission,state,effectiveFrom,effectiveTo,version}`, state ACTIVE/REVOKED.
Staff search chỉ có các filter đã liệt kê; không fake facility/title/phone dữ liệu.
Staff JSON body tối đa16KiB; displayName1..120, email theo CustomerEmail hiện hữu,
purpose đóng SUPPORT/OPERATIONS/COURIER; reason1..500. Native proof tối đa512 ký tự,
không echo proof trong validation errors hoặc audit.

Wire schema: [Workforce OpenAPI](../openapi/workforce-management.yaml). Staff
`version`/ETag là security version hiện tại. `CommandReceipt.targetId` là Staff
account; `committedVersion` là security version của Staff sau lệnh, kể cả lệnh site.
`SiteGrant.id/version` là assignment ID/version riêng, lấy từ GET sites; dùng
assignment version cho If-Match khi revoke. Sau lệnh thành công, đọc lại Staff/sites
để có current versions; receipt replay không phải current-resource snapshot.
Cursor hiện tại là token opaque do server phát, bind actor/security version/Realm/
filter/limit và masked snapshot; hết hạn15 phút hoặc source đổi thì400, tải lại từ
trang đầu. Không suy ra tổng nhân viên từ số dòng trang hiện tại.

Scope writer dùng public owner ports trong một physical callback: Identity tạo
intent/receipt/audit và tăng version/revoke sessions; Dispatch ghi canonical
assignment cùng receipt riêng rồi seal intent qua hàm Identity chỉ cấp EXECUTE cho
`dispatch_network_writer`. Runtime không được seal hoặc raw DML các evidence này.
Deferred constraints từ chối Identity intent thiếu completion hoặc Dispatch receipt
thiếu fact; không có Identity SELECT/DML private Dispatch table hay chiều ngược lại.
NWS offline receipts/assignment IDs/FKs và lịch sử activation/recovery giữ nguyên.

Activation SUPPORT/OPERATIONS dùng adapter được cấp quyền hiện tại; COURIER dùng
native activation ở mục2. Proof không trả cho Admin trong receipt/list và không
auto-login. Email bằng sandbox intent/outbox sau commit, không gửi trong DB transaction.
Duplicate identity trả generic409 `IDENTITY_CONFLICT`, không disclosure purpose cũ.

## 4. Network write và Coverage/Route

### 4.1. Permission

`ADMIN_NETWORK_WRITE` là code mới, scope `IDENTITY/<same Realm>`, chỉ được cấp
explicit qua dedicated Admin provisioning/delegation được amendment này chấp nhận.
Không tự grant/migrate tất cả Admin READ thành WRITE; Staff API không cấp code này.
Kênh cấp ban đầu là controlled offline Root/Admin provisioner, explicit opt-in
cho từng account; không có API tự cấp/network-role delegation mới trong M0.
Mỗi network command yêu cầu conjunction ENTRY + NETWORK_READ + NETWORK_WRITE,
current dedicated Admin registration, same physical/environment binding.

Admin IAM/Staff write không mặc nhiên có network write và ngược lại. Ops/Courier
site grant không cho cấu hình registry hoặc quản lý grant. Portal/menu lấy từ
authority server; có READ hiển thị read-only, không có nút ghi rồi dựa vào lỗi403.

### 4.2. HTTP Network (SYSTEM browser, base `/api/v1`)

Giữ hai GET `/admin/carrier-sites[/{id}]` hiện hữu. Bổ sung:

| Method/path | Request | Thành công |
|---|---|---|
| POST `/admin/carrier-sites` | `SiteInput` | 201 `CommandReceipt` |
| POST `/admin/carrier-sites/{id}/versions` | `SiteRevisionInput` + If-Match | 201 `CommandReceipt` |
| POST `/admin/carrier-links` | `LinkInput` | 201 `CommandReceipt` |
| POST `/admin/carrier-links/{id}/versions` | `LinkRevisionInput` + If-Match | 201 `CommandReceipt` |
| GET `/admin/network-coverage` | `after?`, `limit?` max50; current Admin READ | 200 `{items:[CoverageRevision],nextCursor}` |
| POST `/admin/network-coverage` | `CoverageInput` | 201 `CommandReceipt` (DRAFT) |
| POST `/admin/network-coverage/{id}/publish` | `{reason}` + If-Match | 200 `CommandReceipt` (PUBLISHED) |
| GET `/public/network/stations` | `areaCode`, `serviceCode?`, `after?`, `limit?` max50 | 200 public active site page |
| GET `/public/network/coverage` | `fromAreaCode,toAreaCode,serviceCode` | 200 `CoverageDecision` |

Body đóng, tối đa32KiB, không PATCH/DELETE trực tiếp fact/version đã xuất bản:

- `SiteInput = {code,name,type,locationText,areaCode,latitude?,longitude?,timezone,
  operatingHours,capabilities,state,effectiveFrom,effectiveTo?,reason}`.
  Code uppercase `[A-Z0-9][A-Z0-9-]{0,31}`, name1..120, locationText1..500;
  type STATION/HUB bất biến cùng code; area/service refs phải có trong canonical
  catalog. Coordinates phải cùng có/cùng vắng, lat[-90,90]/lon[-180,180]; không provider.
  timezone IANA. operatingHours map MON..SUN tới max2 interval `HH:mm-HH:mm` mỗi ngày,
  không overlap/cross-midnight (tách thành hai ngày). capabilities whitelist
  SITE_READ/STATION_INTAKE, HUB không STATION_INTAKE; state ACTIVE/INACTIVE.
- `SiteRevisionInput` là SiteInput bỏ code/type; bắt buộc full replacement các
  trường cấu hình để tránh lost update. EffectiveFrom không quá khứ; end nếu có >start.
- `LinkInput = {fromSiteId,toSiteId,serviceCode,datasetVersion,areaCode,dropOffCode,
  effectiveFrom,effectiveTo?,reason}`; hai endpoint khác nhau, cùng environment,
  đúng current site/version/capability và canonical service/coverage refs.
  `LinkRevisionInput` giữ cùng endpoints và thay effective configuration; không
  gán link là bằng chứng trip/arrival/custody hoặc tự tính ETA.
- `CoverageInput = {datasetVersion,serviceCode,fromAreaCode,toAreaCode,originSiteId,
  destinationSiteId,linkId,effectiveFrom,effectiveTo?,reason}`; refs phải đồng nhất,
  route directed, site active. Dataset/version immutable, không publish chồng interval
  cùng service/from/to hoặc hồi tố; không thêm/sửa tariff và không sửa old quote/booking.
- `CoverageRevision` thêm server `id,version,state` DRAFT/PUBLISHED và public
  provenance `LOCAL_TEST`; `CoverageDecision = {available,quoteEligible,reasonCode,
  datasetVersion,serviceCode,originSiteId,destinationSiteId,linkId,linkVersion}`.
  Khi unavailable, refs nullable và reasonCode bắt buộc. Không suy ra có tariff
  từ việc có tuyến; quoteEligible chỉ true khi Pricing reader xác nhận published
  tariff tương thích. Chưa có Pricing source phải unavailable, không hardcode giá0.

Không đổi hồi tố bản đã chốt; newest effective revision governs và end thực tế là
min(declared end,next revision start), không UPDATE historical open-ended snapshots.
Deactivate site/link phải kiểm open booking/custody qua public owner ports và
trả409 `RESOURCE_IN_USE` khi làm mồ côi việc đang mở; không âm thầm reroute/release.
Không bắt future Trip producer chưa được phép chạy làm dependency M0, nhưng phải
bổ sung its reference guard trước khi kích hoạt future producer đó.

Coverage vẫn do **Merchant** sở hữu (Spec004), registry/link/site scope do **Dispatch**.
Workflow gọi public write/read ports của từng owner trong transaction được chấp nhận;
Dispatch không DML/SELECT private Merchant tables. Public reader chỉ xuất site name/
public location/hours/coverage, không Staff identities/permissions/private grant data.
Không tạo coverage engine mới hoặc lấy registry topology làm price/booking truth.

## 5. Quy tắc mutation, lỗi và data ownership

Network editor/history binding adds GET `/admin/carrier-sites/{id}/versions`,
GET `/admin/carrier-links/{id}` and GET `/admin/carrier-links/{id}/versions` under
the same current ENTRY+NETWORK_READ scope. Original two site GETs stay current-
effective with unchanged body semantics. Histories return latest committed first,
including scheduled configurations, so editors use the actual committed version
for If-Match. Closed query `before?` (positive version), `limit?` (default20,max50);
page `{items,nextBeforeVersion}`. Site item `{id,code,type,version,configuration,
provenance}`; configuration is SiteRevisionInput without reason. Link item
`{id,version,configuration}`; configuration is LinkInput without reason. Link GET
returns the latest committed item plus strong ETag. No private Staff/proof data.

Implemented registry wire schemas: [Carrier Network OpenAPI](../openapi/carrier-network.yaml).
The existing Admin READ context projects only the six original READ codes; its
permission-version binding still covers every current grant, including explicit
WRITE. The private SYSTEM session recognizes WRITE separately and never infers
it from those READ projections. Pending non-secret Network commands remain in
session memory by actor across SPA navigation/relogin, with explicit receipt
lookup or same-key retry. No browser storage, bearer exposure or automatic retry.

Pricing read handoff is `pricing.api.NetworkTariffAvailability.current(Request)`:
server-validated dataset/service/fromArea/toArea and server asOf; result state
AVAILABLE (requires genuine published compatible tariffVersion), NOT_PUBLISHED or
UNAVAILABLE (no tariffVersion). Missing/unavailable owner reader keeps quoteEligible
false, never an inferred tariff, fabricated price/Quote or a substitute READ grant.
This is a read contract; Pricing publication/mutations remain Nam's ownership.

- Mọi Staff/Network write: strict JSON, `Idempotency-Key` canonical nonzero UUID,
  reason1..500, current authority trước lookup/validation/replay/disclosure và
  recheck đến physical commit. Update/revoke/publish có If-Match strong `"v<n>"`.
- `CommandReceipt = {operationId,targetId,operation,committedVersion,outcome,replayed}`;
  outcome COMMITTED, không email/proof/password/refresh. Receipt lookup dùng
  authenticated same actor + same operationId; thêm GET `/admin/workforce-commands/{key}`
  cho Staff và GET `/admin/carrier-commands/{key}` cho Network, current authority
  vẫn phải hợp lệ. Chỉ retry cùng key sau unknown outcome, không tạo key mới để đoán.
- Receipt bind actor/Realm/operation/target/canonical payload hash/precondition;
  same-key exact replay không thêm effect, different payload409. Bound receipt
  được kiểm trước stale-version theo O7, nhưng không vượt current authority.
- 400 malformed/unknown/duplicate field;401 expired/revoked/wrong audience;
  403 thiếu permission;404 resource ngoài scope/không tồn tại không disclosure;
  428 thiếu If-Match;412 stale;409 conflict/reused code/open work/incompatible refs;
  429 rate limit;503 missing binding/provider/audit/dependency. Rate-limit namespaces
  và thresholds reuse existing corresponding auth/invitation policy, không tắt limiter.
- Identity: purpose/principal, account/session/refresh/proof/outbox và Staff mutation
  audit. Dispatch: site/version/link/assignments và network audit/receipt. Merchant:
  coverage/catalog snapshots. Workflow phối hợp public ports, không private import.
- Historical migrations giữ byte-for-byte. New migrations mới được thêm sau recheck
  stream: audience VARCHAR phải chứa COURIER7chars, fixed CHECKs, purpose COURIER;
  purpose-exclusive registration và family/audience binding. OPS assignment hiện hữu
  giữ IDs/FKs; Courier site assignment tách purpose, không hợp nhất Ops authority.
- New workforce list audit có Realm FK + nullable targetAccount FK riêng, không
  nhét Realm UUID vào V3 account target FK hoặc sửa workaround cho frozen D4 list.
  Empty list cũng phải audit trong cùng snapshot/transaction; audit fail không emit data.
- Không inject operator DataSource/role vào runtime. Runtime chỉ EXECUTE các SQL
  command functions mới, fixed search_path, no PUBLIC EXECUTE, kiểm current session/
  Realm/grants/target/site/version dưới lock; giữ deny cũ cho offline-only functions
  và raw DML. New functions không nhận role/actor/security context từ HTTP body.
- Lock order: Identity administration/population → account IDs sorted → sessions →
  Dispatch registry/site/assignment → owner resources → receipt/audit; mọi offline
  và runtime writer cùng locks. Command trước revoke được commit; command sau revoke
  deny kể cả receipt replay. Lỗi bất kỳ: rollback facts/audit/receipt/revocation cùng nhau.

## 6. Public ports và binding để implementation

| Phần | Reuse/bổ sung được đề xuất |
|---|---|
| Identity core | IdentitySessions, JdbcIdentitySessionStore, IdentitySessionStorage; thêm COURIER adapter, không copy engine |
| Courier admission | `identity.api.staff.CourierAdmission` có owner-issued callback Context + requireCurrent/meaningfulAction như OperationalStaffAdmission; không nhận Context qua HTTP |
| Staff administration | Public `identity.api.StaffAdministration` xác minh exact SYSTEM IAM; provision/resend/cancel/state + new workforce query/audit, giữ ordinary IAM exclusions |
| Native site reader | Dispatch public port nhận genuine CourierAdmission.Context; narrow architecture exception chỉ type/nested types này |
| Network commands | Public `dispatch.api.CarrierNetworkCommands`, genuine AdminCommandContext; declare narrow public-type architecture exception, không mở import Identity internals |
| Coverage | Merchant public `CoverageAdministration`/reader; Workflow phối hợp current Admin command context; không Dispatcher private SQL hoặc tự publish tariff |
| Scope invalidation | Dispatch site grant writer + Identity public revocation port trong một physical transaction; dùng principal purpose chọn đúng adapter |
| Web | Reuse InternalApp và CarrierSites; Staff form ở IAM workspace, Network form ở Admin Network. Không tạo portal/login mới |
| Mobile | Triết tiêu thụ NativeSession/CourierSubject/sites contract; backend và contract tests thuộc Hoàng. SDK57 API/development build phải được kiểm riêng trước app code |

Không chọn migration number khi chưa implement và kiểm stream; không tự đổi ownership
Nam/Hoàng/Triết. Exact method/DTO/OpenAPI và generated-client gate phải cập nhật cùng
implementation theo contract này, không dùng tài liệu như endpoint đã tồn tại.

## 7. Acceptance và điều kiện gỡ block

Network implementation binding uses `CarrierNetworkCommands` with genuine
`AdminCommandContext` and `AdminCommandAdmission.requireNetworkCurrent` checking
the consumer's exact physical resource. Six READ codes stay unchanged; the explicit
WRITE code is recognized separately. Registry owner functions preserve V45 offline
evidence and accept runtime facts only with matching same-transaction receipts/
audit, current actor/session/Realm and deferred complete-fact checks. Forward V56
preserves the separately integrated V53 Workforce assignment proof branch.
Orders owns `network_site_has_open_booking`; Dispatch custody owns its read/lock
predicate. Registry calls these fixed owner ports under its lock, with no private
Orders SELECT/DML or additional raw custody privileges for runtime/registry writer.
Current confirmed Personal/Business bookings and initial custody are considered
open until their genuine lifecycle supplies a closed/current-holder producer.
This source binding does not claim HTTP/UI/full M0 acceptance.

| Case | Bằng chứng bắt buộc trước DONE |
|---|---|
| M0-C01 | Admin invite Courier → actual sandbox proof → activation → native HTTPS login/refresh/me/logout; PG hash-only, family/session revoke, cookie/audience isolation |
| M0-C02 | Refresh race/replay, lost response, secure-store failure; one effect/revoke; no blind retry, no secret artifacts |
| M0-S01 | SYSTEM IAM invite Staff; activation; grant siteA; login own workspace; siteB/customer/wrong-purpose denied; revoke → next request401/403 và immutable old facts |
| M0-S02 | Escalation/self-target/pending activation/duplicate identity/expired proof/stale/grant race/transaction fault; no partial staff/grant/audit/receipt |
| M0-N01 | Explicit NETWORK_WRITE Admin creates Station/Hub/link/coverage; inactive/out-of-scope/stale/duplicate refs denied; Public finds active site và rejects uncovered route |
| M0-N02 | Reader-only Admin và Ops/Courier không ghi; old quote/booking snapshots unchanged; open-work deactivation denied; publish/rollback/replay/race atomic |
| M0-I01 | Fresh + upgrade PG migration, historical checksum, architecture/ACL negatives, full required CI, isolated Compose genuine browser/native consumer, normal merge + integrated checks |

DEV-01.a giữ DONE theo evidence hiện có; không dựng lại Compose/DB. IAM-01.a và
OPS-02.a phải đối chiếu đầy đủ foundation criteria với source/test/evidence hiện có,
không coi parent/Courier/Transfer toàn phần đã xong. M0 Native Emulator/CUR-01 của
Triết có acceptance riêng, không dùng CLI fixture để tick Mobile runtime.

Khi Owner chốt contract này: dependency **thiếu quyết định** được thay bằng công việc
implementation có thể thực thi, không chuyển thẳng DONE. IAM-01 native adapter bắt đầu
IN_PROGRESS; IAM-02 và OPS-01 vẫn chờ các producer/public ports cần thiết rồi thực hiện
trên branch riêng. README chỉ gỡ BLOCKED khi dependency tương ứng thực sự đủ; mọi
status khác chỉ cập nhật theo code/runtime/CI/merge đã quan sát.

## 8. Review receipt

Owner01/12/2026: **“Chốt M0-v1 LOCAL/TEST, triển khai tiếp”**. Bốn quyết định ở mục1
đã được chấp nhận cho LOCAL/TEST source/test. Triển khai từng task/branch và ghi
evidence thật tại README/PR; không yêu cầu chốt lại cùng quyết định.
Không cần L1/L2/L3/G7 hoặc ba chữ ký hành chính đã được Lean loại bỏ.

Migration ordering update02/12: Pricing PR77 candidate005cedd moved unpublished V51
to V55 after integrated V53. Hoang releases unused V54 and renames its unmerged
Network candidate to V56, allowing Pricing to integrate first with out-of-order=false.
No integrated V1–V53 or Nam V55 bytes change; prior V54 candidate evidence remains
historical. The new filename and fresh/upgrade inventory require affected checks.


Coverage command binding (unmerged V56 continuation): Merchant's bounded existing
`merchant_coverage_reader` owns only three new version/audit/receipt relations and
fixed functions, retaining immutable pilot catalog SELECT only. No new role,
private foreign SELECT/DML, runtime owner membership or production provider is
introduced. Dispatch exposes fixed key-usage and compatible-link reference ports;
shared Identity population then registry locks serialize cross-owner keys. A key
cannot create both registry and coverage effects. Receipt lookup remains one
current WRITE callback; a missing registry receipt is a Java404 without aborting
the physical SQL transaction before the Merchant lookup. DRAFT1/PUBLISHED2 are
append-only, canonical route/site/link FKs and effective intervals are enforced,
publish rechecks references and rejects overlap. Same-key exact replay precedes
stale checks. Deferred constraints require matching current-actor audit/receipt/
fact in the same XID. Runtime gets EXECUTE only, not raw coverage table access.
POST create201 and publish200 are in the Network OpenAPI; public/admin coverage
read models and UI remain a separate pending part of the same accepted task.


Coverage read binding: GET `/admin/network-coverage?after&limit` returns latest
committed per configuration; GET `/admin/network-coverage/{id}` provides the strong
current ETag. Both require current ENTRY+NETWORK_READ before input/disclosure.
Public GET stations/coverage uses only current effective PUBLISHED configurations,
active compatible topology and fixed Dispatch owner redaction. No Staff/grant,
reason, audit or receipt fields leave public ports. One enforced read-only RR
physical transaction supplies PostgreSQL `transaction_timestamp()` to the tariff
reader, rather than accepting asOf from HTTP.

The read shape has [Nam's bounded ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/77#issuecomment-7337089358).
The separate unmerged Network candidate supplies `NetworkCoverageComposition`:
exact `PilotCoverage.publicCatalog()` dataset/service/route matching, then the
existing genuine `PublicPilotEstimates` owner reader via a fail-closed additive
`rules(Instant capturedAt)` overload. The existing no-arg method/calculation and all
Pricing mutations remain unchanged. The Pricing owner still reads effective
published `pilot_tariff_version` facts; no fabricated parcels, Quote or zero price.
New/unmapped dataset, absent/unavailable reader or unsupported timestamp remains
UNAVAILABLE; public HTTP returns503 SOURCE_UNAVAILABLE without a normal decision.
NOT_COVERED returns available=false/quoteEligible=false; a known published network
with confirmed NOT_PUBLISHED tariff may retain available=true/quoteEligible=false.
AVAILABLE requires genuine compatible tariff facts. Current candidate runtime
proves the approved existing pilot master; Pricing V55 combined/current publication
cutover checks remain required after PR77 integration. No broad/new-dataset or full
M0 readiness is inferred from the interface-shape ACK or this scoped reader proof.

Per [Nam's merge-order coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/77#issuecomment-7337014508),
the hold applied while PR77 ran exact-head CI. Nam released it after normal merge
`b6adfa0` ([receipt](https://github.com/phamquoainam/logistics-capstone-project/pull/77#issuecomment-7338074617)).
Network source is now merged with that develop revision on its feature branch only;
its own full required checks and normal integration remain necessary. No PR77 source/HEAD
or old data is changed.


Combined V55/V56 read-adapter proof02/12: genuine R28 create/publish, actual effective
time cutover, physical PG read-only snapshot and compatible canonical dataset/route
return exact old/new published versions; unmapped dataset stays UNAVAILABLE, no
Quote is created. Current HTTPS acceptance1/1 + genuine browser3/3 and owner read-only
Coverage persistence PASS in private cohort13cd7fc8f0cd4ea0a87df49b163526ac. No broad
new-dataset compatibility, production activation or full M0 acceptance is inferred.


Final local producer check02/12: corrected HTTPS acceptance7129078990d04368a6d554372ae324e7
PASS1/1 with genuine browser3/3 and real R28 publication cutover; core/open-work487c83ef
PASS after exact coordinate validation at the public Java producer. Enabled owned
portable Compose demonstrates actual invitation/activation, READ/WRITE/public flows,
53 migrations and unchanged owner read-only checksum/receipt/audit/ACL comparison
following restart. Nginx emits each fixed no-store/nosniff/no-referrer header once.
Bootstrap/onboarding/delivery are disabled after activation. These remain LOCAL/TEST
and feature-branch results pending exact-head CI, normal merge, postmerge and consumer
handoff; no full M0 completion is inferred.


OPS-02.b additive initial-intake read: [contract](station-intake-history.md) and
[closed OpenAPI](../openapi/operations-intake-history.yaml). This is a scoped
current-actor receipt consumer; full parent custody transitions remain separate.

<a id="worker-customer-recipient-eligibility"></a>
## Worker Customer eligibility — compatible M3 producer

Scope: Hoang Identity support requested by Nam at
[PR106/7388805457](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388805457).
This adds a bounded internal read composition, **no new authority**: no migration,
DB grant/role/login/membership, IAM permission/purpose, human session/context,
recipient authorization, HTTP endpoint, worker activation or Production rollout.
The existing M0-v1 acceptance/status stays intact.

`identity.api.customer.CustomerRecipientEligibility.read(References,List<UUID>,Function<View,T>)`
requires1..100 distinct nonzero exact referenced account UUIDs, returning input-order
`Subject(accountId,eligible,securityVersion)` only. Names/contact/roles/session/Org
facts are not returned; diagnostic strings are redacted. Missing subjects return
false/version0; active verified current Customer bindings stay eligible even with
zero Customer sessions. Unknown/unreferenced identifiers cannot be discovered via
`View.eligibleAccount`, which rechecks the live issued view.

`References.requireCurrent(resource)` and `requireReferenced(accountId)` must be
backed by the actual owning retained source -> Orders Shipment/owner binding and,
for Business, read-only initial-Owner reference. No constructed/no-op proof or
caller role/actor label is production authority. Discover only those exact IDs;
then invoke Identity before Merchant's current membership/facility/read check.
Use the live `View.requireCurrent(resource)`/`eligibleAccount(id)` from inside the
callback for Merchant `ShipmentNoticeRecipients.Access`; an escaped list/Subject
is metadata, never a retained admission or recipient capability.

`JdbcCustomerRecipientEligibility` reuses the existing Identity population lock,
then sorted exact account row locks and the same canonical eligibility predicate
as native `JdbcIdentitySessionStore.eligibleRealm(CUSTOMER)`. Batch reads use the
account/identifier indexes, not global enumeration or one query per recipient.
It requires the existing caller-owned writable READ_COMMITTED transaction with
active synchronization and the same bound holder AND physical Connection. It
opens no transaction/connection and never nests the native session store's
transaction. Thread/lifetime/resource/source proofs are rechecked; Identity's own
locked status/eligibility/version snapshot is rechecked before the real commit,
without calling expired source callbacks. A current-source/eligibility change
fails the entire read/transaction, never a successful empty response.

The bean uses existing sandbox-isolated ProductionCustomerConfiguration only;
there is no notification sender/scheduler/inbox activation. Consumers still own
current Personal Shipment authority or Business genuine initial-Owner/facility
read eligibility, stable source replay and atomic notice dedup/checkpoint.

Verification:5 boundary unit+24architecture cases PASS; final five PostgreSQL
cases PASS/source unchanged/0skips in private
`transfer-focused-5645ad389efb4f18a4b6729242eb2550`: real enrollment/verification,
zero Customer sessions, exact references/input order/missing subjects, physical/
foreign/thread/escaped/source proof denial, late precommit eligibility mutation
rollback, and three native admission regressions. Actual reader/writer PIDs prove
canonical Customer recovery waits for the worker's population/account locks;
after its real commit the next read is active/eligible at securityVersion2.
Admin disable outside the fixture's scope remains ACCOUNT_NOT_ACCESSIBLE; no
privilege was expanded to make the test pass. Earlier observation/fixture failures
are preserved. Recovery/enrollment proof/admission inputs remain isolated component
fixtures, not real SMTP/Shipment recipient/positive notification runtime acceptance.

Required reviewed inventory is H2=982+17allowed skips, PostgreSQL=1635+5allowed
skips/IdentityGrant536 on actual develop3f plus this contribution. These are
expectations, not full CI PASS. The same three container owners/lifecycle, original
cases, status/skip/privacy guards and frozen migrations remain. Full exact-head CI,
normal integration, real owning-source/worker composition and runtime/postmerge
acceptance remain required; this contribution does not complete CUS-05.f or M3/M4.


## Courier credential origin isolation - P0 remediation

Persisted refresh credentials use an origin-scoped SecureStore v2 key and a closed
{version:2,origin,audience:COURIER,refreshToken} envelope. The configured root HTTPS
origin is canonicalized once (host/default port); credentials, query, fragment and
path prefixes are rejected. The Native client exposes its fixed origin; App binds
the OS store to that same trusted configuration and remounts its full private
session subtree on endpoint change. A bound client refuses mismatched or unbound
storage before any credential read/network request. Unbound OS stores cannot read
or write refresh material. Unknown legacy/global or malformed/mismatched values
are never forwarded, guessed, migrated or erased. Other origins' valid credentials
and all release/linehaul/POD journals/photos remain independent.

Per-origin OS operations serialize across store instances. Session lifecycle epochs
invalidate late restore/refresh/login/logout/context results; App retires the old
manager without deleting the old origin's credentials. A stale failure cannot clear
newer credentials, and an old refresh cannot resurrect a logged-out session.
Same-origin refresh rotation, single-flight refresh and logout remain mandatory;
access tokens stay memory-only and storage unavailability has no plaintext fallback.
The existing private in-memory API/store adapter pair remains caller-owned; actual
Native HTTPS clients always expose origin metadata and require matching storage.

Nine additive actual-client/manager/SecureStore-adapter component cases cover
same-origin restore/rotation/logout, cross-origin0requests, legacy/malformed scope,
normalization, in-flight restore/dispose, refresh/logout, old restore/new login,
in-flight logout/new origin and App endpoint replacement. Synthetic vault/fetch
only; not real tokens, network, device acceptance or an Identity/IAM/API change.
New shared helper: app/frontend/mobile/src/platform/api/courierOrigin.ts.


<a id="native-identity-m0-hooks"></a>
## Focused M0 Native Identity hooks — SOURCE/TEST, 09/12/2026

[Triết's smallest input request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7538614423)
is implemented in the existing synchronous, owner-thread
[Trip test Host](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/LinehaulIncidentNativeHttpsHost.java).
The [test-only control](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/CourierNativeIdentityControl.java)
uses the SAME existing fixture Customer, Driver, finite grants and genuine IAM
engine. It adds no Main provider/endpoint, DB function/privilege, account,
policy, regrant or named-target activation. Handling-r2 is independent.

| Owner-thread Host call | Exact output / permitted effect |
|---|---|
| `customerControl()` | Existing verified Customer account ID and its existing transient credential, for private owner-bound payload only. Customer is checked ACTIVE/verified without a Staff principal in the SAME database. Credential `toString()` is redacted; the password is registered in private credential-audit inputs. No enrollment or extra comparator account is created by this hook. |
| `identitySnapshot()` | Read-only, consistent PG snapshot of the exact Driver account/version/security/state, Staff purpose/state/environment, credential-presence/verification booleans, exact grant/site IDs/state/version/original dates, COURIER session IDs/security/deadlines/revocation, refresh IDs/session/deadline/revocation and the selected grant's actual revoke command key. It exposes no token/hash, email, database handle or command capability. Bounded overflow is unavailable, never truncated into an apparently complete result. |
| `revokeAdmission()` | Exactly one existing `REVOKE_SITE` Workforce command for the original origin `LINEHAUL_INCIDENT_REPORT` grant, using the existing owning Root admission. It requires an actual open current Native session. The post-command snapshot verifies only this grant became REVOKED/version+1, all grant IDs/original expiries stayed exact, account/security versions advanced once, all old Native sessions/refreshes were revoked, and the genuine receipt key matches. Repeated calls return the same immutable result; no regrant/renewal or caller-selected account/action is accepted. |

All three calls require the original owner thread and original fixed deadline;
the Host additionally requires its actual prepared descriptor/process to remain
current. Foreign-thread, closed, expired, absent-source or wrong-principal access
fails closed. Closing the Host/control drops its private callbacks and references.
The existing parent fixture cleans every remaining original grant; it verifies
an already-revoked selected grant instead of issuing a second revoke. Existing
same-record report/Ops/PG checks remain mandatory.

Consumer sequence: use the Customer input for actual App N02/UI01; record Driver
snapshots immediately around actual installed login/logout for U01/D01; first open
the protected task, then invoke `revokeAdmission()` on the owner thread for N01,
and observe the NEXT real App request denial plus private-context clearing.
Persist actual IDs and before/after device/API/PG observations privately. These
inputs and component tests do not prove device criteria by themselves. N03 and
pending/original-key/unknown404 recovery remain independently executable.

The narrow SDK build adds this control to the ordered length-prefixed compiled
helper aggregate (12 owning classes). Bind the actual consumed source, actual
JAR/helper/certificate/APK tuple for any later authorized run; never relabel the
4347/6b/11-class aggregate or an old APK. This source handoff starts no certificate,
APK activation, Native/shared window, cap increase or named-target migration.
Actual focused results/current source and remaining CI/device/merge evidence are
published in the [existing M0 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7530625253).


Focused component qualification: **11 PASS / 0 skip**, including eight existing
SDK descriptor/TLS/lifetime cases, two new control boundary cases and the SAME
existing genuine Customer/Booking/Intake/Seal/Planning → Driver login/report →
existing IAM revoke → exact grant/session read-back case (245.675s). Original
expiry, all other grant records and original report/physical business invariants
are retained. Exact five-stage lifecycle, actual owned PG/Ryuk/volume/run-label
absence and the canonical credential audit passed. The existing generated-DB and
JWT/refresh registries stay strict; the old Customer credential uses the separate
closed `native-customer-control-secrets.json` private audit input. Exact mandatory
catalog adds only these three new Java identities; all old identities/skips stay.
These are scoped source/component results, not installed-device or full hosted
CI/merge/postmerge PASS. Current guard-run disposition and exact source remain in
the existing handoff linked above.

<a id="native-auth-only-m0-runner"></a>
## Independent auth-only M0 runner — SOURCE/TEST, 09/12/2026

[Triet's concrete request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7541090428)
needs the three existing Identity controls without an upstream Booking/Intake/Seal
browser prerequisite. This test-only increment reuses those controls unchanged;
it does not remove full business/Native CUR-06 acceptance or infer that the
reported Operations receipt timeout is a product defect.

Entrypoint:
`com.elogistic.backend.identity.internal.infrastructure.CourierNativeAuthOnlyHttpsRuntime`
from **the exact owning `app/backend` working directory**, after Java21 compilation
and Main packaging. Required properties remain `task.c.enabled=true`,
`demo.test.database=postgres`, `test.pod.full-application=true` and the actual
`test.pod.full-application-jar`. Task-C private directory/execution ID, pinned
PG18/Ryuk isolation, opt-in and canonical privacy/cleanup policy are unchanged.
`verify` runs actual HTTPS/JWT/profile/logout/revoke/refresh Source/Test checks;
an owning test consumer class is the alternate sole argument.

External consumer implements package-local
`CourierNativeAuthOnlyHttpsHost.Consumer.accept(CourierNativeAuthOnlyHttpsHost host)`.
It additionally requires `test.pod.native-host-prepared` from the existing PREPARED
TLS/source/compiled-helper/JAR descriptor **before** any cohort creation/APK build.
Bind the actual fresh APK to that exact tuple. There is no dummy or nullable Trip
context, fake task, report ID, transport action or report prerequisite. The Host
exposes `origin()`, `publicDescriptor()`, `publicCertificate()`, `tls()`, transient
redacted `credentials()` and the SAME `customerControl()`, `identitySnapshot()`,
`revokeAdmission()` controls. It never exposes a DataSource, owner role or generic
IAM command. All calls require the original owner thread, actual live Main process,
original finite deadline and current descriptor. Closure retires secrets/controls
and the one-shot preparation; it cannot renew or reopen the original lease.

The isolated fixture uses existing Root/Admin onboarding, public verified Customer
enrollment, existing genuine Network Site commands and SYSTEM Workforce invitation
plus actual SMTP proof activation. It supplies only the original six finite
Source/Test prerequisites: SITE_READ, LINEHAUL_TRIP_READ and LINEHAUL_INCIDENT_REPORT
at two actual Sites, one original 900-second expiry. There are no additional named
principals, shared-target scopes/windows, grants, API/schema/SQL/Runtime privileges
or trust authority. The disposable cohort's ephemeral fixture identities are new
owned test inputs, never installed onto named19443/5743. Preparation/build precedes
the fixed grant clock; there is no automatic renewal.

For CUR-01-U01, the optional SOURCE/TEST switch
`-Dtest.courier.auth-only-browser-invite=true` replaces only the invitation step.
Build the current Web customer bundle and prepare the APK, helper and JAR together
from the same checkout. Use the existing backend working directory and private
test directory. The existing loopback Workforce browser host signs the fixture
Root in through the Admin UI and invites one Courier. The test activates that
invitation over HTTPS using the local SMTP proof. PostgreSQL must show the
same active, verified account ID and zero Site grants before the browser host
closes. The ordinary six grants and the original clock then apply to that ID.
The Courier-only JAR still has no Workforce UI. Compare the invitation ID in the
private browser result with the native identity snapshot and the app Profile.
The default remains the direct Workforce command. An explicit browser run never
falls back to a second invitation. HTTP verification alone cannot establish
installed Android acceptance.

The actual protected `/api/v1/courier-auth/me` read is sufficient to observe
next-request invalidation after the existing selected REPORT grant revoke.
No Booking, Quote, Parcel, obligation, custody movement, Manifest, Trip or incident
report is created: owning private read-back verifies all nine commercial/physical
tables remain empty before/after the callback and cleanup. Business gates are OFF.
The existing Customer input is checked before use; a Customer cannot gain Courier
admission. Existing full incident/report SDK acceptance remains independent.

Cleanup walks **all** original grants even if a consumer fails. An already-revoked
selected grant is checked against exact original account/Site/action/dates,
version+1 and its actual original Workforce revoke receipt; it is not revoked
twice. Remaining grants use the existing genuine IAM engine. Zero ACTIVE Driver
grants and zero unrevoked COURIER sessions/refreshes plus empty business facts are
verified before releasing the owned DB. Canonical five-stage and actual PG/Ryuk/
volume/run-label absence plus credential audit remain required qualification.

Current exact source/evidence and readiness are published in the
[existing M0 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7530625253).
Scoped runner/API/component evidence is not installed Native U01/D01/N01/N02/N03,
fullM0, hosted CI, protected merge or postmerge PASS. Historical a98 hooks/6b Native
success and failed CLOSED preparations retain their original source/binding.


<a id="support-own-receipt-admission-20261209"></a>
### Existing SUPPORT own-command receipt transport

Nam request/contract b88d00d6978f620794d728d93ac9bfbce3831df0 extends the already
accepted scoped receipt recovery transport. Identity adds only the existing
SUPPORT chain matcher `/api/v1/support-operations/receipts/*/*` and closed GET
`/receipts/(ASSIGN|TRANSITION)/[0-9a-f-]{36}`. No method, operation, purpose,
issuer, session, grant, role, schema, DB ACL, target or activation authority is added.
Defaults remain disabled and the same current Staff SUPPORT admission runs before
any handler. Unsupported methods/operations stay denied; Customer/other-purpose
credentials do not fall back into Staff admission.

Nam owns the original-actor-only Orders receipt reader, HTTP key/query validation,
client/UI and genuine business consumer acceptance. ASSIGN still needs current
SUPPORT_TRIAGE; TRANSITION needs current SUPPORT_HANDLE and the exact current
assignment. Immutable own receipt metadata never grants current Ticket visibility
or proves assignment currentness. See the [accepted transport clarification](https://github.com/phamquoainam/logistics-capstone-project/blob/b88d00d6978f620794d728d93ac9bfbce3831df0/docs/implementation/personal-support-ticket-contract.proposed.md#staff-receipt-transport-correction--sup-01-2026-12-09)
in Nam's b88 source; it is an owning dependency reference, not a new decision gate.

Verification: unchanged Main reproduced the missing-path regression RED; corrected
source passes 61 guard/configuration/security/Architecture cases, 0skip, including
an actual Spring FilterChainProxy built from ProductionStaffWebConfiguration that
routes both receipt paths to the existing default-off SUPPORT guard before any
handler. The closed GET allowlist rejects other operations/methods and malformed
paths. No full Orders receipt, installed Native, shared-target or FullDoD claim;
Nam's current filter-chain PG/consumer verification and final required CI/legal
merge/postmerge remain independently required. All named windows stay CLOSED.
