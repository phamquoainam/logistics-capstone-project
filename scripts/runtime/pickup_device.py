"""LOCAL/TEST PickupNativeHttpsRuntime.Journey client for the existing bound Android UI.

The caller owns the READY lease, authenticated Courier, memory-only UI snapshots,
original Booking label presentation and physical collection decision. No standalone entry point,
credentials, network commands, generated labels, authority or business writes.

The optional offline_window(deadline) context is for an isolated device with an
empty queue. The caller must restore connectivity on every exit. Only the second
of two original labels is queued. Collection still requires the actor's decision.
"""
from datetime import datetime
from time import monotonic, sleep, time
from uuid import UUID
import re
import subprocess
import xml.etree.ElementTree as ET


class PickupDeviceError(RuntimeError):
    pass


class _CameraPanelHidden(PickupDeviceError):
    """The Android permission dialog closed onto the privacy screen."""


def require(condition):
    if not condition:
        raise PickupDeviceError("PICKUP_DEVICE_STATE_MISMATCH")


class MemorySnapshots:
    """Mix in before the bound UI class. pickup_adb must use its exact SDK, port and emulator."""
    memory_only = True

    def _device(self):
        adb = tuple(self.pickup_adb)
        require(len(adb) == 5 and adb[1] == "-P" and adb[3] == "-s"
                and re.fullmatch(r"[1-9][0-9]{0,4}", adb[2]) and int(adb[2]) <= 65535
                and re.fullmatch(r"emulator-[0-9]+", adb[4]))
        require(adb == getattr(self, "_bound_pickup_adb", adb))
        self._bound_pickup_adb = adb
        return adb

    def camera_permission(self, camera_id=None):
        # Keep the caller's existing permission decision. Watch its live snapshots
        # only for the duration of this call, before the shutter can be pressed.
        if camera_id is None:
            return super().camera_permission()
        if camera_id != "pickup-camera":
            return super().camera_permission(camera_id)
        self._watch_permission = True
        self._prompt_seen = False
        try:
            return super().camera_permission(camera_id)
        finally:
            self._watch_permission = self._prompt_seen = False

    def _camera_granted(self):
        self.guard(True)
        try:
            result = subprocess.run([*self._device(), "shell", "dumpsys", "package", "com.elogistic.shipper.dev"],
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                    stderr=subprocess.DEVNULL, timeout=6, check=False)
        except (OSError, subprocess.TimeoutExpired):
            raise PickupDeviceError("PICKUP_CAMERA_PERMISSION_UNKNOWN") from None
        self.guard(True)
        flags = re.findall(rb"(?m)^\s*android\.permission\.CAMERA: granted=(true|false)\b", result.stdout)
        return result.returncode == 0 and flags == [b"true"]

    def dump(self):
        self.guard(True)
        adb = self._device()
        # Allocate a terminal instead of writing the hierarchy to a device file.
        # Never fall back to the legacy snapshot server or include bytes in exceptions.
        try:
            result = subprocess.run([*adb, "shell", "-tt", "uiautomator", "dump", "/dev/tty"],
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                    stderr=subprocess.DEVNULL, timeout=12, check=False)
        except (OSError, subprocess.TimeoutExpired):
            raise PickupDeviceError("PICKUP_UI_UNAVAILABLE") from None
        raw = result.stdout
        tag = b"</hierarchy>"
        require(result.returncode == 0 and 0 < len(raw) <= 2_000_000 and raw.count(tag) == 1
                and b"<!DOCTYPE" not in raw and b"<!ENTITY" not in raw)
        try:
            tree = ET.fromstring(raw[:raw.index(tag) + len(tag)].strip())
        except ET.ParseError:
            raise PickupDeviceError("PICKUP_UI_INVALID") from None
        require(tree.tag == "hierarchy" and len(tree) == 1 and tree[0].tag == "node")
        require(all(node.get("package") in ("com.elogistic.shipper.dev", "com.android.permissioncontroller")
                    for node in tree.iter("node")))
        self.guard(True)
        if getattr(self, "_watch_permission", False):
            if tree[0].get("package") == "com.android.permissioncontroller":
                if any(n.get("package") == "com.android.permissioncontroller"
                       and key(n) in ("permission_allow_foreground_only_button", "permission_allow_one_time_button")
                       for n in tree.iter("node")):
                    self._prompt_seen = True
            elif self._prompt_seen and self.find(tree, "Tải lại danh sách lấy hàng") is not None:
                require(self._camera_granted())
                raise _CameraPanelHidden("PICKUP_CAMERA_PANEL_HIDDEN")
        return tree

    snapshot_once = dump


def identifier(value):
    require(type(value) is str and re.fullmatch(r"[a-f0-9-]{36}", value))
    try:
        parsed = UUID(value)
    except ValueError:
        raise PickupDeviceError("PICKUP_DEVICE_ID_INVALID") from None
    require(parsed.int and str(parsed) == value)
    return value


def instant(value):
    require(type(value) is str and re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z", value, re.ASCII))
    try:
        datetime.strptime(value[:19], "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        raise PickupDeviceError("PICKUP_DEVICE_TIME_INVALID") from None
    return value[:19] + value[20:-1].ljust(9, "0")


def key(node):
    return node.get("resource-id", "").split(":id/")[-1]


def nodes(tree, name):
    return [node for node in tree.iter("node") if key(node) == name]


def field(tree, name, prefix):
    found = nodes(tree, name)
    require(len(found) == 1)
    text = found[0].get("text", "")
    require(text.startswith(prefix))
    return text[len(prefix):]


def assignment(row):
    parts = field(row, "pickup-reference", "Phân công ").split(" · v")
    require(len(parts) == 2 and re.fullmatch("[1-9][0-9]{0,15}", parts[1]))
    require(int(parts[1]) <= 9007199254740991)
    return identifier(parts[0]), int(parts[1])


def cohort(assigned):
    def ref(name):
        item = assigned[name]
        version = item["version"]
        require(type(version) is int and 0 < version <= 9007199254740991)
        return identifier(item["id"]), version

    require(type(assigned["parcels"]) in (list, tuple) and len(assigned["parcels"]) == 2)
    parcels = frozenset(identifier(p) for p in assigned["parcels"])
    require(len(parcels) == 2)
    return (ref("station"), ref("request"), ref("assignment"),
            identifier(assigned["courier"]), identifier(assigned["shipment"]), parcels)


def read_handover(row, received):
    """One expanded Android UI row. Never fill missing fields from the expected cohort."""
    require(type(received) is bool and key(row) == "pickup-handover-row")
    require(all(node.get("package") == "com.elogistic.shipper.dev" for node in row.iter("node")))
    aid, version = assignment(row)
    station = identifier(field(row, "pickup-station", "Mã trạm "))
    collected = field(row, "pickup-collected", "Lấy hàng ")
    start = instant(collected)
    parcels = []
    for index, label in enumerate(nodes(row, "pickup-parcel"), 1):
        parcels.append(identifier(field(label, "pickup-parcel", f"Kiện {index} · ")))
    require(len(set(parcels)) == len(parcels) > 0)
    if received:
        require(not nodes(row, "pickup-waiting"))
        receipt = identifier(field(row, "pickup-receipt", "Biên nhận "))
        end = field(row, "pickup-received", "Trạm nhận ")
        require(instant(end) >= start)
    else:
        require(field(row, "pickup-waiting", "") == "Chưa có biên nhận của trạm")
        require(not nodes(row, "pickup-receipt") and not nodes(row, "pickup-received"))
        receipt = end = None
    return dict(assignmentId=aid, assignmentVersion=version, stationId=station, parcelIds=parcels,
                collectedAt=collected, receiptId=receipt, receivedAt=end)


class PickupDevice:
    """One instance per Assigned. Call only from the isolated runner's private controller."""
    def __init__(self, ui, assigned, deadline, present_label, confirm_collection, *,
                 offline_window=None, verify_restart=False):
        self.ui = ui
        # The legacy controller persists XML snapshots and cannot be used for address screens.
        require(getattr(ui, "memory_only", False) is True)
        require(ui.data and ui.until and type(deadline) in (int, float) and time() < deadline <= ui.until)
        require(callable(confirm_collection) and callable(present_label))
        self.deadline = deadline
        self.stop = monotonic() + (deadline - time())
        self.present = present_label
        self.confirm = confirm_collection
        # Optional runner-owned context for an explicitly isolated device. The
        # runner restores connectivity on exit, including interruption or expiry.
        require(offline_window is None or callable(offline_window))
        self.offline_window = offline_window
        # In M6-01 the authorized runner also coordinates restart on context
        # exit and returns with the same Courier authenticated on the same APK.
        require(type(verify_restart) is bool and (not verify_restart or offline_window is not None))
        self.verify_restart = verify_restart
        self.bound = cohort(assigned)
        station, _, self.reference, self.courier, self.shipment, _ = self.bound
        require(self.courier == ui.data["courierId"] and self.shipment == ui.data["shipmentId"])
        self.station = station[0]
        self.parcels = tuple(assigned["parcels"])
        self.phase = "ASSIGNED"
        self.collected = None

    def _binding(self):
        require(time() < self.deadline and monotonic() < self.stop)
        require(self.ui.memory_only is True and self.deadline <= self.ui.until)
        require(self.ui.data and self.courier == self.ui.data["courierId"] and self.shipment == self.ui.data["shipmentId"])

    def current(self):
        self._binding()
        self.ui.guard(True)
        require(time() < self.deadline and monotonic() < self.stop)

    def wait(self, name):
        self.current()
        self.ui.wait(name, seconds=min(25, self.stop - monotonic()), scroll=True)
        self.current()

    def tap(self, name):
        self.current()
        self.ui.tap(name, scroll=True)
        self.current()

    def _open_unscanned(self):
        if self.offline_window is not None:
            # The redacted queue has no public parcel identifiers. Never choose
            # among prior operations, even if they belong to this Courier.
            self.tap("Hàng đợi quét nhãn")
            self.wait("Chưa có lượt quét được lưu.")
            self.tap("Tải lại lịch lấy hàng")
        self.tap("pickup-task-" + self.reference[0])
        reference = f"Phân công {self.reference[0]} · v{self.reference[1]}"
        self.wait(reference)
        self.wait("Đã quét 0/2 kiện")
        for parcel in self.parcels:
            self.wait(parcel)
        return reference

    def collectOnDevice(self, assigned, deadline):
        require(self.phase == "ASSIGNED" and self.bound == cohort(assigned) and deadline == self.deadline)
        # Never repeat camera submission or confirmation after interruption.
        self.phase = "COLLECTING"
        # A fresh driver verifies READY around each APK probe. Its full guard
        # requires the digest to have been verified before any UI access.
        self._binding()
        self.ui.installed()
        self.current()
        self.tap("tab-home")
        self.tap("Lấy hàng")
        reference = self._open_unscanned()
        for index, parcel in enumerate(self.parcels, 1):
            self.wait(parcel)
            self.present(parcel, self.deadline)
            if self.offline_window is not None and index == 2:
                self._reconnect_scan(reference)
                continue
            self.tap("Quét nhãn lấy hàng")
            try:
                self.ui.camera_permission("pickup-camera")
            except _CameraPanelHidden:
                # Android blur invalidates the detail. Re-read only before the
                # first capture, with the identical binding and no queued work.
                require(index == 1)
                self.current()
                self.ui.installed()
                self.tap("Tải lại danh sách lấy hàng")
                self._open_unscanned()
                self.tap("Quét nhãn lấy hàng")
            self.wait("pickup-camera")
            self.tap("Chụp để đọc mã")
            self.wait("Đã ghi nhận quét kiện")
            self.wait("Kiện " + parcel)
            self.wait(reference)
            self.tap("Tiếp tục đối chiếu kiện")
            self.wait(reference)
            self.wait(f"Đã quét {index}/2 kiện")
        # Only the authorized actor decides COLLECT through the app. This client
        # has no action for the checkbox, confirmation, credentials or station.
        self.current()
        self.confirm(self.deadline)
        self.wait("Đã xác nhận lấy hàng")
        self.wait(reference)
        self.phase = "COLLECTED"

    def _queue_snapshot(self, *, recorded):
        """Require a single redacted operation and a positive server response."""
        until = min(self.stop, monotonic() + 25)
        while monotonic() < until:
            self.current()
            tree = self.ui.dump()
            self.current()
            if monotonic() >= until:
                break
            labels = [node.get("text", "") for node in tree.iter("node")
                      if node.get("package") == "com.elogistic.shipper.dev"]
            prefix = "Máy chủ đã ghi nhận quét lúc " if recorded else "Máy chủ đã phản hồi lúc "
            matches = [s for s in labels if s.startswith(prefix) and s[len(prefix):].strip()]
            if matches:
                require(len(matches) == 1 and re.search(r"\d+:\d\d", matches[0][len(prefix):]))
                require(sum(s.startswith("Máy chủ đã ghi nhận quét lúc ") for s in labels) == int(recorded))
                # Android can omit off-screen rows. Require the panel's full queue size.
                require([s for s in labels if s.startswith("Lượt quét ")] == ["Lượt quét 1/1"])
                count = "Số lần đối soát " + ("1" if recorded else "0")
                require([s for s in labels if s.startswith("Số lần đối soát ")] == [count])
                require(labels.count("Chờ đồng bộ · Máy chủ chưa xác nhận.") == int(not recorded))
                return
            sleep(.2)
        raise PickupDeviceError("PICKUP_SYNC_NOT_VERIFIED")

    def _reconnect_scan(self, reference):
        # Do not retry a camera capture or sync after losing the response.
        self.current()
        observed = False
        with self.offline_window(self.deadline):
            self.tap("Quét để gửi sau")
            self.ui.camera_permission("pickup-camera")
            self.wait("pickup-camera")
            self.tap("Đọc mã và lưu chờ gửi")
            self.wait("Cần đối soát 1 nhãn trước khi xác nhận lấy hàng.")
            self.wait(reference)
            self.wait("Đã quét 1/2 kiện")
            self.tap("Hàng đợi quét nhãn")
            self.wait("Chờ đồng bộ · Máy chủ chưa xác nhận.")
            self.tap("Kiểm tra kết nối")
            self.wait("Không kết nối được với máy chủ. Hãy kiểm tra mạng.")
            if self.verify_restart:
                before = self.ui.process_id()
            observed = True
        require(observed)
        self.current()
        self.ui.installed()
        if self.verify_restart:
            after = self.ui.process_id()
            require(after != before)
            self.tap("tab-home")
            self.tap("Lấy hàng")
            self.tap("Hàng đợi quét nhãn")
            self.wait("Chờ đồng bộ · Máy chủ chưa xác nhận.")
        self.tap("Kiểm tra kết nối")
        self._queue_snapshot(recorded=False)
        if self.verify_restart:
            require(self.ui.process_id() == after)
        self.tap("Kiểm tra và đồng bộ")
        self._queue_snapshot(recorded=True)
        self.tap("Tải lại lịch lấy hàng")
        self.tap("pickup-task-" + self.reference[0])
        self.wait(reference)
        self.wait("Đã quét 2/2 kiện")
        for parcel in self.parcels:
            self.wait(parcel)

    def refreshOnDevice(self, assigned, deadline):
        require(self.phase in ("COLLECTED", "PENDING"))
        require(self.bound == cohort(assigned) and deadline == self.deadline)
        received = self.phase == "PENDING"
        self.phase = "READING"
        self.current()
        self.ui.installed()
        if received:
            self.tap("pickup-open-received")
            self.wait("Trạm đã nhận đủ")
        else:
            self.tap("pickup-handovers")
            self.wait_for_station()
            self.wait("Chờ trạm tiếp nhận")
        detail = "pickup-reconcile-" + self.reference[0]
        self.tap(detail)
        self.wait("pickup-received" if received else "pickup-waiting")
        # All observations must belong to the same expanded card and snapshot.
        tree = self.ui.dump()
        rows = [row for row in nodes(tree, "pickup-handover-row") if nodes(row, detail)]
        require(len(rows) == 1 and len(nodes(tree, detail)) == 1)
        item = read_handover(rows[0], received)
        require((item["assignmentId"], item["assignmentVersion"]) == self.reference)
        require(item["stationId"] == self.station and set(item["parcelIds"]) == set(self.parcels))
        if received:
            require(self.collected == item["collectedAt"])
        self.current()
        self.collected = item["collectedAt"]
        self.phase = "RECEIVED" if received else "PENDING"
        return item

    def wait_for_station(self):
        end = min(self.stop, monotonic() + 25)
        while monotonic() < end:
            self.current()
            tree = self.ui.dump()
            if self.ui.find(tree, "Chọn trạm bàn giao") is not None:
                self.tap("pickup-station-" + self.station)
                return
            if self.ui.find(tree, "Chờ trạm tiếp nhận") is not None:
                return
            self.ui.scroll(top=True)
            sleep(.2)
        raise PickupDeviceError("PICKUP_STATION_UNAVAILABLE")
