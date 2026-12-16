"""Driver contract only. Never opens ADB or creates a READY lease."""
from pathlib import Path
import subprocess
from time import time
from unittest import TestCase
from unittest.mock import Mock, patch
from uuid import UUID
from xml.etree.ElementTree import Element, SubElement, tostring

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

    def test_no_retry_after_lost_shutter_input(self):
        self.ui.installed()
        self.frames = [snapshot("Chụp để đọc mã")]
        def interrupted(args, **kwargs):
            if args[6] == "input":
                self.actions.append(args[7:])
                raise subprocess.TimeoutExpired("private", 1)
            return self.adb(args, **kwargs)
        self.runner.side_effect = interrupted
        self.assertRaises(PickupDeviceError, self.ui.tap, "Chụp để đọc mã")
        self.assertEqual([["tap", "70", "100"]], self.actions)
