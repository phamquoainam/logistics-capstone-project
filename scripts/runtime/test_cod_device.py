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


def node(parent, name="", text=""):
    return SubElement(parent, "node", {"resource-id": cod.PACKAGE + ":id/" + name, "text": text,
                                      "package": cod.PACKAGE, "enabled": "true"})


def screen():
    tree = Element("hierarchy")
    row = node(tree)
    node(row, "delivery-assignment-" + uid(1))
    return tree, node(row, "delivery-full-load")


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


class Frames(TestCase):
    def test_no_app_step_accepts_a_different_expanded_assignment(self):
        for step in cod.STEPS:
            with self.subTest(step=step):
                tree, panel = photo(int(step[-1])-1 if step in cod.PHOTOS else 0, step.startswith("after"))
                load = tree[0][1]
                if step in ("review", "confirm", "receipt", "release"):
                    load.remove(panel)
                    for text in {
                        "release": ["Đã hoàn tất bàn giao tại Station.", "Mã bàn giao: " + uid(2)],
                        "review": ["Số tiền phải thu · 2 kiện", "301.005 VND", "Tiền mặt mô phỏng"],
                        "confirm": ["Xác nhận giao đủ 2 kiện", "301.005 VND",
                                    "Tiền mặt mô phỏng cho cả đơn. Chỉ xác nhận nếu đã nhận đủ tiền."],
                        "receipt": ["Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ."],
                    }[step]:
                        node(load, text=text)
                cod.observe(tree, PAIR, step)
                with self.assertRaises(ValueError):
                    cod.observe(tree, dict(PAIR, assignmentId=uid(9)), step)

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
            tree, panel = photo()
            node(panel, key)
            self.assertEqual(cod.observe(tree, PAIR, "camera"), expected)
            with self.assertRaises(ValueError):
                cod.observe(tree, PAIR, "after1")
        tree = Element("hierarchy")
        node(tree).set("package", "com.android.permissioncontroller")
        self.assertEqual(cod.observe(tree, PAIR, "camera"), "SYSTEM_PERMISSION_WINDOW_ONLY")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "review")

    def test_cash_and_receipt_are_separate(self):
        tree, load = screen()
        for text in ["Số tiền phải thu · 2 kiện", "301.005 VND", "Tiền mặt mô phỏng"]:
            node(load, text=text)
        self.assertEqual(cod.observe(tree, PAIR, "review"), "REVIEW_VND_MATCH")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "receipt")
        with self.assertRaises(ValueError):
            cod.observe(tree, PAIR, "confirm")
        tree, load = screen()
        for text in ["Xác nhận giao đủ 2 kiện", "301.005 VND",
                     "Tiền mặt mô phỏng cho cả đơn. Chỉ xác nhận nếu đã nhận đủ tiền."]:
            node(load, text=text)
        self.assertEqual(cod.observe(tree, PAIR, "confirm"), "CONFIRM_VND_MATCH")
        with self.assertRaises(ValueError):
            cod.observe(tree, dict(PAIR, expectedVnd=301006), "confirm")
        tree, load = screen()
        node(load, text="Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ.")
        self.assertEqual(cod.observe(tree, PAIR, "receipt"), "MATCHED_UI_ONLY")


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
            value = replies.pop(tuple(args[5:]))
            return SimpleNamespace(returncode=0, stdout=b"changed" if changed in args and changed else value)

        with patch.object(Path, "is_file", return_value=True), patch.object(subprocess, "run", fake):
            result = cod.run(self.plan, "before1")
            self.assertFalse(replies)
            return result

    def test_only_read_operations(self):
        self.assertEqual(self.check(), "BEFORE1_VND_MATCH")

    def test_expiry_even_after_snapshot(self):
        for failure in range(1, 7):
            with self.assertRaises(ValueError):
                self.check(fail_at=failure)

    def test_wrong_mapping_package_or_apk(self):
        for change in ["reverse", "pm", "sha256sum"]:
            with self.assertRaises(ValueError):
                self.check(changed=change)

    def test_no_device_call_on_bad_step(self):
        with patch.object(subprocess, "run", side_effect=AssertionError), self.assertRaises(ValueError):
            cod.run(self.plan, "submit")
