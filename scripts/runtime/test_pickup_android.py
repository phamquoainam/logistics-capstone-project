"""Driver contract only. Never opens ADB or creates a READY lease."""
from pathlib import Path
import subprocess
from time import time
from unittest import TestCase
from unittest.mock import Mock, patch
from uuid import UUID
from xml.etree.ElementTree import Element, SubElement, fromstring, tostring

from pickup_android import PickupAndroidUI
from pickup_device import PickupDevice, PickupDeviceError, _CameraPanelHidden


APP = "com.elogistic.shipper.dev"
PERMISSION = "com.android.permissioncontroller"
APK = "/data/app/~~Ab-1==/" + APP + "-x_1==/base.apk"
HASH = "a" * 64
ADB = (str(Path("adb.exe").absolute()), "-P", "5047", "-s", "emulator-5594")
PAIR = {"courier_id": str(UUID(int=1)), "shipment_id": str(UUID(int=2))}


def snapshot(name, *, package=APP, clickable=True, enabled=True, by_id=False, duplicate=False):
    root = Element("hierarchy")
    box = SubElement(root, "node", package=package, bounds="[0,0][720,1280]")
    for _ in range(1 + int(duplicate)):
        parent = SubElement(box, "node", package=package, bounds="[20,40][120,160]",
                            clickable=str(clickable).lower(), enabled=str(enabled).lower())
        SubElement(parent, "node", package=package, enabled="true", bounds="[40,60][100,80]",
                   **{"resource-id" if by_id else "text": name})
    return tostring(root, encoding="utf-8")


def shutter(name, *, ready, disabled_label=False):
    tree = fromstring(snapshot(name, enabled=ready, clickable=ready or not disabled_label))
    if disabled_label:
        tree[0][0][0].set("enabled", "false")
    if ready:
        tree[0][0].set("bounds", "[30,180][170,260]")
    SubElement(tree[0], "node", package=APP, enabled="true", bounds="[20,10][120,30]",
               **{"resource-id": "pickup-camera"})
    return tostring(tree, encoding="utf-8")


class BoundAndroid(TestCase):
    def setUp(self):
        self.live = Mock(return_value=True)
        self.args = dict(adb=ADB, deadline=time() + 300, apk_sha256=HASH.upper(), require_ready=self.live, **PAIR)
        self.ui = PickupAndroidUI(**self.args)
        self.actions = []
        self.frames = []
        self.path = "package:" + APK
        self.digest = HASH + "  " + APK
        self.camera = "android.permission.CAMERA: granted=true"
        self.runner = patch("subprocess.run", side_effect=self.adb).start()
        self.addCleanup(patch.stopall)

    def adb(self, argv, **kwargs):
        self.assertEqual(ADB, tuple(argv[:5]))
        self.assertEqual(argv[5], "shell")
        self.assertIs(kwargs["stderr"], subprocess.DEVNULL)
        args = argv[6:]
        if args == ["pm", "path", APP]:
            out = self.path.encode()
        elif args == ["sha256sum", APK]:
            out = self.digest.encode()
        elif args == ["pidof", APP]:
            out = self.pid
        elif args == ["dumpsys", "package", APP]:
            out = self.camera.encode()
        elif args == ["-tt", "uiautomator", "dump", "/dev/tty"]:
            out = self.frames.pop(0)
        elif args == ["wm", "size"]:
            out = b"Physical size: 1080x2400\nOverride size: 720x1280"
        elif args[0] == "input":
            self.actions.append(args[1:])
            out = b""
        else:
            self.fail("Unexpected ADB operation")
        return Mock(returncode=0, stdout=out)

    def test_restart_proof_requires_the_single_installed_app_process(self):
        self.pid = b"192\n"
        self.assertRaises(PickupDeviceError, self.ui.process_id)
        self.ui.installed()
        self.assertEqual(192, self.ui.process_id())
        for self.pid in (b"", b"0", b"012", b"1 2", b"1\n2", b"-5", b"stale"):
            self.assertRaises(PickupDeviceError, self.ui.process_id)
        self.live.return_value = False
        self.assertRaises(PickupDeviceError, self.ui.process_id)
        self.assertFalse(self.actions)

    def start_collection(self):
        def uid(number):
            return str(UUID(int=number))

        assigned = dict(courier=PAIR["courier_id"], shipment=PAIR["shipment_id"],
                        station=dict(id=uid(3), version=1), request=dict(id=uid(4), version=1),
                        assignment=dict(id=uid(5), version=1), parcels=[uid(6), uid(7)])
        never = Mock(side_effect=AssertionError("unexpected capture or confirmation"))
        client = PickupDevice(self.ui, assigned, self.ui.until, never, never)
        self.assertRaises(PickupDeviceError, client.collectOnDevice, assigned, self.ui.until)
        never.assert_not_called()

    def test_controller_starts_fresh_driver_and_checks_apk_before_first_navigation(self):
        # Stop at an ambiguous second control, before entering any assignment.
        self.frames = [snapshot("tab-home", by_id=True), snapshot("Lấy hàng", duplicate=True)]
        self.start_collection()
        self.assertEqual([["tap", "70", "100"]], self.actions)
        self.assertEqual(["pm", "sha256sum", "-tt", "input", "-tt"],
                         [call.args[0][6] for call in self.runner.call_args_list])

    def test_controller_cannot_bootstrap_without_ready_or_with_wrong_apk(self):
        self.live.return_value = False
        self.start_collection()
        self.runner.assert_not_called()
        self.live.return_value = True
        self.digest = "b" * 64 + "  " + APK
        self.start_collection()
        self.assertEqual(["pm", "sha256sum"], [call.args[0][6] for call in self.runner.call_args_list])
        self.assertEqual([], self.actions)

    def test_controller_rechecks_preverified_apk_and_revocation_before_navigation(self):
        self.ui.installed()
        self.runner.reset_mock()
        self.live.side_effect = lambda: self.runner.call_count < 2
        self.start_collection()
        self.assertEqual(["pm", "sha256sum"], [call.args[0][6] for call in self.runner.call_args_list])
        self.assertEqual([], self.actions)
        self.live.side_effect = None
        self.assertRaises(PickupDeviceError, self.ui.dump)

    def test_requires_exact_apk_before_first_snapshot_and_after_failed_recheck(self):
        self.assertRaises(PickupDeviceError, self.ui.dump)
        self.runner.assert_not_called()
        self.ui.installed()
        self.digest = "b" * 64 + "  " + APK
        self.assertRaises(PickupDeviceError, self.ui.installed)
        self.assertRaises(PickupDeviceError, self.ui.dump)
        self.assertEqual(self.actions, [])

    def test_rejects_multiple_packages_wrong_app_and_shell_metacharacters(self):
        for path in [APK + "\npackage:" + APK, APK.replace(".dev", ".other"), APK.replace("x_1", "x;1")]:
            self.path = "package:" + path
            self.assertRaises(PickupDeviceError, self.ui.installed)
        self.assertEqual(3, self.runner.call_count)

    def test_only_explicit_current_approval_on_the_same_device(self):
        for value in [None, False, 1, "true"]:
            self.live.return_value = value
            self.assertRaises(PickupDeviceError, self.ui.installed)
        self.live.side_effect = RuntimeError("private")
        with self.assertRaises(PickupDeviceError) as error:
            self.ui.installed()
        self.assertNotIn("private", str(error.exception))
        self.live.side_effect = None
        self.live.return_value = True
        self.ui.pickup_adb = (*ADB[:4], "emulator-5596")
        self.assertRaises(PickupDeviceError, self.ui.installed)
        self.runner.assert_not_called()

    def test_monotonic_expiry_stops_even_when_wall_clock_is_behind(self):
        with patch("pickup_android.monotonic", return_value=self.ui._stop):
            self.assertRaises(PickupDeviceError, self.ui.installed)
        self.runner.assert_not_called()

    def test_clickable_parent_and_current_viewport_used_only_for_pickup(self):
        self.ui.installed()
        name = "pickup-task-" + str(UUID(int=9))
        self.frames = [snapshot("Lấy hàng"), snapshot(name, by_id=True), snapshot("Đã quét 1/2 kiện")]
        self.ui.tap("Lấy hàng")
        self.ui.tap(name)
        self.ui.scroll(top=True)
        self.assertEqual([["tap", "70", "100"], ["tap", "70", "100"],
                          ["swipe", "360", "435", "360", "998", "300"]], self.actions)

    def test_pickup_tab_uses_one_clickable_parent_with_the_same_label(self):
        name = "Lấy hàng"
        tree = fromstring(snapshot(name))
        button = tree[0][0]
        button.set("content-desc", name)
        button[0].set("clickable", "false")
        self.frames.append(tostring(tree, encoding="utf-8"))
        self.ui.installed()
        self.ui.tap(name)
        self.assertEqual([["tap", "70", "100"]], self.actions)

    def test_pickup_tab_rejects_a_label_outside_the_matching_button(self):
        name = "Lấy hàng"
        tree = fromstring(snapshot(name))
        button = tree[0][0]
        button.set("content-desc", name)
        button[0].set("clickable", "false")
        button[0].set("bounds", "[40,60][130,80]")
        self.frames.append(tostring(tree, encoding="utf-8"))
        self.ui.installed()
        with self.assertRaises(PickupDeviceError):
            self.ui.tap(name)
        self.assertEqual([], self.actions)

    def test_pickup_tab_rejects_a_separate_matching_label_and_two_clickable_nodes(self):
        name = "Lấy hàng"
        for nested in (False, True):
            with self.subTest(nested=nested):
                tree = fromstring(snapshot(name))
                button = tree[0][0]
                button.set("content-desc", name)
                label = button[0]
                if nested:
                    label.set("clickable", "true")
                else:
                    button.remove(label)
                    tree[0].append(label)
                self.frames.append(tostring(tree, encoding="utf-8"))
                self.ui.installed()
                with self.assertRaises(PickupDeviceError):
                    self.ui.tap(name)
                self.assertEqual([], self.actions)

    def test_visible_sync_text_alone_cannot_select_one_of_multiple_queued_labels(self):
        self.ui.installed()
        self.frames = [snapshot("Kiểm tra và đồng bộ")]
        self.assertRaises(PickupDeviceError, self.ui.tap, "Kiểm tra và đồng bộ")
        self.assertEqual([], self.actions)

    def test_only_the_single_pending_control_can_start_sync(self):
        self.ui.installed()
        frame = fromstring(snapshot("Kiểm tra và đồng bộ"))
        frame[0][0].set("resource-id", APP + ":id/pickup-sync-single")
        self.frames = [tostring(frame, encoding="utf-8")]
        self.ui.tap("Kiểm tra và đồng bộ")
        self.assertEqual([["tap", "70", "100"]], self.actions)

    def test_single_sync_accepts_the_current_accessibility_label(self):
        self.ui.installed()
        frame = fromstring(snapshot("unused"))
        button = frame[0][0]
        button.remove(button[0])
        button.set("resource-id", APP + ":id/pickup-sync-single")
        button.set("content-desc", "Kiểm tra và đồng bộ, lượt quét 1")
        self.assertIs(self.ui.find(frame, "Kiểm tra và đồng bộ"), button)
        self.frames = [tostring(frame, encoding="utf-8")]
        self.ui.tap("Kiểm tra và đồng bộ")
        self.assertEqual([["tap", "70", "100"]], self.actions)

    def test_single_sync_rejects_wrong_ordinal_conflict_and_duplicate(self):
        self.ui.installed()
        for description in ("Kiểm tra và đồng bộ, lượt quét 2", "Tra biên nhận gốc, lượt quét 1"):
            frame = fromstring(snapshot("Kiểm tra và đồng bộ"))
            button = frame[0][0]
            button.set("resource-id", APP + ":id/pickup-sync-single")
            button.set("content-desc", description)
            self.frames = [tostring(frame, encoding="utf-8")]
            self.assertRaises(PickupDeviceError, self.ui.tap, "Kiểm tra và đồng bộ")
        frame = fromstring(snapshot("unused", duplicate=True))
        for button in frame[0]:
            button.set("resource-id", APP + ":id/pickup-sync-single")
            button.set("content-desc", "Kiểm tra và đồng bộ, lượt quét 1")
        self.frames = [tostring(frame, encoding="utf-8")]
        self.assertRaises(PickupDeviceError, self.ui.tap, "Kiểm tra và đồng bộ")
        self.assertEqual([], self.actions)

    def test_single_sync_rejects_disabled_and_ambiguous_buttons(self):
        self.ui.installed()
        for attribute in ("enabled", "clickable"):
            frame = fromstring(snapshot("Kiểm tra và đồng bộ"))
            button = frame[0][0]
            button.set("resource-id", APP + ":id/pickup-sync-single")
            button.set("content-desc", "Kiểm tra và đồng bộ, lượt quét 1")
            button.set(attribute, "false")
            self.frames = [tostring(frame, encoding="utf-8")]
            self.assertRaises(PickupDeviceError, self.ui.tap, "Kiểm tra và đồng bộ")
        self.assertEqual([], self.actions)

    def test_no_collection_login_permission_or_ambiguous_tap(self):
        self.ui.installed()
        for name in ["Xác nhận đã lấy", "Đăng nhập", "permission_allow_one_time_button", "pickup-task-invalid"]:
            self.assertRaises(PickupDeviceError, self.ui.tap, name)
        self.frames = [snapshot("Chụp để đọc mã", duplicate=True), snapshot("Chụp để đọc mã", enabled=False),
                       snapshot("Lấy hàng", package=PERMISSION)]
        self.assertRaises(PickupDeviceError, self.ui.tap, "Chụp để đọc mã")
        self.assertRaises(PickupDeviceError, self.ui.tap, "Chụp để đọc mã")
        self.assertRaises(PickupDeviceError, self.ui.scroll)
        self.assertEqual([], self.actions)

    def test_revocation_after_snapshot_fails_before_input(self):
        self.ui.installed()
        self.frames = [snapshot("Quét nhãn lấy hàng")]
        self.live.side_effect = [True, True, False]
        self.assertRaises(PickupDeviceError, self.ui.tap, "Quét nhãn lấy hàng")
        self.assertEqual([], self.actions)

    def test_real_mixin_chain_observes_actor_permission_without_tapping_it(self):
        self.ui.installed()
        self.frames = [snapshot(PERMISSION + ":id/permission_allow_one_time_button",
                                by_id=True, package=PERMISSION), snapshot("Tải lại danh sách lấy hàng")]
        self.assertRaises(_CameraPanelHidden, self.ui.camera_permission, "pickup-camera")
        self.frames = [snapshot("pickup-camera", by_id=True)]
        self.ui.camera_permission("pickup-camera")
        self.assertEqual([], self.actions)

    def test_immediately_ready_shutter_must_belong_to_pickup_in_the_action_frame(self):
        self.ui.installed()
        name = "Chụp để đọc mã"
        release = fromstring(shutter(name, ready=True))
        release[0][-1].set("resource-id", "delivery-release-camera")
        mixed = fromstring(shutter(name, ready=True))
        mixed[0].append(release[0][-1])
        covered = fromstring(shutter(name, ready=True))
        SubElement(covered[0], "node", package=PERMISSION)
        for kind, other in (("absent", snapshot(name)), ("release", tostring(release)),
                            ("mixed", tostring(mixed)), ("permission", tostring(covered))):
            with self.subTest(kind=kind):
                self.frames = [shutter(name, ready=True), other]
                self.ui.wait("pickup-camera")
                self.assertRaises(PickupDeviceError, self.ui.tap, name, scroll=True)
                self.assertEqual([], self.frames)
        self.assertEqual([], self.actions)
        for label in (name, "Đọc mã và lưu chờ gửi"):
            self.frames = [shutter(label, ready=True)]
            self.ui.tap(label, scroll=True)
        self.assertEqual([["tap", "100", "220"]] * 2, self.actions)

    @patch("pickup_android.sleep")
    def test_waits_for_camera_ready_and_uses_only_fresh_enabled_bounds(self, pause):
        self.ui.installed()
        for name in ("Chụp để đọc mã", "Đọc mã và lưu chờ gửi"):
            self.frames = [shutter(name, ready=False), shutter(name, ready=False, disabled_label=True),
                           shutter(name, ready=True)]
            self.ui.tap(name, scroll=True)
            self.assertEqual([], self.frames)
        self.assertEqual([["tap", "100", "220"]] * 2, self.actions)
        self.assertEqual(4, pause.call_count)

    @patch("pickup_android.sleep")
    def test_no_input_if_camera_or_shutter_changes_during_warmup(self, pause):
        self.ui.installed()
        name = "Chụp để đọc mã"
        for changed in (snapshot(name), shutter("Đọc mã và lưu chờ gửi", ready=True),
                        snapshot(name, duplicate=True), snapshot(name, package=PERMISSION)):
            self.frames = [shutter(name, ready=False), changed]
            self.assertRaises(PickupDeviceError, self.ui.tap, name, scroll=True)
            self.assertEqual([], self.frames)
        self.assertEqual(4, pause.call_count)
        self.assertEqual([], self.actions)

    @patch("pickup_android.sleep")
    def test_revocation_during_camera_warmup_stops_before_any_input(self, pause):
        self.ui.installed()
        name = "Chụp để đọc mã"
        self.frames = [shutter(name, ready=False), shutter(name, ready=True)]
        pause.side_effect = lambda _: setattr(self.live, "return_value", False)
        self.assertRaises(PickupDeviceError, self.ui.tap, name, scroll=True)
        pause.assert_called_once()
        self.assertEqual(1, len(self.frames))
        self.assertEqual([], self.actions)

    def test_no_retry_after_lost_shutter_input(self):
        self.ui.installed()
        self.frames = [shutter("Chụp để đọc mã", ready=True)]
        def interrupted(args, **kwargs):
            if args[6] == "input":
                self.actions.append(args[7:])
                raise subprocess.TimeoutExpired("private", 1)
            return self.adb(args, **kwargs)
        self.runner.side_effect = interrupted
        self.assertRaises(PickupDeviceError, self.ui.tap, "Chụp để đọc mã")
        self.assertEqual([["tap", "100", "220"]], self.actions)
