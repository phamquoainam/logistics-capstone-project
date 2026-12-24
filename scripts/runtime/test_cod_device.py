"""Contract checks for the read-only host helper. No credentials, DB or device."""
from pathlib import Path
from types import SimpleNamespace
from unittest import TestCase
from unittest.mock import patch
from uuid import UUID
from xml.etree.ElementTree import Element, SubElement, tostring
import subprocess
import cod_device as cod


def uid(n):
    return str(UUID(int=n))


PAIR = dict(assignmentId=uid(1), movementId=uid(2), parcelIds=[uid(3), uid(4)], expectedVnd=301005)
COLLECTION = dict(collectionId=uid(5), collectedAt="2026-12-19T17:15:59.987654321Z")
REVIEW = ("Số tiền phải thu · 2 kiện", "301.005 VND", "Tiền mặt mô phỏng", "Số tiền đã nhận (VND)")
CONFIRM = ("Xác nhận giao đủ 2 kiện", "301.005 VND",
           "Tiền mặt mô phỏng cho cả đơn. Chỉ xác nhận nếu đã nhận đủ tiền.")


def node(parent, name="", text=""):
    return SubElement(parent, "node", {"resource-id": cod.PACKAGE + ":id/" + name, "text": text,
                                      "package": cod.PACKAGE, "enabled": "true"})


def screen():
    tree = Element("hierarchy")
    row = node(tree)
    node(row, "delivery-assignment-" + uid(1))
    return tree, node(row, "delivery-full-load")


def cash_screen(texts):
    tree, load = screen()
    for text in texts:
        node(load, text=text)
    return tree, load


def photo(index=0, accepted=False):
    tree, load = screen()
    panel = node(load, "courier-delivery-completion")
    node(panel, text="AP-P-" + UUID(PAIR["parcelIds"][index]).hex)
    node(panel, text="Thu hộ cả đơn · 2 kiện")
    node(panel, text="301.005 VND")
    node(panel, text=f"Đã nhận ảnh của {index + int(accepted)}/2 kiện")
    node(panel, text=("Máy chủ đã chấp nhận ảnh POD. Kiện chưa được xác nhận đã giao." if accepted
                      else "Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận."))
    return tree, panel


def result_screen(index):
    tree, load = screen()
    for text in ("Kết quả giao hàng", "AP-P-" + UUID(PAIR["parcelIds"][index]).hex,
                 "Máy chủ đã ghi nhận giao kiện lúc 00:15:59 20/12/2026.", "Đã xác nhận ảnh POD."):
        node(load, text=text)
    return tree, load


def reference_screen():
    tree, load = screen()
    for text in ("Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ.",
                 "Mã khoản thu", uid(5), "Giờ thu 00:15 20/12/2026 · Giờ Việt Nam"):
        node(load, text=text)
    return tree, load


def recovered_screen():
    tree = Element("hierarchy")
    card = node(node(tree), "courier-cod-recovered")
    node(card, text="Đã khớp 1 biên nhận thu hộ. Không thu lại tiền.")
    for field in list(reference_screen()[1])[1:]:
        card.append(field)
    return tree, card


class Frames(TestCase):
    def test_no_assignment_step_accepts_a_different_expanded_assignment(self):
        for step in cod.STEPS:
            if step == "recovered":
                continue
            with self.subTest(step=step):
                tree, panel = photo(int(step[-1])-1 if step in cod.PHOTOS else 0, step.startswith("after"))
                load = tree[0][1]
                if step in ("review", "confirm", "receipt", "release"):
                    load.remove(panel)
                    for text in {
                        "release": ["Đã hoàn tất bàn giao tại Station.", "Mã bàn giao: " + uid(2)],
                        "review": REVIEW,
                        "confirm": CONFIRM,
                        "receipt": ["Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ."],
                    }[step]:
                        node(load, text=text)
                reference = None
                if step in cod.RESULTS:
                    tree, _ = result_screen(int(step[-1])-1)
                if step == "reference":
                    tree, _ = reference_screen()
                    reference = cod.reference_fields(COLLECTION, PAIR)
                cod.observe(tree, PAIR, step, reference)
                with self.assertRaises(ValueError):
                    cod.observe(tree, dict(PAIR, assignmentId=uid(9)), step, reference)

    def test_result_requires_the_correct_single_label_and_both_delivery_and_pod(self):
        for index, step in enumerate(cod.RESULTS):
            tree, load = result_screen(index)
            self.assertEqual(cod.observe(tree, PAIR, step), step.upper() + "_UI_ONLY")
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, cod.RESULTS[1-index])
            for child in load:
                child.set("enabled", "false")
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, step)
                child.set("enabled", "true")
            for text in [load[1].get("text"), load[3].get("text"), "Máy chủ chưa ghi nhận giao kiện."]:
                extra = node(load, text=text)
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, step)
                load.remove(extra)
            with self.assertRaises(ValueError):
                cod.observe(photo(index, True)[0], PAIR, step)
            load[2].set("text", "Máy chủ đã ghi nhận giao kiện lúc Invalid Date.")
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, step)

    def test_original_collection_reference_is_not_a_generic_success_or_a_different_minute(self):
        tree, load = reference_screen()
        expected = cod.reference_fields(COLLECTION, PAIR)
        self.assertEqual(cod.observe(tree, PAIR, "reference", expected), "COLLECTION_REFERENCE_UI_ONLY")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "reference")
        for pos, wrong in [(2, uid(6)), (3, "Giờ thu 00:16 20/12/2026 · Giờ Việt Nam"),
                           (3, "Giờ thu 00:15 19/12/2026 · Giờ Việt Nam")]:
            old = load[pos].get("text")
            load[pos].set("text", wrong)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "reference", expected)
            load[pos].set("text", old)
        node(load, text=uid(6))
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "reference", expected)

    def test_recovered_collection_only_matches_a_single_closed_load_receipt_in_one_card(self):
        expected = cod.reference_fields(COLLECTION, PAIR)
        tree, card = recovered_screen()
        self.assertEqual(cod.observe(tree, PAIR, "recovered", expected), "RECOVERED_REFERENCE_UI_ONLY")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "reference", expected)
        with self.assertRaises(ValueError):
            cod.observe(reference_screen()[0], PAIR, "recovered", expected)
        for wrong in (None, (uid(7), *expected[1:]), (uid(5), "00:16", expected[2])):
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "recovered", wrong)
        for extra in ("courier-cod-recovered", "delivery-full-load"):
            duplicate = node(tree[0], extra)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "recovered", expected)
            tree[0].remove(duplicate)
        for index in range(len(card)):
            tree, card = recovered_screen()
            removed = card[index]
            card.remove(removed)
            tree[0].append(removed)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "recovered", expected)
        tree, card = recovered_screen()
        card[0].set("text", "Đã khớp 1 biên nhận. Còn 1 lệnh chưa rõ kết quả. Không thu lại tiền.")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "recovered", expected)

    def test_row_must_own_the_load_even_with_another_assignment_visible(self):
        tree, panel = photo()
        row = tree[0]
        node(row, "delivery-assignment-" + uid(9))
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "before1")
        row.remove(row[0])
        node(panel, "delivery-assignment-" + uid(1))
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "assignment")

    def test_scrolled_camera_requires_a_bound_row_and_consistent_header(self):
        tree, panel = photo()
        row = tree[0]
        node(panel, "delivery-pod-camera")
        row.set("resource-id", "delivery-expanded-" + uid(9))
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "camera")
        row.remove(row[0])
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "camera")
        row.set("resource-id", "delivery-expanded-" + PAIR["assignmentId"])
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_CAMERA_VISIBLE")
        row.set("resource-id", "")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "camera")

    def test_waiting_for_permission_is_not_an_unanswered_start_or_grant(self):
        tree, panel = photo()
        node(panel, text="Mở camera chụp ảnh POD")
        node(panel, "delivery-pod-permission", "Đang chờ quyền camera…")
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_PERMISSION_PENDING")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "before1")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "after1")

    def test_camera_errors_override_the_retry_button(self):
        for message, expected in [
            ("Cần quyền camera để chụp ảnh giao hàng.", "POD_CAMERA_DENIED"),
            ("Không mở được camera. Hãy thử lại.", "POD_CAMERA_MOUNT_ERROR"),
            ("Phiên đã thay đổi. Vui lòng đăng nhập lại.", "POD_SESSION_CHANGED"),
            ("Bạn chưa có quyền xác nhận giao kiện này.", "POD_SCOPE_DENIED"),
            ("Phân công hoặc trạng thái kiện đã thay đổi. Kiểm tra lại trên máy chủ trước khi tiếp tục.",
             "POD_PARCEL_CHANGED"),
        ]:
            tree, panel = photo()
            node(panel, text="Mở camera chụp ảnh POD")
            status = node(panel, text=message)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)
            status.set("class", "android.widget.EditText")
            self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_START_STILL_VISIBLE")

    def test_interruption_without_a_panel_never_counts_as_a_photo(self):
        tree, load = screen()
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "camera")
        node(load, text="Kiểm tra lại đơn sau khi trở về ứng dụng.")
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_RECHECK_REQUIRED")
        for step in cod.PHOTOS:
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, step)

    def test_android_grouped_start_button_uses_its_own_enabled_state(self):
        tree, panel = photo()
        hint = "Mở camera chụp ảnh POD"
        start = node(panel)
        start.set("class", "android.widget.Button")
        start.set("content-desc", "Bắt đầu giao, " + hint)
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_START_STILL_VISIBLE")
        start.set("enabled", "false")
        node(start, text=hint)
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_START_DISABLED")
        start.remove(start[0])
        start.set("enabled", "true")
        for label in ["Bắt đầu giao", "Khác, " + hint, hint + " khác"]:
            start.set("content-desc", label)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_PANEL_ONLY")

    def test_busy_camera_or_preview_is_not_a_parcel_refresh_or_acceptance(self):
        for key, expected in [("delivery-pod-camera", "POD_CAMERA_BUSY"),
                              ("delivery-pod-preview", "POD_PREVIEW_BUSY")]:
            tree, panel = photo(0, True)
            node(panel, key)
            node(panel, "delivery-completion-loading")
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "after1")

    def test_capture_error_precedes_visible_retry_actions(self):
        for text, expected in [
            ("Ảnh không được chấp nhận. Kiểm tra lại ảnh và yêu cầu đã lưu.", "POD_PHOTO_REJECTED"),
            ("Chưa lưu được ảnh trên thiết bị. Ảnh chưa gửi. Hãy thử lại trước khi rời màn hình.", "POD_DRAFT_NOT_SENT"),
            ("Chưa thể xác minh kết quả. Yêu cầu đã gửi sẽ được giữ để bạn kiểm tra hoặc gửi lại đúng yêu cầu đó.", "POD_RESULT_UNCERTAIN"),
        ]:
            tree, panel = photo()
            node(panel, text="Mở camera chụp ảnh POD")
            node(panel, text=text)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)

    def test_camera_mount_does_not_imply_shutter_ready(self):
        tree, panel = photo()
        node(panel, "delivery-pod-camera")
        shutter = node(panel, text="Chụp ảnh POD")
        shutter.set("class", "android.widget.Button")
        for enabled, expected in [("false", "POD_SHUTTER_DISABLED"), ("true", "POD_SHUTTER_ENABLED")]:
            shutter.set("enabled", enabled)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)
        shutter.set("class", "android.widget.TextView")
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "POD_CAMERA_VISIBLE")

    def test_assignment_and_release(self):
        tree, load = screen()
        node(load, text="Đã hoàn tất bàn giao tại Station.")
        node(load, text="Mã bàn giao: " + uid(2))
        self.assertEqual(cod.observe(tree, PAIR, "assignment"), "ASSIGNMENT_VISIBLE")
        self.assertEqual(cod.observe(tree, PAIR, "release"), "RELEASE_VISIBLE")
        for name, step in [("assignmentId", "assignment"), ("movementId", "release")]:
            with self.assertRaises(ValueError):
                cod.observe(tree, {**PAIR, name: uid(9)}, step)

    def test_flattened_release_uses_the_original_assignment_row(self):
        for expanded in (False, True):
            with self.subTest(expanded=expanded):
                tree, load = screen()
                row = tree[0]
                if expanded:
                    row.set("resource-id", "delivery-expanded-" + PAIR["assignmentId"])
                for i in range(26):
                    node(row, text="Detail " + str(i))
                node(row, text="Đã hoàn tất bàn giao tại Station.")
                node(row, text="Mã bàn giao: " + PAIR["movementId"])
                self.assertEqual(len(row), 30)
                self.assertEqual(len(load), 0)
                if expanded:
                    self.assertEqual(cod.observe(tree, PAIR, "release"), "RELEASE_VISIBLE")
                else:
                    with self.assertRaises(ValueError):
                        cod.observe(tree, PAIR, "release")
                for field in ("assignmentId", "movementId"):
                    with self.assertRaises(ValueError):
                        cod.observe(tree, {**PAIR, field: uid(9)}, "release")

    def test_release_rejects_a_foreign_or_duplicate_assignment_inside_the_row(self):
        for marker in ("delivery-assignment-", "delivery-expanded-"):
            for identifier in (PAIR["assignmentId"], uid(9)):
                with self.subTest(marker=marker, identifier=identifier):
                    tree, load = screen()
                    foreign = node(tree[0], marker + identifier)
                    node(foreign, text="Đã hoàn tất bàn giao tại Station.")
                    node(foreign, text="Mã bàn giao: " + PAIR["movementId"])
                    with self.assertRaises(ValueError):
                        cod.observe(tree, PAIR, "release")

    def test_release_never_reads_a_neighboring_assignment_or_unbound_ancestor(self):
        tree, load = screen()
        selected = tree[0]
        outer = Element("node", {"package": cod.PACKAGE, "enabled": "true"})
        tree.remove(selected)
        tree.append(outer)
        outer.append(selected)
        neighbor = node(outer, "delivery-expanded-" + uid(9))
        node(neighbor, "delivery-assignment-" + uid(9))
        node(neighbor, text="Đã hoàn tất bàn giao tại Station.")
        node(neighbor, text="Mã bàn giao: " + PAIR["movementId"])
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "release")
        outer.remove(neighbor)
        node(outer, text="Đã hoàn tất bàn giao tại Station.")
        node(outer, text="Mã bàn giao: " + PAIR["movementId"])
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "release")

    def test_flattened_release_requires_one_complete_consistent_visible_state(self):
        complete = "Đã hoàn tất bàn giao tại Station."
        movement = "Mã bàn giao: " + PAIR["movementId"]
        for texts in ((complete,), (movement,), (complete, movement, complete),
                      (complete, movement, movement), (complete, movement, "Mã bàn giao: " + uid(9))):
            tree, load = screen()
            for text in texts:
                node(tree[0], text=text)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "release")
        for attr, value in (("enabled", "false"), ("password", "true"), ("package", "foreign")):
            tree, load = screen()
            node(tree[0], text=complete)
            row = node(tree[0], text=movement)
            row.set(attr, value)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "release")
        tree, load = screen()
        node(tree[0], text=complete)
        node(tree[0], text=movement)
        node(tree[0], "delivery-full-load")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "release")

    def test_actual_android_flat_release_requires_all_same_parent_witnesses(self):
        def actual():
            tree, load = screen()
            row = tree[0]
            expanded = node(row, "delivery-expanded-" + PAIR["assignmentId"])
            expanded.set("bounds", "[81,581][999,2060]")
            row[0].set("bounds", "[81,605][999,823]")
            load.set("bounds", "[81,822][999,2060]")
            workspace = node(row, "delivery-release-workspace")
            workspace.set("bounds", "[81,1076][999,1233]")
            complete = node(row, text="Đã hoàn tất bàn giao tại Station.")
            complete.set("bounds", "[81,1127][999,1180]")
            movement = node(row, text="Mã bàn giao: " + PAIR["movementId"])
            movement.set("bounds", "[81,1180][999,1233]")
            for i in range(24):
                node(row, text="Detail " + str(i))
            self.assertEqual(len(row), 30)
            return tree, load, expanded, workspace, complete, movement
        tree, *_ = actual()
        self.assertEqual(cod.observe(tree, PAIR, "release"), "RELEASE_VISIBLE")
        for defect in ("wrong-expanded", "wrong-header", "duplicate-expanded", "duplicate-workspace",
                       "duplicate-header", "duplicate-load", "missing-expanded", "missing-workspace",
                       "missing-header", "missing-bounds", "missing-both-witnesses", "disabled", "outside", "bad-container",
                       "neighbor", "foreign-same-bounds", "duplicate-state", "wrong-movement",
                       "foreign-workspace", "workspace-descendant", "non-leaf-expanded"):
            with self.subTest(defect=defect):
                tree, load, expanded, workspace, complete, movement = actual()
                row = tree[0]
                if defect == "wrong-expanded":
                    expanded.set("resource-id", "delivery-expanded-" + uid(9))
                elif defect == "wrong-header":
                    row[0].set("resource-id", "delivery-assignment-" + uid(9))
                elif defect.startswith("duplicate-"):
                    kind = defect.removeprefix("duplicate-")
                    if kind == "state":
                        node(row, text=complete.get("text")).set("bounds", complete.get("bounds"))
                    else:
                        original = {"expanded": expanded, "workspace": workspace, "header": row[0], "load": load}[kind]
                        node(row, cod.key(original)).set("bounds", original.get("bounds"))
                elif defect == "missing-both-witnesses":
                    row.remove(expanded)
                    row.remove(workspace)
                elif defect.startswith("missing-"):
                    kind = defect.removeprefix("missing-")
                    if kind == "bounds":
                        movement.attrib.pop("bounds")
                    else:
                        row.remove({"expanded": expanded, "workspace": workspace, "header": row[0]}[kind])
                elif defect == "disabled":
                    workspace.set("enabled", "false")
                elif defect == "outside":
                    movement.set("bounds", "[81,1240][999,1290]")
                elif defect == "bad-container":
                    load.set("bounds", "[81,822][999,1200]")
                elif defect in ("neighbor", "foreign-same-bounds"):
                    neighbor = node(row, "delivery-expanded-" + uid(9))
                    neighbor.set("bounds", expanded.get("bounds"))
                    if defect == "neighbor":
                        row.remove(movement)
                        neighbor.append(movement)
                elif defect == "wrong-movement":
                    movement.set("text", "Mã bàn giao: " + uid(9))
                elif defect == "foreign-workspace":
                    workspace.set("resource-id", "other-workspace")
                elif defect == "workspace-descendant":
                    row.remove(workspace)
                    load.append(workspace)
                elif defect == "non-leaf-expanded":
                    node(expanded, text="Other row")
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, "release")

    def test_flat_load_with_retained_pod_children_keeps_exact_business_binding(self):
        from copy import deepcopy

        def frame(step, mixed=False):
            tree, panel = photo(int(step[-1]) - 1, step.startswith("after"))
            row, load = tree[0], tree[0][1]
            load.remove(panel)
            row.append(panel)
            expanded = node(row, "delivery-expanded-" + PAIR["assignmentId"])
            expanded.set("bounds", "[81,581][999,2200]")
            row[0].set("bounds", "[81,605][999,823]")
            load.set("bounds", "[81,822][999,2200]")
            panel.set("bounds", "[81,900][999,2100]")
            for child in panel:
                child.set("bounds", "[90,1000][980,1100]")
            if mixed:
                # Android can retain some children while flattening other Texts.
                child = panel[2]
                panel.remove(child)
                row.append(child)
            # Real POD content includes nested Views, not only direct Texts.
            body = list(panel)[1:]
            group = node(panel)
            group.set("bounds", panel.get("bounds"))
            for child in body:
                panel.remove(child)
                group.append(child)
            return tree, panel

        for step in cod.PHOTOS:
            for mixed in (False, True):
                with self.subTest(step=step, mixed=mixed):
                    tree, panel = frame(step, mixed)
                    self.assertEqual(cod.observe(tree, PAIR, step), step.upper() + "_VND_MATCH")
                    with self.assertRaises(ValueError):
                        cod.observe(tree, {**PAIR, "expectedVnd": PAIR["expectedVnd"] + 1}, step)
                    with self.assertRaises(ValueError):
                        cod.observe(tree, PAIR, "after1" if step == "before1" else "before1")
                    for defect in ("disabled-panel", "outside-child", "outside-descendant", "wrong-parcel",
                                   "duplicate-panel", "foreign-assignment", "missing-barcode", "duplicate-amount"):
                        changed = deepcopy(tree)
                        row = changed[0]
                        body = cod.nodes(row, "courier-delivery-completion")[0]
                        if defect == "disabled-panel":
                            body.set("enabled", "false")
                        elif defect == "outside-child":
                            body[0].set("bounds", "[90,2101][980,2200]")
                        elif defect == "outside-descendant":
                            child = node(body[0], text="outside")
                            child.set("bounds", "[90,2101][980,2200]")
                        elif defect == "wrong-parcel":
                            body[0].set("text", "AP-P-" + UUID(uid(99)).hex)
                        elif defect == "duplicate-panel":
                            row.append(deepcopy(body))
                        elif defect == "foreign-assignment":
                            node(body, "delivery-expanded-" + uid(99)).set("bounds", body.get("bounds"))
                        elif defect == "missing-barcode":
                            body.remove(body[0])
                        else:
                            node(body, text="301.005 VND").set("bounds", body[0].get("bounds"))
                        with self.assertRaises(ValueError):
                            cod.observe(changed, PAIR, step)

    @staticmethod
    def retained_photo_frame(step):
        tree, panel = photo(int(step[-1]) - 1, step.startswith("after"))
        row = tree[0]
        load = row[1]
        load.remove(panel)
        row.append(panel)
        node(row, "delivery-expanded-" + PAIR["assignmentId"]).set("bounds", "[81,581][999,2200]")
        row[0].set("bounds", "[81,605][999,823]")
        load.set("bounds", "[81,822][999,2200]")
        panel.set("bounds", "[81,900][999,2100]")
        for child in panel:
            child.set("bounds", "[90,1000][980,1100]")
        return tree, panel

    def test_nonvisual_anonymous_layout_does_not_supply_or_hide_photo_evidence(self):
        for step in cod.PHOTOS:
            for nested in (False, True):
                with self.subTest(step=step, nested=nested):
                    tree, panel = self.retained_photo_frame(step)
                    spacer = node(panel)
                    spacer.set("class", "android.view.ViewGroup")
                    spacer.set("bounds", "[0,0][0,0]")
                    if nested:
                        child = panel[0]
                        panel.remove(child)
                        spacer.append(child)
                    self.assertEqual(cod.observe(tree, PAIR, step), step.upper() + "_VND_MATCH")

    def test_degenerate_semantic_and_malformed_layout_cannot_pass_photo_checks(self):
        for defect in ("amount", "barcode", "progress", "busy", "foreign", "description", "layout-escape", "reversed", "missing"):
            with self.subTest(defect=defect):
                tree, panel = self.retained_photo_frame("before1")
                if defect in ("amount", "barcode", "progress"):
                    target = next(n for n in panel if n.get("text", "").startswith(
                        {"amount": "301.005", "barcode": "AP-P-", "progress": "Đã nhận ảnh"}[defect]))
                else:
                    target = node(panel, "delivery-completion-loading" if defect == "busy" else
                                  "delivery-assignment-" + uid(99) if defect == "foreign" else "")
                    target.set("class", "android.view.ViewGroup")
                target.set("bounds", "[0,0][0,0]")
                if defect == "description": target.set("content-desc", "Mở camera chụp ảnh POD")
                if defect == "layout-escape":
                    node(target, text="301.005 VND").set("bounds", "[90,2300][980,2400]")
                if defect == "reversed": target.set("bounds", "[10,10][0,0]")
                if defect == "missing": target.attrib.pop("bounds")
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, "before1")

    def test_clipped_off_panel_sibling_is_not_part_of_visible_pod_evidence(self):
        # E90041397: after scrolling, the POD subtree is valid; Android retains
        # unrelated off-panel siblings with reversed clipped rectangles.
        for step in cod.PHOTOS:
            tree, panel = self.retained_photo_frame(step)
            clipped = node(tree[0], text="Unrelated off-panel action")
            clipped.set("class", "android.widget.Button")
            clipped.set("bounds", "[81,2263][999,2205]")
            child = node(clipped, text="Unrelated off-panel label")
            child.set("bounds", "[81,2300][999,2205]")
            self.assertEqual(cod.observe(tree, PAIR, step), step.upper() + "_VND_MATCH")

    def test_clipped_sibling_cannot_supply_a_missing_pod_fact(self):
        for step in cod.PHOTOS:
            for index in range(5):
                tree, panel = self.retained_photo_frame(step)
                missing = panel[index]
                panel.remove(missing)
                tree[0].append(missing)
                missing.set("bounds", "[81,2263][999,2205]")
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, step)

    def test_clipped_geometry_never_replaces_assignment_or_panel_binding(self):
        for kind in ("header", "load", "panel", "foreign-assignment"):
            tree, panel = self.retained_photo_frame("before1")
            row = tree[0]
            if kind == "foreign-assignment":
                target = node(row, "delivery-assignment-" + uid(99))
            else:
                target = {"header": row[0], "load": row[1], "panel": panel}[kind]
            target.set("bounds", "[81,2263][999,2205]")
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "before1")

    def test_flattened_assignment_steps_keep_the_same_panel_and_business_checks(self):
        from copy import deepcopy

        def frame(step, clipped=False):
            if step in cod.PHOTOS:
                tree, panel = photo(int(step[-1]) - 1, step.startswith("after"))
            elif step in cod.RESULTS:
                tree, panel = result_screen(int(step[-1]) - 1)
            elif step in ("receipt", "reference"):
                tree, panel = reference_screen()
            elif step == "camera":
                tree, panel = photo()
                node(panel, "delivery-pod-camera")
            else:
                tree, panel = cash_screen(REVIEW if step == "review" else CONFIRM)
            reference = cod.reference_fields(COLLECTION, PAIR) if step == "reference" else None
            expected = cod.observe(tree, PAIR, step, reference)
            row = tree[0]
            load = row[1]
            expanded = node(row, "delivery-expanded-" + PAIR["assignmentId"])
            expanded.set("bounds", "[81,581][999,2200]")
            row[0].set("bounds", "[81,605][999,823]")
            load.set("bounds", "[81,822][999,2200]")
            if step in (*cod.PHOTOS, "camera"):
                body = list(panel)
                load.remove(panel)
                row.append(panel)
                panel.set("bounds", "[81,900][999,2100]")
                for child in body:
                    panel.remove(child)
                    row.append(child)
                    child.set("bounds", "[90,1000][980,1100]")
            else:
                body = list(load)
                for child in body:
                    load.remove(child)
                    row.append(child)
                    child.set("bounds", "[90,1000][980,1100]")
            if clipped:
                # Source-derived vertical clipping at the header's bottom edge.
                # The current expanded Assignment ID and panel remain visible.
                cut = 823
                for child in list(row):
                    if cod.node_bounds(child)[3] <= cut:
                        row.remove(child)
                        continue
                    for current in child.iter("node"):
                        x1, y1, x2, y2 = cod.node_bounds(current)
                        current.set("bounds", f"[{x1},{max(0,y1-cut)}][{x2},{max(0,y2-cut)}]")
            return tree, load, expanded, expected

        steps = (*cod.PHOTOS, "camera", "review", "confirm", "receipt", "reference", *cod.RESULTS)
        for step, clipped in ((s,c) for s in steps for c in (False,True)):
            with self.subTest(step=step, clipped=clipped):
                tree, load, expanded, expected = frame(step, clipped)
                reference = cod.reference_fields(COLLECTION, PAIR) if step == "reference" else None
                self.assertEqual(cod.observe(tree, PAIR, step, reference), expected)
                if step in ("review", "confirm", *cod.PHOTOS):
                    with self.assertRaises(ValueError):
                        cod.observe(tree, {**PAIR, "expectedVnd": PAIR["expectedVnd"] + 1}, step, reference)
                if step == "reference":
                    with self.assertRaises(ValueError):
                        cod.observe(tree, PAIR, step, (uid(9), *reference[1:]))
                if step in cod.RESULTS:
                    with self.assertRaises(ValueError):
                        cod.observe(tree, PAIR, cod.RESULTS[1 - cod.RESULTS.index(step)])

                for defect in ("wrong-assignment", "missing-marker", "duplicate-expanded", "foreign-expanded", "disabled-expanded", "nested-expanded", "foreign-same-bounds",
                               "duplicate-load", "outside-load", "missing-bounds", "escaping-descendant"):
                    changed = deepcopy(tree)
                    row = changed[0]
                    bound = cod.nodes(row, "delivery-expanded-" + PAIR["assignmentId"])[0]
                    full = cod.nodes(row, "delivery-full-load")[0]
                    if defect == "wrong-assignment":
                        bound.set("resource-id", "delivery-expanded-" + uid(9))
                    elif defect == "missing-marker":
                        row.remove(bound)
                    elif defect == "duplicate-expanded":
                        node(row, "delivery-expanded-" + PAIR["assignmentId"]).set("bounds", bound.get("bounds"))
                    elif defect == "foreign-expanded":
                        node(row, "delivery-expanded-" + uid(9)).set("bounds", bound.get("bounds"))
                    elif defect == "disabled-expanded":
                        bound.set("enabled", "false")
                    elif defect == "nested-expanded":
                        row.remove(bound)
                        node(row).append(bound)
                    elif defect == "foreign-same-bounds":
                        node(row, "delivery-assignment-" + uid(9)).set("bounds", bound.get("bounds"))
                    elif defect == "duplicate-load":
                        node(row, "delivery-full-load").set("bounds", full.get("bounds"))
                    elif defect == "outside-load":
                        full.set("bounds", "[81,822][999,950]")
                    elif defect == "escaping-descendant":
                        target = next(n for n in row if n.get("text", "").startswith(
                            ("AP-P-", "Đã khớp biên nhận", "Số tiền phải thu", "Xác nhận giao đủ")))
                        row.remove(target)
                        wrapper = node(row)
                        wrapper.set("bounds", "[90,1000][980,1100]")
                        wrapper.append(target)
                        target.set("bounds", "[90,2300][980,2400]")
                    else:
                        full.attrib.pop("bounds")
                    with self.assertRaises(ValueError):
                        cod.observe(changed, PAIR, step, reference)
                if step in (*cod.PHOTOS, "camera"):
                    for defect in ("missing-panel", "duplicate-panel", "outside-panel", "wrong-barcode"):
                        changed = deepcopy(tree)
                        row = changed[0]
                        panel = cod.nodes(row, "courier-delivery-completion")[0]
                        if defect == "missing-panel":
                            row.remove(panel)
                        elif defect == "duplicate-panel":
                            node(row, "courier-delivery-completion").set("bounds", panel.get("bounds"))
                        elif defect == "outside-panel":
                            panel.set("bounds", "[81,900][999,950]")
                        else:
                            for child in row:
                                if child.get("text", "").startswith("AP-P-"):
                                    child.set("text", "AP-P-" + UUID(uid(99)).hex)
                        with self.assertRaises(ValueError):
                            cod.observe(changed, PAIR, step, reference)

    def test_original_pair_in_actor_order(self):
        for step in cod.PHOTOS:
            tree, panel = photo(int(step[-1])-1, step.startswith("after"))
            self.assertEqual(cod.observe(tree, PAIR, step), step.upper() + "_VND_MATCH")
            for other in set(cod.PHOTOS) - {step}:
                with self.assertRaises(ValueError):
                    cod.observe(tree, PAIR, other)
            node(panel, "delivery-completion-loading")
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, step)

    def test_wrong_or_ambiguous_binding(self):
        tree, panel = photo()
        for bad in [dict(expectedVnd=x) for x in [True, 0, 301006, "301005", 10000001]] + [
            dict(parcelIds=[uid(3)]), dict(parcelIds=[uid(3), uid(3)]), dict(parcelIds=[uid(4), uid(3)]),
            dict(parcelIds=[uid(3), uid(4), uid(5)]), dict(token="not allowed")]:
            with self.assertRaises(ValueError):
                cod.observe(tree, {**PAIR, **bad}, "before1")
        for text in ["301.005 VND", "1 VND", "AP-P-" + UUID(uid(4)).hex, "Đã nhận ảnh của 1/2 kiện"]:
            extra = node(panel, text=text)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "before1")
            panel.remove(extra)
        panel[2].set("class", "android.widget.EditText")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "before1")

    def test_foreign_or_password_nodes(self):
        for attr, value in [("password", "true"), ("package", "foreign"), ("enabled", "false")]:
            tree, panel = photo()
            panel[0].set(attr, value)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "before1")

    def test_camera_never_means_uploaded(self):
        for key, expected in [("delivery-pod-camera", "POD_CAMERA_VISIBLE"),
                              ("delivery-pod-preview", "POD_PREVIEW_VISIBLE"),
                              ("delivery-completion-loading", "POD_REFRESH_VISIBLE")]:
            tree, panel = photo(0, True)
            node(panel, key)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "after1")
        tree = Element("hierarchy")
        node(tree).set("package", "com.android.permissioncontroller")
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "SYSTEM_PERMISSION_WINDOW_ONLY")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "review")

    def test_rejected_or_unresolved_photo_cannot_pass_a_stale_progress_counter(self):
        for text in ("Ảnh không được chấp nhận. Kiểm tra lại ảnh và yêu cầu đã lưu.",
                     "Chưa thể xác minh kết quả. Hãy kiểm tra trên máy chủ trước khi tiếp tục.",
                     "Ảnh đã gửi. Hãy kiểm tra lại kết quả của kiện này. Không cần chụp lại.",
                     "Chưa thể xác minh kết quả. Yêu cầu đã gửi sẽ được giữ để bạn kiểm tra hoặc gửi lại đúng yêu cầu đó."):
            tree, panel = photo(0, True)
            node(panel, text=text)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "after1")

    def test_cash_and_receipt_are_separate(self):
        tree, _ = cash_screen(REVIEW)
        self.assertEqual(cod.observe(tree, PAIR, "review"), "REVIEW_VND_MATCH")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "receipt")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "confirm")
        tree, _ = cash_screen(CONFIRM)
        self.assertEqual(cod.observe(tree, PAIR, "confirm"), "CONFIRM_VND_MATCH")
        with self.assertRaises(ValueError):
            cod.observe(tree, dict(PAIR, expectedVnd=301006), "confirm")
        tree, load = screen()
        node(load, text="Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ.")
        self.assertEqual(cod.observe(tree, PAIR, "receipt"), "MATCHED_UI_ONLY")

    def test_review_rejects_an_amount_only_waiting_for_pod_or_an_input_mismatch(self):
        tree, load = cash_screen(REVIEW[:-1])
        waiting = node(load, text="Chờ máy chủ xác nhận ảnh giao hàng của tất cả kiện trong đơn.")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "review")
        load.remove(waiting)
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "review")
        node(load, text="Số tiền đã nhận (VND)")
        node(load, text="Số tiền chưa khớp. Kiểm tra lại số tiền đã nhận và chỉ nhập chữ số.")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "review")


class Host(TestCase):
    def test_only_focus_enum_survives(self):
        device = cod.Device.__new__(cod.Device)
        for activity, expected in [(".MainActivity", "MAIN_FOCUS"), (cod.PACKAGE + ".MainActivity", "MAIN_FOCUS"),
                                   (".MainActivityOther", "OTHER_FOCUS"), (".Foreign", "OTHER_FOCUS")]:
            line = "mCurrentFocus=Window{abc u0 " + cod.PACKAGE + "/" + activity + "}"
            with patch.object(device, "read", return_value=line):
                self.assertEqual(device.focus(), expected)
            with patch.object(device, "read", return_value=line + "\n" + line):
                self.assertEqual(device.focus(), "UNKNOWN_FOCUS")

    def setUp(self):
        self.plan = dict(build=dict(sourceSha="a"*40, helperSha256="b"*64, jarSha256="c"*64,
                                   certificateDerSha256="d"*64, origin="https://127.0.0.1:21443",
                                   originalExpiry="2026-12-20T00:00:00Z"),
                         apkSha256="e"*64, pair=PAIR, adb=[str(Path.cwd()/"adb"), "-P", "5041", "-s", "emulator-5588"])

    def check(self, fail_at=0, changed=""):
        count = 0
        path = "/data/app/~~X/argopost-1/base.apk"
        focus = ("mCurrentFocus=Window{abc u0 " + cod.PACKAGE + "/.MainActivity}").encode()
        window = ("shell", "dumpsys", "window")
        replies = {("reverse", "--list"): b"UsbFfs tcp:21443 tcp:21443",
                   ("shell", "pm", "path", cod.PACKAGE): ("package:" + path).encode(),
                   ("shell", "sha256sum", path): ("e"*64 + "  " + path).encode(),
                   ("shell", "-tt", "uiautomator", "dump", "/dev/tty"): tostring(photo()[0], encoding="utf-8")}

        def fake(args, **kwargs):
            nonlocal count
            self.assertEqual(kwargs["stderr"], subprocess.DEVNULL)
            if args[0] == "node":
                count += 1
                return SimpleNamespace(returncode=int(count == fail_at), stdout=b"COD_READY")
            self.assertEqual(args[:5], self.plan["adb"])
            if tuple(args[5:]) == window:
                return SimpleNamespace(returncode=0, stdout=focus)
            value = replies.pop(tuple(args[5:]))
            return SimpleNamespace(returncode=0, stdout=b"changed" if changed in args and changed else value)

        with patch.object(Path, "is_file", return_value=True), patch.object(subprocess, "run", fake):
            result = cod.run(self.plan, "before1")
            self.assertFalse(replies)
            return result

    def test_only_read_operations(self):
        self.assertEqual(self.check(), "BEFORE1_VND_MATCH")

    def test_expiry_even_after_snapshot(self):
        for failure in range(1, 9):
            with self.assertRaises(ValueError):
                self.check(fail_at=failure)

    def test_wrong_mapping_package_or_apk(self):
        for change in ["reverse", "pm", "sha256sum"]:
            with self.assertRaises(ValueError):
                self.check(changed=change)

    def test_no_device_call_on_bad_step(self):
        with patch.object(subprocess, "run", side_effect=AssertionError), self.assertRaises(ValueError):
            cod.run(self.plan, "submit")

    def test_reference_needs_independent_inputs_before_device_access(self):
        for bad in (None, dict(COLLECTION, collectionId=uid(3)), dict(COLLECTION, token="unexpected")):
            for step in ("reference", "recovered"):
                with patch.object(cod, "Device", side_effect=AssertionError), self.assertRaises(ValueError):
                    cod.run(dict(self.plan, collection=bad), step)

    def test_camera_does_not_attribute_a_foreign_window_transition_to_the_app(self):
        for before, after, expected in [
            ("MAIN_FOCUS", "MAIN_FOCUS", "MAIN_FOCUS"),
            ("MAIN_FOCUS", "OTHER_FOCUS", "FOCUS_CHANGED"),
            ("OTHER_FOCUS", "MAIN_FOCUS", "FOCUS_CHANGED"),
            ("UNKNOWN_FOCUS", "MAIN_FOCUS", "UNKNOWN_FOCUS"),
        ]:
            with patch.object(cod, "Device") as factory:
                device = factory.return_value
                device.focus.side_effect = [before, after]
                device.dump.return_value = photo()[0]
                self.assertEqual(cod.run(self.plan, "camera"), expected + " POD_PANEL_ONLY")
                device.guard.assert_called_once()
                device.dump.assert_called_once()

    def test_evidence_requires_main_focus_on_both_sides_of_the_read(self):
        frames = {
            "assignment": screen()[0],
            "release": cash_screen(("Đã hoàn tất bàn giao tại Station.", "Mã bàn giao: " + uid(2)))[0],
            "review": cash_screen(REVIEW)[0], "confirm": cash_screen(CONFIRM)[0],
            "receipt": reference_screen()[0], "reference": reference_screen()[0],
            "recovered": recovered_screen()[0],
            "delivered1": result_screen(0)[0], "delivered2": result_screen(1)[0],
        }
        for step in cod.PHOTOS:
            frames[step] = photo(int(step[-1]) - 1, step.startswith("after"))[0]
        self.assertEqual(set(frames), set(cod.STEPS) - {"camera"})
        for step, tree in frames.items():
            plan = dict(self.plan, collection=COLLECTION) if step in cod.REFERENCES else self.plan
            for before, after in [("MAIN_FOCUS", "MAIN_FOCUS"), ("OTHER_FOCUS", "MAIN_FOCUS"),
                                  ("MAIN_FOCUS", "OTHER_FOCUS"), ("UNKNOWN_FOCUS", "MAIN_FOCUS"),
                                  ("MAIN_FOCUS", "UNKNOWN_FOCUS")]:
                with self.subTest(step=step, before=before, after=after), patch.object(cod, "Device") as factory:
                    device = factory.return_value
                    device.focus.side_effect = [before, after]
                    device.dump.return_value = tree
                    if before == after == "MAIN_FOCUS":
                        suffix = "_VISIBLE" if step in ("assignment", "release") else (
                            "_VND_MATCH" if step in ("review", "confirm", *cod.PHOTOS) else "_UI_ONLY")
                        self.assertTrue(cod.run(plan, step).endswith(suffix))
                        device.guard.assert_called_once()
                    else:
                        with self.assertRaises(ValueError):
                            cod.run(plan, step)
                    factory.assert_called_once_with(self.plan)
                    self.assertEqual(device.dump.call_count, int(before == "MAIN_FOCUS"))
