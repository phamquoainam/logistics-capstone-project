"""Offline contract tests only. No Android, credentials or live acceptance."""
from contextlib import contextmanager
from time import time
from unittest import TestCase
from unittest.mock import Mock, patch
from uuid import UUID
from xml.etree.ElementTree import Element, SubElement

import pickup_device as device


def uid(n):
    return str(UUID(int=n))


def assigned():
    return dict(station=dict(id=uid(2), version=3), request=dict(id=uid(3), version=1),
                assignment=dict(id=uid(1), version=2), courier=uid(6), shipment=uid(7),
                parcels=[uid(4), uid(5)])


START = "2026-12-16T03:01:00.000987123Z"
END = "2026-12-16T03:05:00.112233Z"
DETAIL = "pickup-reconcile-" + uid(1)


def node(key, text=""):
    return {"resource-id": key, "text": text, "package": "com.elogistic.shipper.dev"}


def card(received=False):
    row = Element("node", node("pickup-handover-row"))
    for name, text in [
        ("pickup-reference", "Phân công " + uid(1) + " · v2"),
        ("pickup-parcel", "Kiện 1 · " + uid(5)),
        ("pickup-parcel", "Kiện 2 · " + uid(4)),
        (DETAIL, ""),
        ("pickup-station", "Mã trạm " + uid(2)),
        ("pickup-collected", "Lấy hàng " + START),
    ]:
        SubElement(row, "node", node(name, text))
    if received:
        SubElement(row, "node", node("pickup-receipt", "Biên nhận " + uid(11)))
        SubElement(row, "node", node("pickup-received", "Trạm nhận " + END))
    else:
        SubElement(row, "node", node("pickup-waiting", "Chưa có biên nhận của trạm"))
    return row


class SnapshotContract(TestCase):
    def setUp(self):
        self.ui = device.MemorySnapshots()
        self.ui.guard = Mock()
        self.ui.pickup_adb = ("adb", "-P", "1234", "-s", "emulator-5554")

    @patch("pickup_device.subprocess.run")
    def test_terminal_only_and_guarded(self, run):
        run.return_value = Mock(returncode=0, stdout=(
            b"<hierarchy><node package='com.elogistic.shipper.dev'/></hierarchy>\r\n"
            b"UI hierarchy dumped to: /dev/tty"))
        self.assertEqual(self.ui.dump().tag, "hierarchy")
        self.assertEqual(self.ui.guard.call_count, 2)
        self.assertEqual(run.call_args.args[0], [*self.ui.pickup_adb, "shell", "-tt", "uiautomator", "dump", "/dev/tty"])

    @patch("pickup_device.subprocess.run")
    def test_no_file_fallback_or_leaked_snapshot(self, run):
        for raw in [b"<hierarchy>private", b"<hierarchy><node package='other.app'/></hierarchy>",
                    b"<hierarchy>private<node></hierarchy>", b"<!DOCTYPE test><hierarchy></hierarchy>"]:
            run.return_value = Mock(returncode=0, stdout=raw)
            with self.assertRaises(device.PickupDeviceError) as result:
                self.ui.dump()
            self.assertNotIn("private", str(result.exception))
        self.assertEqual(run.call_count, 4)

    @patch("pickup_device.subprocess.run")
    def test_different_emulator_cannot_supply_permission_after_snapshot(self, run):
        run.return_value = Mock(returncode=0, stdout=(
            b"<hierarchy><node package='com.elogistic.shipper.dev'/></hierarchy>"))
        self.ui.dump()
        self.ui.pickup_adb = (*self.ui.pickup_adb[:4], "emulator-5594")
        self.assertRaises(device.PickupDeviceError, self.ui._camera_granted)
        self.assertEqual(run.call_count, 1)

    @patch("pickup_device.subprocess.run")
    def test_privacy_return_requires_a_real_prompt_and_unambiguous_camera_grant(self, run):
        class BoundUI:
            def camera_permission(self, camera_id):
                self.dump()
                self.dump()

        class Reader(device.MemorySnapshots, BoundUI):
            pass

        reader = Reader()
        reader.pickup_adb = self.ui.pickup_adb
        reader.guard = Mock()
        reader.find = lambda tree, name: next((n for n in tree.iter("node") if n.get("text") == name), None)
        dialog = Mock(returncode=0, stdout=(
            b'<hierarchy><node package="com.android.permissioncontroller" '
            b'resource-id="com.android.permissioncontroller:id/permission_allow_foreground_only_button"/></hierarchy>'))
        hidden = Mock(returncode=0, stdout=(
            '<hierarchy><node package="com.elogistic.shipper.dev" text="Tải lại danh sách lấy hàng"/></hierarchy>'.encode()))
        grant = b"    android.permission.CAMERA: granted=true, flags=[ USER_SET ]\r\n"
        for permission, accepted in [(grant, True), (grant.replace(b"true", b"false"), False),
                                     (b"", False), (grant * 2, False)]:
            with self.subTest(granted=accepted):
                run.side_effect = [dialog, hidden, Mock(returncode=0, stdout=permission)]
                with self.assertRaises(device.PickupDeviceError) as result:
                    reader.camera_permission("pickup-camera")
                self.assertEqual(isinstance(result.exception, device._CameraPanelHidden), accepted)
                self.assertEqual(run.call_args.args[0], [*reader.pickup_adb, "shell", "dumpsys", "package",
                                                        "com.elogistic.shipper.dev"])
        run.side_effect = [hidden, hidden]
        reader.camera_permission("pickup-camera")
        self.assertFalse(reader._watch_permission)


class DeviceContract(TestCase):
    def setUp(self):
        self.item = assigned()
        self.end = time() + 300
        self.ui = Mock(data={"courierId": uid(6), "shipmentId": uid(7)}, until=self.end, memory_only=True)
        self.ui.find.side_effect = lambda tree, key: tree if key == "Chọn trạm bàn giao" else None
        self.ui.dump.side_effect = [Element("hierarchy"), card(), card(True)]
        self.labels, self.actor = Mock(), Mock()
        self.client = device.PickupDevice(self.ui, self.item, self.end, self.labels, self.actor)

    def collect(self):
        self.client.collectOnDevice(self.item, self.end)

    def read(self):
        return self.client.refreshOnDevice(self.item, self.end)

    def reconnect(self, *snapshots, verify_restart=False):
        self.transitions = []

        @contextmanager
        def offline(deadline):
            self.assertEqual(deadline, self.end)
            self.transitions.append("disconnected")
            try:
                yield
            finally:
                self.transitions.append("restored")

        self.ui.dump.side_effect = snapshots
        self.client = device.PickupDevice(self.ui, self.item, self.end, self.labels, self.actor,
                                           offline_window=offline, verify_restart=verify_restart)

    def queue(self, recorded=False):
        tree = Element("hierarchy")
        for label in ["Lượt quét 1/1", "Số lần đối soát " + ("1" if recorded else "0"),
                      "Máy chủ đã ghi nhận quét lúc 12:00:00" if recorded else "Máy chủ đã phản hồi lúc 11:59:59 theo giờ thiết bị."]:
            SubElement(tree, "node", node("", label))
        if not recorded:
            SubElement(tree, "node", node("", "Chờ đồng bộ · Máy chủ chưa xác nhận."))
        return tree

    def test_reconnect_requires_a_single_pending_label_then_server_ack_and_reload(self):
        self.reconnect(self.queue(), self.queue(True))
        self.collect()
        self.assertEqual(["disconnected", "restored"], self.transitions)
        self.assertEqual([c.args[0] for c in self.labels.call_args_list], [uid(4), uid(5)])
        taps = [c.args[0] for c in self.ui.tap.call_args_list]
        self.assertEqual(taps.count("Chụp để đọc mã"), 1)
        self.assertEqual(taps.count("Đọc mã và lưu chờ gửi"), 1)
        self.assertEqual(taps.count("Kiểm tra kết nối"), 2)
        self.assertEqual(taps.count("Kiểm tra và đồng bộ"), 1)
        self.assertEqual(taps[-2:], ["Tải lại lịch lấy hàng", "pickup-task-" + uid(1)])
        self.assertEqual(self.ui.installed.call_count, 2)
        self.actor.assert_called_once_with(self.end)
        self.assertRaises(device.PickupDeviceError, self.collect)

    def test_restart_proves_a_new_process_and_reopens_only_one_pending_scan(self):
        self.reconnect(self.queue(), self.queue(True), verify_restart=True)
        self.ui.process_id.side_effect = [110, 201, 201]
        self.collect()
        self.assertEqual(self.transitions, ["disconnected", "restored"])
        self.assertEqual(self.ui.process_id.call_count, 3)
        taps = [c.args[0] for c in self.ui.tap.call_args_list]
        self.assertEqual(taps[taps.index("Kiểm tra kết nối")+1:][:5],
                         ["tab-home", "Lấy hàng", "Hàng đợi quét nhãn", "Kiểm tra kết nối", "Kiểm tra và đồng bộ"])
        self.assertEqual(taps.count("Đọc mã và lưu chờ gửi"), 1)
        self.assertEqual(taps.count("Kiểm tra và đồng bộ"), 1)
        self.actor.assert_called_once_with(self.end)

    def test_no_sync_if_restart_unverified_or_process_changes_after_reopening(self):
        for processes in ([110, 110], [110, 201, 202], [110, device.PickupDeviceError("expired")]):
            with self.subTest(processes=processes):
                self.ui.reset_mock()
                self.reconnect(self.queue(), self.queue(True), verify_restart=True)
                self.ui.process_id.side_effect = processes
                self.assertRaises(device.PickupDeviceError, self.collect)
                self.assertEqual(self.transitions, ["disconnected", "restored"])
                self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
                self.actor.assert_not_called()
                self.assertRaises(device.PickupDeviceError, self.collect)

    def test_courier_change_after_restart_stops_before_queue_access(self):
        self.reconnect(self.queue(), self.queue(True), verify_restart=True)
        def switch_account():
            if self.transitions == ["disconnected", "restored"]:
                self.ui.data["courierId"] = uid(77)
                return 201
            return 110
        self.ui.process_id.side_effect = switch_account
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertEqual(self.transitions, ["disconnected", "restored"])
        self.assertEqual(self.ui.tap.call_args.args[0], "Kiểm tra kết nối")
        self.actor.assert_not_called()

    def test_restart_rejects_a_second_pending_label_before_sync(self):
        pending = self.queue()
        pending[0].set("text", "Lượt quét 1/2")
        self.reconnect(pending, verify_restart=True)
        self.ui.process_id.side_effect = [110, 201]
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_restart_requires_an_offline_window(self):
        self.assertRaises(device.PickupDeviceError, device.PickupDevice, self.ui, self.item, self.end,
                          self.labels, self.actor, verify_restart=True)

    def test_reconnect_never_touches_an_existing_queue(self):
        self.reconnect()
        self.ui.wait.side_effect = TimeoutError
        self.assertRaises(TimeoutError, self.collect)
        self.assertEqual(self.transitions, [])
        self.labels.assert_not_called()
        self.actor.assert_not_called()

    def test_interruption_inside_offline_window_restores_and_prevents_retry(self):
        self.reconnect()
        def interrupt(name, **_):
            if name == "Đọc mã và lưu chờ gửi":
                raise TimeoutError
        self.ui.tap.side_effect = interrupt
        self.assertRaises(TimeoutError, self.collect)
        self.assertEqual(["disconnected", "restored"], self.transitions)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.actor.assert_not_called()

    def test_offscreen_operation_blocks_first_sync(self):
        pending = self.queue()
        pending[0].set("text", "Lượt quét 1/2")
        self.reconnect(pending)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_ack_with_an_offscreen_operation_cannot_reach_collection(self):
        ack = self.queue(True)
        ack[0].set("text", "Lượt quét 1/2")
        self.reconnect(self.queue(), ack)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.actor.assert_not_called()

    def test_multiple_operations_block_first_sync(self):
        pending = self.queue()
        SubElement(pending, "node", node("", "Lượt quét 2"))
        self.reconnect(pending)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_ambiguous_pending_and_recorded_view_stops_before_sync(self):
        pending = self.queue()
        SubElement(pending, "node", node("", "Máy chủ đã ghi nhận quét lúc 12:00:00"))
        self.reconnect(pending)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_invalid_ack_time_cannot_reach_collection(self):
        ack = self.queue(True)
        ack[2].set("text", "Máy chủ đã ghi nhận quét lúc Invalid Date")
        self.reconnect(self.queue(), ack)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.actor.assert_not_called()

    def test_late_snapshot_cannot_authorize_sync(self):
        self.reconnect(self.queue())
        with patch("pickup_device.monotonic", return_value=1) as clock:
            def late():
                clock.return_value = 27
                return self.queue()
            self.ui.dump.side_effect = late
            self.assertRaisesRegex(device.PickupDeviceError, "SYNC_NOT_VERIFIED",
                                   self.client._queue_snapshot, recorded=False)
        self.ui.tap.assert_not_called()
        self.actor.assert_not_called()

    def test_ack_from_another_attempt_cannot_reach_collection(self):
        ack = self.queue(True)
        ack[1].set("text", "Số lần đối soát 2")
        self.reconnect(self.queue(), ack)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertEqual([c.args[0] for c in self.ui.tap.call_args_list].count("Kiểm tra và đồng bộ"), 1)
        self.actor.assert_not_called()

    def test_revoked_authority_after_connectivity_probe_stops_before_sync(self):
        def revoked():
            self.ui.guard.side_effect = RuntimeError("CLOSED")
            return self.queue()
        self.reconnect()
        self.ui.dump.side_effect = revoked
        self.assertRaisesRegex(RuntimeError, "CLOSED", self.collect)
        self.assertNotIn("Kiểm tra và đồng bộ", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_exact_pair_and_two_distinct_reads(self):
        self.collect()
        self.assertEqual([c.args for c in self.labels.call_args_list], [(uid(4), self.end), (uid(5), self.end)])
        self.actor.assert_called_once_with(self.end)
        expected = dict(assignmentId=uid(1), assignmentVersion=2, parcelIds=[uid(5), uid(4)],
                        collectedAt=START, stationId=uid(2), receivedAt=None, receiptId=None)
        self.assertEqual(self.read(), expected)
        self.item["parcels"].reverse()
        self.assertEqual(self.read(), dict(expected, receiptId=uid(11), receivedAt=END))
        taps = [c.args[0] for c in self.ui.tap.call_args_list]
        self.assertEqual(taps, ["tab-home", "Lấy hàng", "pickup-task-" + uid(1)]
                         + ["Quét nhãn lấy hàng", "Chụp để đọc mã", "Tiếp tục đối chiếu kiện"] * 2
                         + ["pickup-handovers", "pickup-station-" + uid(2), DETAIL, "pickup-open-received", DETAIL])
        self.assertEqual(self.ui.installed.call_count, 3)
        self.assertRaises(device.PickupDeviceError, self.read)
        self.assertRaises(device.PickupDeviceError, self.collect)

    def test_binding_checked_before_first_tap(self):
        for key in ["assignment", "request", "station", "parcels", "courier", "shipment"]:
            changed = assigned()
            if key == "parcels":
                changed[key] = [uid(4), uid(4)]
            elif type(changed[key]) is dict:
                changed[key]["version"] += 1
            else:
                changed[key] = uid(12)
            with self.subTest(key=key):
                self.assertRaises(device.PickupDeviceError, self.client.collectOnDevice, changed, self.end)
        self.assertRaises(device.PickupDeviceError, self.client.collectOnDevice, self.item, self.end + 1)
        self.assertRaises(device.PickupDeviceError, self.read)
        self.ui.tap.assert_not_called()

    def test_permission_blur_reopens_only_the_same_unscanned_pair_before_capture(self):
        self.ui.camera_permission.side_effect = [device._CameraPanelHidden(), None]
        self.collect()
        taps = [call.args[0] for call in self.ui.tap.call_args_list]
        self.assertEqual(taps[3:8], ["Quét nhãn lấy hàng", "Tải lại danh sách lấy hàng",
                                     "pickup-task-" + uid(1), "Quét nhãn lấy hàng", "Chụp để đọc mã"])
        self.assertEqual(taps.count("Chụp để đọc mã"), 2)
        self.assertEqual(self.ui.installed.call_count, 2)
        self.assertEqual(self.labels.call_count, 2)
        self.actor.assert_called_once_with(self.end)

    def test_changed_assignment_after_camera_permission_blocks_capture(self):
        self.ui.camera_permission.side_effect = device._CameraPanelHidden
        def changed(name, **_):
            if name.startswith("Phân công ") and self.ui.installed.call_count == 2:
                raise TimeoutError
        self.ui.wait.side_effect = changed
        self.assertRaises(TimeoutError, self.collect)
        self.assertNotIn("Chụp để đọc mã", [c.args[0] for c in self.ui.tap.call_args_list])
        self.actor.assert_not_called()

    def test_no_permission_recovery_after_a_scan(self):
        self.ui.camera_permission.side_effect = [None, device._CameraPanelHidden()]
        self.assertRaises(device.PickupDeviceError, self.collect)
        taps = [call.args[0] for call in self.ui.tap.call_args_list]
        self.assertNotIn("Tải lại danh sách lấy hàng", taps)
        self.assertEqual(taps.count("Chụp để đọc mã"), 1)
        self.actor.assert_not_called()

    def test_expiry_or_replaced_courier_blocks_first_scan(self):
        self.assertRaises(device.PickupDeviceError, device.PickupDevice, self.ui, self.item, time() - 2,
                          self.labels, self.actor)
        self.ui.data["courierId"] = uid(9)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.labels.assert_not_called()

    def test_never_use_legacy_persistent_snapshot_driver(self):
        del self.ui.memory_only
        self.assertRaises(device.PickupDeviceError, device.PickupDevice, self.ui, self.item, self.end,
                          self.labels, self.actor)
        self.ui.dump.assert_not_called()

    def test_changed_apk_stops_before_tap(self):
        self.ui.installed.side_effect = RuntimeError("INSTALLED_APK_CHANGED")
        self.assertRaisesRegex(RuntimeError, "APK_CHANGED", self.collect)
        self.ui.tap.assert_not_called()

    def test_revocation_between_label_and_camera(self):
        def revoke(*_):
            self.ui.guard.side_effect = RuntimeError("CLOSED")
        self.labels.side_effect = revoke
        self.assertRaisesRegex(RuntimeError, "CLOSED", self.collect)
        self.ui.camera_permission.assert_not_called()
        self.actor.assert_not_called()

    def test_no_repeat_after_lost_scan_receipt(self):
        def wait(key, **_):
            if key == "Đã ghi nhận quét kiện":
                raise TimeoutError
        self.ui.wait.side_effect = wait
        self.assertRaises(TimeoutError, self.collect)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.labels.assert_called_once()
        self.actor.assert_not_called()

    def test_no_repeat_after_collection_interruption(self):
        self.actor.side_effect = TimeoutError
        self.assertRaises(TimeoutError, self.collect)
        self.assertRaises(device.PickupDeviceError, self.collect)
        self.assertRaises(device.PickupDeviceError, self.read)
        self.actor.assert_called_once()

    def test_reject_cross_card_or_missing_data(self):
        for key in ["pickup-reference", "pickup-station", "pickup-collected", "pickup-parcel",
                    "pickup-receipt", "pickup-received"]:
            row = card(True)
            misplaced = device.nodes(row, key)[0]
            row.remove(misplaced)
            with self.subTest(key=key):
                self.assertRaises(device.PickupDeviceError, device.read_handover, row, True)
        self.collect()
        tree = Element("hierarchy")
        tree.extend([card(), card()])
        self.ui.dump.side_effect = [tree, tree]
        self.assertRaises(device.PickupDeviceError, self.read)

    def test_reject_ambiguous_or_foreign_values(self):
        for key, attr, value in [
            ("pickup-reference", "text", "Phân công " + uid(1) + " · v02"),
            ("pickup-station", "package", "other.app"),
            ("pickup-parcel", "text", "Kiện 1 · " + uid(4)),
            ("pickup-receipt", "text", "Biên nhận " + uid(0)),
            ("pickup-received", "text", "Trạm nhận 2026-12-16T03:01:00.000987122Z"),
            ("pickup-collected", "text", "Lấy hàng 2026-02-30T03:01:00Z"),
        ]:
            row = card(True)
            device.nodes(row, key)[0].set(attr, value)
            with self.subTest(value=value):
                self.assertRaises(device.PickupDeviceError, device.read_handover, row, True)
        self.assertRaises(device.PickupDeviceError, device.read_handover, card(True), False)
        self.assertRaises(device.PickupDeviceError, device.read_handover, card(), True)

    def test_stop_on_changed_station_or_parcel(self):
        for key, value in [("pickup-station", "Mã trạm " + uid(42)), ("pickup-parcel", "Kiện 1 · " + uid(42)),
                           ("pickup-reference", "Phân công " + uid(1) + " · v3")]:
            row = card()
            device.nodes(row, key)[0].set("text", value)
            self.ui.dump.side_effect = [row, row]
            client = device.PickupDevice(self.ui, self.item, self.end, self.labels, self.actor)
            client.collectOnDevice(self.item, self.end)
            with self.subTest(key=key):
                self.assertRaises(device.PickupDeviceError, client.refreshOnDevice, self.item, self.end)

    def test_receipt_must_belong_to_original_collection(self):
        self.collect()
        row = card(True)
        device.nodes(row, "pickup-collected")[0].set("text", "Lấy hàng " + START.replace("123Z", "124Z"))
        self.ui.dump.side_effect = [row, card(), row]
        self.read()
        self.assertRaises(device.PickupDeviceError, self.read)
