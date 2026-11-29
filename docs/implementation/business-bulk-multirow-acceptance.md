# A-S7-01 — genuine multi-row Business acceptance

T1_CARRY_OVER thực thi ngày30/11/2026. Phạm vi: test-only trên importer/Booking
đã được approved, không thêm engine, endpoint, schema, permission hoặc policy.

## Source ownership và phạm vi

CODE_WRITER: Nam V1-A theo chỉ thị T1_CARRY_OVER và quyền L0 cho Business
Import/Orders/Finance acceptance trong assignment V1-A. Reviewer độc lập vẫn là
gate trước merge; không ghi nhận approval/ACK thay Hoàng hoặc Triết.

Sau PR56 mergea9b3852: không còn competing PR; method
`customerEntryBrowserUsesActualHttpsPostgresAndSmtp` và frontend Customer Entry
test không bị PR56 sửa. Không tìm thấy active path lock được ghi nhận cho bounded
Business test này. Blocker lịch sử do overlap PR56 không được giữ như trạng thái
hiện tại. Merge PR56 không được coi là blanket L2/security approval.

Scope assessment L0: sửa Business browser flow và postconditions Orders/Finance
thuộc V1-A. Identity setup/security, Dispatch custody, Support/Claims assertions
giữ nguyên; tất cả method khác trong shared Java class không đổi. Không sửa
shared contract/production private Identity hoặc runtime bootstrap. Mọi mở rộng
ra L2/protected boundary vẫn cần affected-owner agreement riêng.

Dependency baseline: `b6c9d086a71847d5e39e44051a3619e415f15c8c`, PR55 còn review
trước integration. Branch test riêng; không thêm source vào PR55 hay docs PR54.

## Actual acceptance path

- CSV3rows: source CSV-1 và CSV-3 hợp lệ, CSV-2 chứa formula-invalid sender.
  Giữ real Worker export/reimport XLSX; server Preview totals3/2/1/0/0.
- Chọn đúng2valid rows, explicit commit2Draft; unknown response được tạo bằng
  `route.fetch()` thực thi request thật rồi abort response, không fulfill API giả.
  Receipt/reload chứng minh totals3/0/1/2/0, một Preview và một commit write.
- Mỗi Draft đi qua real UI Quote, lost-response receipt, explicit Booking,
  booking receipt, UNPAID và PDF. Tổng quote/book writes2/2, Shipment codes khác.
- Sai Organization bị404 qua actual authenticated read; token chỉ dùng trong
  memory, không ghi ra evidence. Reload không gửi thêm writes.
- Java đọc persisted import rows1/3, source reference, immutable input reference,
  Organization-owned confirmed/not-accepted Shipment và cước25000 mỗi Booking.
  Mỗi PDF phải có1page, UNPAID/LOCAL TEST marker; decode Code128 phải đúng exact
  persisted Parcel UUID của row tương ứng. Invalid row không có Draft.
- Existing tenant/revocation/duplicate/replay/concurrency/late-rollback tests được
  chạy cùng targeted regression. Không tạo Carrier custody hoặc PAID fact.

## Derived fixture expectations

| Counter | Before | After | Causal delta |
|---|---:|---:|---|
| Preparation audit |9|11| CREATE + BOOK cho thêm một valid Draft |
| Preparation receipt |7|8| Một CREATE; Preview/commit vẫn một batch |
| Imported Drafts |1|2| Chỉ valid rows1/3; invalid row2 không có preparation_id |
| Not-accepted Shipments |3|4| Một explicit Business Booking mới |
| Parcels |5|6| Một Parcel của row3, không thêm custody |
| Consumed quotes |3|4| Một Quote mới được consume |
| Business UNPAID25000 obligations |1|2| Một nghĩa vụ canonical của Booking row3 |
| Organization booking receipts |2|3| Một Booking receipt mới, replay không nhân đôi |
| Related Shipment options |2|3| Placeholder + hai imported Shipments ở thời điểm tạo internal work |

Giữ first-row assignment/report/export/privacy assertions. Khi chỉ row1 đã Book,
internal report có1Draft còn lại; khi chọn internal-work source có hai Bookings.
Đây là thay đổi dataset có chủ đích, không nới expected business behavior.

## Verification

```powershell
# app/frontend/web:
npm.cmd run typecheck
npx.cmd --no-install eslint runtime-tests/customer-entry.spec.ts --max-warnings 0
# repository/worktree:
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp+businessImportPreviewChunksReplayAndSourceConflictsPersistRealOutcomes+businessImportParserIsolationRevocationAndFaultsCannotCreateUnconfirmedData' -Offline
```

Typecheck/focused ESLint PASS. Original timeout settings, Case inventory and
security assertions giữ nguyên. Sau mỗi TS correction chỉ rerun Customer Entry;
hai backend negative/replay/rollback regressions đã PASS được reuse vì source
của chúng không đổi.

Final normal run `212cc779f36a42758d4e346570e65f59`: Customer Entry **1/1 PASS**,
Maven0, no fail/error/skip, sourceUnchanged=true; all **19/19 browser cases PASS**.
Hai PDF row1/3 được giữ privately và Java exact Parcel/Code128 assertions PASS,
cùng tất cả original Identity/Dispatch/Support postconditions. Modified-source
list SHA256 `52e2dc2a53d1a37c7d0771fc11dda835be669e8fa8eaecc1569a404d0139d679`
binds hai source files chưa commit, không phải hash toàn repository.

Backend replay/isolation/revocation/late-rollback cases **2/2 PASS** trong
run13141a20f78c403abbf64c05e917a6f0; method definitions và production source của
chúng không đổi ở final revision. Đây là ba distinct targeted tests có final
PASS evidence qua các lượt phù hợp, không gọi lượt đầu3/3 PASS.

Failure history được giữ: run13141a20f78c403abbf64c05e917a6f0 có2backend PASS,
browser vượt25s khi thêm duplicate report navigation; đã bỏ phần điều hướng mới
bị lặp, không tăng timeout. Runfb5e9812af7c4963a362915310f2b567 qua Business và
Organization Support, rồi chỉ ra related-Shipment selector expected2/actual3;
đã cập nhật đúng placeholder+2Shipments theo dataset mới.

G5 integration và G7 independent review còn là gates. Local genuine PASS không
thay required exact-head CI, không đóng S7 Finance/Claims hoặc S8 four journeys.

## Controlled resource comparison

Run `d79490a4e9764d76a678c84a63eb78db` giữ nguyên final source52e2dc2a và giới hạn
JVM/browser process tree2CPU. Business multi-row case và hai PDF hoàn tất, nhưng
entire Customer Entry1/1JUnit FAIL do existing Merchant Facilities case timeout25s
tại HANDOVER:9browser PASS,1timedOut,9skipped. Không gọi resource run này PASS.

Đúng một baseline comparison được chạy trong detached worktree tại **exact
b6c9d08**, cùng2CPU, dependency/assets và directory depth tương đương:
run `33b4fd65d8044534807b4d0d132ba6e2` cũng FAIL tại **cùng Merchant Facilities,
HANDOVER,25s**,9PASS/1timedOut/9skipped. Source unchanged=true; baseline không có
multi-row patch. Legacy facility test body cũng byte-identical trong hai trees.

Observation: failure tái hiện không cần patch, thuộc existing Windows2CPU resource
limit/environment dependency; không kết luận flaky hoặc product defect. Deeper
performance cause chưa được định lượng. Không sửa case khác, bỏ assertions hoặc
tăng timeout để tạo PASS. Normal genuine evidence vẫn hợp lệ; full required CI
trên new change-set vẫn cần chạy sau legal baseline integration.

Publication plan: draft stacked PR với base PR55 branch để diff chỉ gồm bounded
test/docs change-set, không trộn isolation patch vào review mới hoặc docs PR54.
Không merge vào PR55. Sau PR55 legal merge, retarget develop, synchronize history
non-force nếu cần và chạy exact-head required CI trước ready/merge. Workflow
filters chỉ chạy develop PR/push; absence of checks trên draft base không là PASS.
