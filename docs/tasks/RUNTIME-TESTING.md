# Runtime Testing — Docker Compose + Web/Mobile + PostgreSQL

Với [M5–M6 v1.0](README.md#release-v1), ghi riêng kết quả từng ca đang áp dụng và
kiểm tra từ chối còn giữ của luồng hoãn. Mỗi hành trình dùng cùng target, cohort,
IDs, nguồn và revision tương thích. Chia sẻ bằng chứng giữa ba thành viên. Không
ghép dữ liệu khác DB hay suy kết quả từ seed. Kiểm mất phản hồi, restart, replay,
thu hồi và sai phiên bản trên các thao tác liên quan. M6-05/06 vẫn cần restore,
regression, sáu portal và [các kiểm chứng độc lập](../quality/traceability.md#academic-v1).

**Mỗi task phải chạy runtime thật trước DONE.** Đây là hướng dẫn chung, tránh lặp trong 48 đặc tả. Baseline đã đối chiếu tại developbbfce11; [compose.yaml](../../compose.yaml) có web, backend, postgres, migrate, material, bind-local, bind-admin, mail, scanner. Default Web HTTPSlocalhost5443, Mailpit loopback8025; backend dùng identity,customer,postgres. Không có automatic business/staff accounts; dùng scripts/bootstrap có sẵn theo role được phép, không ghi credential vào docs.

## 1. Chuẩn bị

Mỗi member có môi trường Compose dev/test cô lập, DB/volume/port/project name không xung đột. Kiểm config không trỏ production; dùng account/secret test được cấp, không ghi secret vào tài liệu. Bảo toàn WIP và dữ liệu dùng chung.

Tuân thủ [AGENTS mục 8 — environment isolation và production-oriented delivery](../../AGENTS.md#production-oriented-delivery).
Shared core dùng genuine business logic; synthetic bootstrap/fixtures, sandbox
policies/datasets, temporary actors/grants và credentials phải cô lập theo target.
Không bỏ approved LOCAL/TEST gates, auth hoặc invariants để test môi trường khác.
Ba máy cần compatible source/schema/reference policy và reproducible readiness,
không cần sao chép cùng toàn bộ dữ liệu; integrated E2E phải dùng một compatible
target/database và cùng genuine IDs xuyên portal. Không hợp nhất ba kết quả từ
ba DB thành một E2E hoặc coi LOCAL/TEST PASS là STAGING/Production-ready.

```bash
git rev-parse HEAD
docker compose config --quiet
docker compose config --services
docker compose up -d
docker compose ps
# Inspect logs privately; chỉ xuất allowlisted/sanitized diagnostics, không upload raw logs
```

Nếu image thay đổi, `docker compose up -d --build <service>` khi build context hỗ trợ; dùng `docker compose up -d --build` nếu cần toàn stack. Điều chỉnh profile/env/file thực tế. Xác minh revision đang chạy bằng metadata hoặc cơ chế repo, readiness, migration, DB connectivity; Running không đủ. Không `down -v` để ép PASS; không rebuild toàn bộ mọi thay đổi nhỏ.

## 2. Test trước merge

1. Local targeted tests khi phát triển, ưu tiên hot reload/rebuild service thay đổi.
2. Runtime acceptance: browser thật qua URL actual, Playwright nếu repo hỗ trợ; Mobile qua emulator/thiết bị với Backend Compose; dùng đúng role/scope và test data hợp lệ. Thao tác U/UI/N cases theo task. Backend-only kiểm consumer có thật hoặc API/DB/health, không tạo UI giả.
3. Kiểm DevTools Network/native client, API method/path/status/request ID và logs; kiểm business outcome thay vì chỉ HTTP 200. Negative test direct API để kiểm quyền/rollback/race nếu UI không thể tạo tình huống an toàn.
4. PostgreSQL read-only: `docker compose exec <db-service> psql -U <test-readonly-user> -d <test-db>` (placeholder, lấy config thật). Dùng SELECT theo ID trước/sau; kiểm invariant, record count, event, ledger/custody và rollback phù hợp. Fresh + upgrade migration test nếu đổi schema. Không dùng SQL để tạo trạng thái kết thúc giả.
5. Required CI theo rules repo; targeted test không thay full mandatory suite. Không skip assertion, fake PASS, duplicate rerun khi không có thay đổi/căn cứ.

## 3. Sau merge

Xác minh actual develop, Compose refresh đúng revision, chạy happy path + negative smoke quan trọng + DB read-back của luồng bị ảnh hưởng; full regression theo required policy/milestone, không mặc định lặp toàn bộ mọi task nhỏ. Nếu thiếu browser/emulator/dependency thật hoặc FAIL thì giữ TESTING/BLOCKED.

## 4. Evidence tối thiểu (một PR)

| Field | Actual result |
|---|---|
| Revision, PR, CI URL | Chưa chạy |
| Compose commands / readiness / migration | Chưa chạy |
| URL, menu, actor/scope, viewport/device | Chưa chạy |
| Screenshot / video UI thật (nếu áp dụng) | Chưa chạy |
| Case ID, expected, actual, PASS/FAIL/SKIP/N/A + lý do | Chưa chạy |
| API result + request ID, PG SELECT/results đã che PII | Chưa chạy |
| Automated tests, integrated smoke/E2E | Chưa chạy |

Fixture được phép cho scoped tests, không chứng minh genuine producer/full journey. Không ghi password/token/PII; payment/transport test dùng sandbox hoặc actor test thật trong môi trường cô lập theo policy.

## Commands và ranh giới evidence hiện hữu

- Web: `npm --prefix packages/api-client ci --ignore-scripts --no-audit --no-fund`,
  `npm --prefix packages/api-client run build`, rồi locked install ở app/frontend/web;
  `npm --prefix app/frontend/web run typecheck`, `run lint`, `run test`, `run build`,
  `run build:customer` theo thay đổi. Trong CI build:bundles chỉ sau mandatory typecheck
  cùng source; không dùng riêng bundle build để tuyên bố TypeScript PASS.
- Mobile: [package.json](../../app/frontend/mobile/package.json) có lint/typecheck/test
  và build:android:bundle; emulator/thiết bị và Courier Backend thật vẫn cần khi scope yêu cầu.
- Backend: [run-backend.sh](../../scripts/ci/run-backend.sh) dùng Java21/Maven3.10.0,
  fresh owned Maven home và clean verify. Chỉ tái dùng POM/JAR công khai theo
  [danh mục SHA-256 và quy tắc chạy sạch](../quality/ci-verification.md#verified-public-dependencies-owner-decision-2026-12-16).
  Chạy riêng bằng workflow_dispatch để kiểm chứng từ kho rỗng. ZIP/checksum lấy từ [wrapper properties](../../app/backend/.mvn/wrapper/maven-wrapper.properties); Bash cần `unzip` để giữ ZIP/checksum binding (minimal JDK builder cài prerequisite này), Windows dùng `mvnw.cmd`. Targeted test phải thực chạy, không được
  coi0tests hoặc skip do thiếu profile là PASS. Task-C/PG18 cần isolated credentials,
  container policy/lifecycle/cleanup như scripts hiện có, không dùng DB developer tùy ý.
- [Backend workflow](../../.github/workflows/backend-verification.yml): Architecture,
  H2, PG18 và fail-closed guards. [Compose workflow](../../.github/workflows/portable-baseline.yml):
  actual build, cold start, same-volume restart và HTTPS registration/login/security.
  Không bỏ mandatory check hoặc dùng old-head PASS thay current required revision.
- Read-back dùng quyền test được phép và schema do domain sở hữu; consumer business
  dùng public owner ports, không truy cập private SQL chéo domain. Không tạo read-all
  role hoặc bypass grants để SELECT cho dễ. Không dump secrets/config/raw DB records.
- Screenshot/video chỉ là local sanitized evidence khi phù hợp. Giữ browser trace/
  screenshot/video CI upload đang tắt nếu chưa được security review; wireframe không
  thay runtime screenshot, sanitizer/assertions/privacy checks không được tắt.
- Pure docs-only validation có thể ghi runtime N/A theo WORKFLOW; không được dùng
  N/A để bỏ UI/HTTPS/PG18 của task feature thực sự thay behavior/source/config.
