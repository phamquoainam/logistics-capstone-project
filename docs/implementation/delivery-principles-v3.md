# Delivery principles V3 — phương pháp Owner đã chốt

> **Student workflow transition 01/12/2026:** Sau khi điều kiện kích hoạt trong
> [Student Lean Workflow](v1-team/ArgoPost_V1_Student_Lean_Workflow.md) đạt,
> các yêu cầu packet/Owner/developer-review approval mang tính thủ tục ở đây
> theo workflow mới; không bắt approval riêng cho routine domain development/test.
> Các ràng buộc nghiệp vụ, kiến trúc, runtime security và actual tests vẫn giữ.
> Các câu về authorization/docs-only ngày 27/10 dưới đây mô tả phạm vi lịch sử
> của lần rebuild đó, không phải lệnh cấm triển khai mọi task được giao sau này.

**Spec-first → Spec-by-Spec → Full-stack End-to-end Delivery → Full Spec Acceptance.**

Milestone-first M0–M6 theo [Task Directory](../tasks/README.md) là thứ tự ưu tiên
thực thi và nghiệm thu xuyên spec, không thay nguồn yêu cầu/contract canonical.
Increment có output verified có thể mở consumer trước parent DONE; scoped milestone
PASS không tự trở thành Full Spec/Full Slice/Production acceptance. Lean đã active
từ PR66; các yêu cầu approval/reviewer hành chính lịch sử bên dưới không được tái tạo.

Owner authorization2026-10-27 cho docs rebuild/canonical promotion, không production implementation. Vertical slices chỉ là decomposition nội bộ trong một spec/gói contract phụ thuộc, không methodology thay thế hoặc lý do tuyên bố partial feature thành complete. Phát triển feature trong backend/web hiện hữu, không repo theo role/module.

1. Canonical spec business/actor/guard/state/AC trước design/contracts/code. Accepted architecture/security giữ nguyên cho tới controlled amendment explicit; latest Owner account-first direction là target, chưa tự đổi runtime.
2. Chốt first-use blockers, exact public contracts/data ownership/fixtures. Không hỏi lại policy đã được Owner chốt; technical choices thuộc accepted security/schema/provider gates phải có reviewed packet cụ thể.
3. Mỗi owning spec có đầy đủ BE/API/PG/FE hoặc verified channel/security/test/evidence. Minimum upstream contracts có thể chuẩn bị trước theo dependency, nhưng không coi upstream/parent spec accepted. Không fake catalog/membership/finance/custody để vượt gate.
4. Run relevant unit/architecture/H2/PG18/contract/browser/native when applicable, migration/backward compatibility, negative/concurrency/recovery và mandatory exact CI/report/privacy controls. Không bypass skip hoặc weaken guards. Existing findings giữ đúng scope/status.
5. TASK DONE đúng gate; PR MERGED chỉ integration; SPEC FULL ACCEPTED cần all assigned BC/legacy/supplement AC và Owner record; GROUP_A_B_PORTAL_FULL_ACCEPTANCE cần cross-Spec J-AB-01..10, không chỉ003. Full platform còn C–F/RQ/release gates.
6. Owner material approvals và PR merge/feature acceptance riêng; routine work đã được authorized không tạo extra permission loops. Current docs-only PR dừng Owner review/merge, chưa cho phép coding.

[Roadmap](roadmap-v3.md) · [Canonical index](../../specs/INDEX.md) · [DoR](../codex/definition-of-ready.md) · [Portal coverage](../portal/group-ab-coverage.md) · [Product acceptance](../portal/group-ab-acceptance.md).
