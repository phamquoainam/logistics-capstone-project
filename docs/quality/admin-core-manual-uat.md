# Checklist manual UAT Admin 6–9

2026-11-28. **OWNER_ACCEPTANCE_PENDING / ASSISTED_BROWSER_CHECKPOINT_RECORDED**.
Prepared target: [owned manual sandbox](../runbooks/admin-manual-uat.md).
Không lấy kết quả automated test thay chữ ký/kết quả thử của người dùng.
Hồ sơ bàn giao hiện hành: [lõi không S3](../implementation/admin-core-non-s3-handoff.md).
Trạng thái hồ sơ READY_FOR_OWNER_REVIEW; full manual/Spec/portal acceptance chưa chốt.

Checkpoint29/11: [bộ kiểm chứng không cần S3](../implementation/admin-non-s3-verification.evidence.md)
đã PASS trên hai fixture riêng, gồm API sai quyền, logout401, storage và390px.
Đây là evidence source/test bổ sung; trạng thái từng ca manual phía dưới tiếp tục
ghi đúng những nhánh đã quan sát trên sandbox người dùng. Merchant/S3 được Owner
để làm sau. Không cần lặp lại các ảnh audit đã cung cấp chỉ để chứng minh fixture.

Nguồn: North Star mục1–3/5–9; Admin Full DOCX ADM-12/13/14/16/17 và các ranh giới
ADM-15/23 chưa có source; approved D4/D7/D8/D9 contracts/ADR. D4B list-audit vẫn
tạm dừng. Các nhóm chưa có canonical source không được tính PASS vì UI disabled.

Ghi thời điểm, source/image ID, actor/context, case ID, expected/actual và PASS/
FAIL/BLOCKED. Chỉ dùng tài khoản/dữ liệu synthetic đúng target. Khi báo lỗi ghi
requestId hoặc screenshot đã che dữ liệu; không đưa password/token/proof vào đây.

| ID | Actor và thao tác | Kết quả cần quan sát | Trạng thái |
|---|---|---|---|
| UAT-01 | Root nhận thư và đặt mật khẩu; operator activate; login | Realm/account đúng state, không login trước xác minh, không default password | PARTIAL_SERVER_ACTIVE_ROOT_LOGIN_SCREENSHOT_OBSERVED |
| UAT-02 | IAM Root cấp ordinary account tại mục6 | Một account chờ kích hoạt, mail đúng recipient, không tự có quyền Admin | PARTIAL_PROVISION_DETAIL_RECIPIENT_LOGIN_OBSERVED |
| UAT-03 | Root mở trạng thái lời mời mục7 | Đúng ordinary target; provider-accepted không bị gọi là delivered | PASS_OWNER_SCREENSHOT_DELIVERY_PROJECTION |
| UAT-04 | Ordinary recipient nhận thư và kích hoạt | Fragment bị scrub; mật khẩu do người nhận chọn; Root không tự verify hộ | PARTIAL_OWNER_ACTIVATION_REPORTED_LOGIN_OBSERVED |
| UAT-05 | Root đi tới own IAM audit mục8 | Chỉ thao tác của chính reader trên target được phép; filter/page giữ nguyên | PARTIAL_PROVISION_AUDIT_POSITIVE_EMPTY_FILTERS_OBSERVED_ISOLATION_PENDING |
| UAT-06 | Staff nhận thư/login; Root tra cứu UUID Staff | Chi tiết đúng context, email masked; Staff không vào API Admin; không mở list đang paused | PARTIAL_STAFF_LOOKUP_LOGIN_UI_ADMIN_BOUNDARY_OBSERVED_API_PENDING |
| UAT-07 | Root xem own security history mục9 | Chỉ sự kiện SYSTEM của mình; không actor override hoặc activity của Staff/Customer | PARTIAL_ROOT_LOGIN_FILTER_OBSERVED_ISOLATION_PENDING |
| UAT-08 | Root/ordinary account mở Profile và logout | Role/scope đúng nguồn; không tự đổi quyền; phiên logout mất hiệu lực, không lưu bearer ở storage | PARTIAL_ORDINARY_PROFILE_OBSERVED_LOGOUT_OWNER_REPORTED_STORAGE_PENDING |
| UAT-09 | Dedicated Technical Admin nhận invitation/login | Actor riêng; không union IAM/Staff/Merchant; IAM Root không được đọc D8 | PARTIAL_TECHNICAL_LOGIN_ROOT_UI_DENIAL_OBSERVED_API_PENDING |
| UAT-10 | Technical đọc cấu hình/filter/refresh→health→Profile/logout | Tám startup booleans, snapshot giữ nguyên, health đúng nguồn, logout thu hồi phiên | PASS_D8_HEALTH_PROFILE_LOGOUT_OBSERVED |
| UAT-11 | Dedicated Merchant reviewer nhận phân công→Notifications→hồ sơ | Source event/current revision đúng người, source detail kiểm tra lại quyền | BLOCKED_MERCHANT_TARGET |
| UAT-12 | Reviewer review; independent decider approve/reject | Phân tách người review/decide; receipt/audit và trạng thái nguồn đúng | BLOCKED_MERCHANT_TARGET |
| UAT-13 | Merchant work→scoped audit→source→Back→Profile/logout | Không mở rộng target/scope; lịch sử/link đúng nguồn và quyền hiện hành | BLOCKED_MERCHANT_TARGET |
| UAT-14 | Màn hình390px, tab/keyboard, refresh, lỗi/mất phiên | Không tràn trang; tab/panel đúng; lỗi/late response không giữ dữ liệu cũ | PARTIAL_KEYBOARD_AND_390PX_STAFF_PROFILE_OBSERVED_OTHER_BRANCHES_PENDING |

BLOCKED_MERCHANT_TARGET: owner Merchant/Identity; thiếu target manual có applicant,
policy, current reviewer/decider assignments và application/evidence thật qua
approved workflow. Không seed raw SQL hoặc tạo bảng inbox/notification thay thế.
Không bắt buộc cung cấp AWS secrets để thử IAM/Staff/D8. Việc thử evidence/upload
Merchant cần cấu hình private-store theo contract đã được nhóm chọn. Code hiện
đã quy định bucket/region dev; quyền truy cập private evidence và scanner trên
target manual chưa được xác minh. Xem
[dependency readiness](../implementation/admin-merchant-manual-uat-readiness.md)
cho nguồn code/operator và trình tự mở target; không hỏi lại tên bucket đã có.

## Ghi nhận kết quả

- Build/source/image: sandbox `argopost-admin-uat-91602e2d6fc0`, image
  `sha256:27039abe900d4bc59e64ee4c6ab1f80f7840354c1f646c0ee0ade8dc664bdf71`.
  Kiểm tra lại ngày28/11/2026:1.040 source fingerprints khớp baseline core regression.
- Người thử/thời điểm: người dùng kích hoạt/login; agent hỗ trợ quan sát Technical
  D8 ngày28/11/2026 như checkpoint dưới. Chưa có xác nhận nghiệm thu của Owner.
- Case PASS/FAIL/BLOCKED: chỉ các nhánh PARTIAL đã ghi; Merchant vẫn BLOCKED.
- Defects và requestId: chưa có.
- Quyết định nghiệm thu: **PENDING**.

Không tick full Spec027/028, LOCAL_UAT_READY hoặc portal/platform acceptance từ
checklist còn thiếu. Sau khi người dùng thử, ghi kết quả từng case và sửa đúng defect
có evidence; chỉ rerun các gate liên quan theo North Star.

## Server checkpoint sau khi người dùng tiếp tục (2026-11-28)

- `admin-uat.ps1 info`: Root và Staff đều ACTIVE, cùng instance sandbox đã chuẩn bị.
- `admin-uat.ps1 activate`: canonical operator trả LOCAL_IAM_REALM_COMMAND_CONFIRMED;
  launcher ghi realmActivated=true sau thành công. Không đổi mật khẩu/proof của người dùng.
- Existing D8 operator đã tạo một lời mời Technical riêng; metadata REQUESTED.
  Thư cho d8-technical@example.invalid đã hiện trong hộp SMTP sandbox21025.
  Agent không mở activation URL, không đặt/nhận mật khẩu Technical.
- Chưa quan sát login Root, Staff lookup, ordinary provisioning/audit hoặc các
  thao tác manual khác. Các dòng PARTIAL là server observations, không phải PASS
  hoặc nghiệm thu thay người dùng. Cần Technical recipient tự kích hoạt rồi thử D8.

## Assisted browser checkpoint — Technical D8 (2026-11-28)

Người dùng xác nhận đã kích hoạt và đăng nhập Technical. Trong live browser tại
sandbox21443, agent quan sát LOCAL Owned D8 Technical Admin và đã thực hiện:

- Vào D8 bằng menu Nền tảng & Tích hợp → Cấu hình & Feature Flags.
- Hiển thị đủ8 startup flags, bảy identity bật và merchant.admin-governance.enabled
  tắt; LOCAL/SANDBOX, thông báo chỉ đọc và thiếu version/approval/rollout đúng nguồn.
- Owner=merchant còn1/8 dòng; tìm iam-operations còn1/8 đúng key; tìm không khớp
  còn0/8 và thông báo không có kết quả cục bộ; xóa filter trở lại8/8.
- Refresh giữ startup timestamp11:50:26 28/11/2026, server read timestamp đổi từ
 12:29:59 sang12:30:31; không có chỉnh sửa/toggle config.
- Tab từ bộ lọc đưa focus tới vùng bảng cấu hình.
- Link health mở đúng màn Tình trạng dịch vụ; Administration API Đang phản hồi,
  kiểm tra lại đổi thời điểm12:31:21→12:31:26; queues/jobs/integration vẫn thiếu nguồn.
- Menu Tài khoản & Công việc mở đúng account route. My Queue báo thiếu quyền công
  việc; Notifications báo thiếu quyền thông báo phân công cho Technical actor.
  Đây là UI boundary observations, không phải một direct API denial test mới.

Khi tiếp tục tới Profile/logout, browser handle đã mất và inventory báo không
còn local browser access cho chat. Một lần reset/recovery và native-window
fallback cũng không lấy được cửa sổ. Không có thao tác Profile/logout thành công
được quan sát, không đọc password/token, không thay khóa/admission hoặc cấp quyền.
Do đó UAT-10 vẫn PARTIAL, UAT-09 còn IAM negative branch chưa thử trong manual
session; UAT-14 chỉ có keyboard focus, không claim mobile/storage đã quan sát.
Full owner/manual acceptance tiếp tục PENDING. Bước tiếp theo: ở Technical
session, mở Profile, kiểm tra chỉ entry+Technical hiện hành rồi logout và xác
nhận trở lại login. Không dùng automated PASS để lấp phần chưa quan sát.


## Assisted Technical Profile/logout — 2026-11-28

Trên chính cửa sổ Chrome có phiên `Owned D8 Technical Admin` tại sandbox21443:

- `/admin/account?tab=profile` hiển thị context `SYSTEM · Administration Console`,
  môi trường LOCAL và đúng hai capabilities `ADMIN_DASHBOARD_READ`,
  `ADMIN_TECHNICAL_READ`. Không hiển thị email; phần này không có field email trong
  API/profile hiện hành.
- Bấm Đăng xuất chuyển về `/admin/login`. Mở lại URL Profile sau logout tiếp tục
  chuyển về `/admin/login`, xác nhận phiên UI đã bị thu hồi.
- Cùng phiên đã quan sát trước đó D8 tám cờ/filter/refresh, health và trạng thái
  thiếu telemetry. UAT-10 được ghi PASS cho phạm vi D8+health+Profile/logout trên
  sandbox LOCAL này; không suy ra toàn bộ chức năng D8 hoặc full ADM-13 accepted.
- UAT-09 vẫn PARTIAL do chưa thử nhánh từ chối API D8 khi đăng nhập IAM Root.
  UAT-14 vẫn PARTIAL: keyboard focus đã thấy, mobile390px chưa thử trong phiên này.

Không đọc hoặc nhập credential/token. Kết quả này không thay thế owner acceptance
của toàn bộ mục6–9; Merchant UAT-11–13 tiếp tục BLOCKED_MERCHANT_TARGET.

## Owner screenshot checkpoint — 2026-11-29

Owner supplied screenshot `codex-clipboard-7c31d15e-2b93-429c-9b0f-ed677958715b.png`
shows Chrome URL `/admin/platform/configuration` at sandbox21443, authenticated
`Local Docker IAM Root`, configuration heading and denied-content message. No
startup inventory is visible. This confirms the Root UI boundary only. No Network
response or direct API403 was supplied, so the API branch of UAT-09 stays pending.
Root login UI is observed; the pre-verification negative branch of UAT-01 was not
observed in this manual session. No account provision or invitation is inferred.
Next manual action: provisioning pane, then same-target invitation status/audit.

## Owner provisioning screenshot — 2026-11-29

Screenshot `codex-clipboard-c4233122-adf5-44e5-83bb-169131754c70.png` shows
`/admin/security/staff?tab=provisioning`, account `uat.iam01`, display name
`Tài khoản thử UAT 01`, masked email `u•••@example.invalid`, and server-confirmed
provisioning with current state Chờ kích hoạt. Invitation is queued; screenshot
explicitly does not confirm mail delivery. Form shows only IDENTITY_MANAGEMENT
in the SYSTEM IDENTITY scope. UAT-02 remains PARTIAL until recipient/mail and
ordinary-account authority are observed; no activation, password or login inferred.
Next: open the new account detail from IAM directory, follow Trạng thái lời mời
and record the delivery projection for the exact account UUID.

## Ordinary IAM detail and delivery — Owner screenshots2026-11-29

- Detail screenshot `codex-clipboard-dfed3f3a-9239-44b5-8a75-958dd8269473.png`
  binds `uat.iam01` to account `2465a988-d3dc-4f2f-9194-ded90230c945`, pending
  activation/unverified, version1, masked email and only IDENTITY_MANAGEMENT in
  SYSTEM Identity scope `5c5a0185-04b5-4ed1-aa60-9f416f8b2bcb`.
- Delivery screenshot `codex-clipboard-bb14dacc-ee11-4698-9c46-a84ae61bed40.png`
  shows the exact same accountId in the route. Observed at00:29:08 29/11/2026,
  invitation created00:27:54 29/11, expires00:27:54 30/11, attempts1, outcome SENT,
  finished00:27:55 29/11. UI labels provider acceptance and explicitly disclaims
  inbox delivery/open/activation. UAT-03 PASS for that manual projection scenario.
- UAT-02 remains partial pending recipient inbox observation; no proof URL or
  password was provided. UAT-04 activation and UAT-05 audit remain unobserved.

## Owner audit screenshot — 2026-11-29

Screenshot `codex-clipboard-c22bc1a6-685d-4054-844c-d1c7d7b7ec0a.png` shows
`/admin/audit/iam?accountId=2465a988-d3dc-4f2f-9194-ded90230c945`. One row:
Cấp tài khoản,00:27:54 29/11/2026, event
`25922282-aacc-4b0e-ac0f-6e24b6a27c52`. Default seven-day window and page1
are visible; previous/next controls are disabled for this one-row result. This
observes the own provisioning audit projection. No changed-filter result, foreign
actor/resource denial or multi-page transition is inferred; UAT-05 stays PARTIAL.
Next step is recipient mail/activation in a separate browser context.

## Ordinary recipient activation/login/profile — 2026-11-29

Owner reported completing activation for `uat.iam01`. Screenshot
`codex-clipboard-38cf8be8-a547-41f1-8e78-d898803be14c.png` then shows the Incognito
Chrome profile route `/admin/account?tab=profile`, account
`2465a988-d3dc-4f2f-9194-ded90230c945`, display name Tài khoản thử UAT 01,
masked email, SYSTEM/Administration Console, and only IDENTITY_MANAGEMENT at
IDENTITY scope `5c5a0185-04b5-4ed1-aa60-9f416f8b2bcb`. Thus the recipient can
log in after the reported activation and has no additional displayed Admin READ
grants. Environment is explicitly unavailable from this account API.

The agent did not read a password/proof or perform recipient verification.
Mailpit tab is visible, but mail headers/body and fragment scrubbing were not
observed. UAT-02/04 record these evidence limits; UAT-08 records Profile only,
with logout and browser storage still pending. Own security history next, then
ordinary logout/protected-route navigation, keeping Root in its separate context.

## Ordinary own security history — Owner screenshot2026-11-29

Screenshot `codex-clipboard-85431881-53ec-4ddd-8e9b-d0a9a21feb4b.png` shows
Incognito route `/admin/security?tab=events` after the ordinary Profile journey.
The default window is00:34:27 22/11 to00:34:27 29/11/2026. Page1 has two rows:
login00:31:35 and refresh00:31:42 on29/11. Previous/next controls are disabled.
UI explicitly limits the source to the current SYSTEM account and disclaims
IP/device/other-account/raw-audit data and unsupported event categories.
This observes the ordinary account history; it does not demonstrate Root history,
foreign-actor denial or a filtered result. UAT-07 remains partial accordingly.
Next: filter login, then ordinary logout and protected Profile re-entry.

## Owner completion report — ordinary filtering/logout,2026-11-29

After instructions to select login/apply and log out then revisit protected
Profile, Owner reported completing the steps. Record as OWNER_REPORTED: login
filter completion and ordinary logout/protected-route behavior; no result
screenshot, API trace or browser-storage inspection was supplied for these steps.
Prior login/profile/history screenshots remain the observed evidence. UAT-08
stays partial for storage and independent verification; UAT-07 still lacks Root
and actor-override negatives. Next independent manual branch: Root refresh of
ordinary account state, then Staff detail lookup by its provided UUID.

## Owner Staff lookup screenshot — 2026-11-29

Screenshot `codex-clipboard-26e2f3bd-0987-4b06-818e-f8b5e8a06237.png` shows
Root journey at `/admin/security/staff?tab=staff-directory`, successful lookup
of the previously supplied Staff account. Detail displays Local Docker CSKH Staff,
username `staff-696a80b9-e18d-4721-845b-a308db3ee071`, masked email, account active,
Staff principal verified, account/principal versions2/2, and readonly notice.
Unavailable employee/unit/MFA/session fields remain explicit, no global Staff
list is shown. This completes the positive lookup branch of UAT-06 only.
Recipient Staff login and Staff-to-Admin denial still need manual evidence.
The prior request to refresh ordinary IAM state was not shown in this screenshot.

## Staff authenticated context and Admin UI boundary —2026-11-29

Owner screenshot `codex-clipboard-38507c07-297c-47fb-9b6b-b17ace299d44.png`
shows `/admin/login` after instructed Staff-to-Admin navigation in Incognito.
Subsequent screenshot `codex-clipboard-a05a9d13-59a0-4e3f-ad9e-40ab7365c163.png`
shows the same Incognito journey at `/staff/cases`, authenticated
Local Docker CSKH Staff, LOCAL, with the support context and logout-CSKH action.
Thus Staff can authenticate while Admin still requests separate authentication.
No organization ID/binding, queue contents, Support grant or direct Admin API
response is evidenced. No new binding/grant should be created just to fill this
form. Combined with Root detail lookup this closes the positive lookup/login and
UI-separation branches of UAT-06; direct API denial remains pending.
Staff logout is the next manual cleanup; Root context remains separate.

## Staff logout and manual checkpoint —2026-11-29

After instructions to click Staff logout and reopen `/staff/cases`, Owner supplied
screenshot `codex-clipboard-34c7df86-2386-4389-a39a-6be3554e7713.png`: Incognito
Chrome at `/staff/login`, blank email/password fields, login-CSKH form. This
observes the terminal login screen in that reported logout journey; no direct
revoked-session API probe is inferred.

The assisted/Owner manual round now has evidence for ordinary provision/detail,
SENT invitation projection, one own PROVISION audit event, reported recipient
activation with subsequent authenticated Profile, own login/refresh history,
reported ordinary filter/logout, Root Staff lookup, authenticated Staff context,
Admin UI separation and Staff return to login. Technical D8/health/Profile/logout
was recorded separately. These observations do not accept the full Spec or menu.

Remaining evidence: direct API negatives/revocation and storage, mobile390px,
Root own-history/filter branches, ordinary post-activation state refresh, mail
headers/fragment scrubbing and broader filter/resource isolation cases as noted
per row. Merchant UAT-11–13 still requires a correctly bound target, dedicated
actors/policy, private-evidence access and scanner integration. Staff list/audit
remains paused. No defect is demonstrated by the supplied Staff login screenshot.

## Assisted mobile and Root observations —2026-11-29

Actual Chrome UI emulation was set to390px width. Initially844px height; changing
preview zoom to50% made Chrome show390x708. Screenshots visually showed Staff
lookup/detail in one column, wrapping navigation and long synthetic username,
masked email and readonly details. Mobile menu opened on a backdrop and closed;
Root own Profile also rendered at390px. This was visual observation, not a
measured scrollWidth assertion, physical-device check or full mobile scenario.
Device emulation and DevTools were turned off afterwards.

Desktop Root directory then showed `uat.iam01`, active and email verified. Root
own-history showed14 rows:12 refresh and2 login, separate from the earlier
ordinary two-event history. Login option was selected, but Apply/result was not
verified: native geometry failed, and a later screenshot unexpectedly captured
the Codex window rather than the selected Chrome target. No input was performed
on that unexpected surface; browser work stopped. This is a tool limitation, not
a demonstrated application filter defect. UAT-07/14 remain partial as labeled.

Merchant target preparation is recorded in
`docs/implementation/admin-merchant-uat-target.plan.json`; unresolved values and
AWS/target execution are explicit. No manual Merchant or direct API PASS added.

## Root security filter and Owner audit filter —2026-11-29

Assisted Chrome run before the latest screenshot: Root own-history contained15
rows. Choosing Đăng nhập and actually applying the filter returned only two
Đăng nhập rows. No foreign-actor or API override denial was exercised.

Owner screenshot `codex-clipboard-dcf42ffa-72e2-4653-9779-c19064047040.png`
shows exact ordinary account `2465a988-d3dc-4f2f-9194-ded90230c945` in audit URL,
Cấp tài khoản selected, default seven-day window ending00:51:27 29/11/2026,
and one matching event25922282-aacc-4b0e-ac0f-6e24b6a27c52 at00:27:54.
Page1 has disabled previous/next controls. UAT-05 records selected positive
filter evidence; empty-result filtering and resource/actor isolation remain open.
No write, resend or duplicate account is inferred from this read screen.

Current Owner direction defers AWS/S3-dependent work. UAT-11–13 remains outside
the current verification batch; no filesystem substitution or target activation
is authorized by this scope reduction.

## Owner empty audit filter screenshot —2026-11-29

Screenshot `codex-clipboard-3fe98049-e8c7-42c9-b07f-4c6c4f19cded.png` shows
the same ordinary accountId in the audit route, Gửi lại lời mời selected, and
explicit no-own-operations text in the seven-day interval. The earlier PROVISION
row is absent and page1 previous/next controls are disabled. Together with the
positive PROVISION screenshot, this verifies manual positive/empty filter display
and stale-row clearing for this account. No resend command was performed.
Resource/actor isolation and multi-page behavior were not exercised in this
manual case, so UAT-05 retains its bounded partial status.
