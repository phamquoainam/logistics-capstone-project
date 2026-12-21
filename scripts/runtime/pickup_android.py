"""Bound LOCAL/TEST Android driver for the private Pickup runner.

Construct PickupAndroidUI with the qualified SDK tuple and original deadline.
require_ready() must check the live lease, exact build/TLS/device and authenticated
cohort at each call. Only True admits use. The callback owns no UI actions.
No login, network controls, permission grants, COLLECT or Station confirmation.
"""
from pathlib import Path
import re
import subprocess
from time import monotonic, sleep, time
from types import MappingProxyType

from pickup_device import MemorySnapshots, PickupDeviceError, identifier, key, require


_PACKAGE = "com.elogistic.shipper.dev"
_SHUTTERS = frozenset({"Chụp để đọc mã", "Đọc mã và lưu chờ gửi"})
_ACTIONS = frozenset({
    "Lấy hàng", "Hàng đợi quét nhãn", "Tải lại lịch lấy hàng", "Tải lại danh sách lấy hàng",
    "Quét nhãn lấy hàng", "Tiếp tục đối chiếu kiện", "Quét để gửi sau",
    *_SHUTTERS, "Kiểm tra kết nối", "Kiểm tra và đồng bộ",
})
_IDS = frozenset({"tab-home", "pickup-handovers", "pickup-open-received"})


def _bounds(node):
    match = re.fullmatch(r"\[(\d+),(\d+)]\[(\d+),(\d+)]", node.get("bounds", ""))
    if match:
        left, top, right, bottom = map(int, match.groups())
        if right > left and bottom > top:
            return left, top, right, bottom
    return None


def _control_id(name):
    if name in _IDS:
        return True
    for prefix in ("pickup-task-", "pickup-station-", "pickup-reconcile-"):
        if name.startswith(prefix):
            identifier(name[len(prefix):])
            return True
    return False


class _Android:
    def __init__(self, *, adb, courier_id, shipment_id, deadline, apk_sha256, require_ready):
        require(type(adb) in (list, tuple) and len(adb) == 5 and all(type(x) is str for x in adb))
        require(Path(adb[0]).is_absolute() and Path(adb[0]).name.lower() in ("adb", "adb.exe"))
        self.pickup_adb = tuple(adb)
        self._device()
        require(type(deadline) in (int, float) and time() < deadline < float("inf"))
        require(callable(require_ready) and type(apk_sha256) is str and re.fullmatch("[0-9a-fA-F]{64}", apk_sha256))
        self._ready = require_ready
        self._deadline = deadline
        self._stop = monotonic() + (deadline - time())
        self._digest = apk_sha256.lower()
        self._installed = False
        self._data = MappingProxyType({"courierId": identifier(courier_id), "shipmentId": identifier(shipment_id)})

    @property
    def data(self):
        return self._data

    @property
    def until(self):
        return self._deadline

    def _check(self):
        require(time() < self.until and monotonic() < self._stop)
        self._device()
        try:
            ready = self._ready()
        except Exception:
            raise PickupDeviceError("PICKUP_READY_UNAVAILABLE") from None
        require(ready is True and time() < self.until and monotonic() < self._stop)
        self._device()

    def guard(self, deep=False):
        # Even legacy shallow calls must verify the full binding.
        self._check()
        require(self._installed)

    def _shell(self, *arguments):
        self._check()
        try:
            result = subprocess.run([*self._device(), "shell", *arguments], stdin=subprocess.DEVNULL,
                                    stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                    timeout=max(.01, min(10, self._stop - monotonic())), check=False)
        except (OSError, subprocess.TimeoutExpired):
            raise PickupDeviceError("PICKUP_ADB_UNAVAILABLE") from None
        self._check()
        require(result.returncode == 0)
        return result.stdout.strip()

    def installed(self):
        self._installed = False
        path = self._shell("pm", "path", _PACKAGE)
        match = re.fullmatch(rb"package:(/data/app/(?:[A-Za-z0-9_~=+-]+/)?com\.elogistic\.shipper\.dev-[a-zA-Z0-9_+=-]+/base\.apk)", path)
        require(match)
        apk = match[1].decode("ascii")
        fields = self._shell("sha256sum", apk).split()
        require(fields == [self._digest.encode("ascii"), match[1]])
        self._installed = True

    def process_id(self):
        """Observe one process on the bound APK without stopping or launching it."""
        self.guard(True)
        pid = self._shell("pidof", _PACKAGE)
        require(re.fullmatch(rb"[1-9][0-9]{0,9}", pid))
        return int(pid)

    def find(self, tree, name, *, include_disabled=False):
        if name == "Kiểm tra và đồng bộ":
            # React Native may expose only the numbered accessibility label.
            # Require a unique, enabled button. Never trust a stale text child
            # if the button describes a conflict or another scan.
            buttons = [n for n in tree.iter("node")
                       if n.get("package") == _PACKAGE and key(n) == "pickup-sync-single"]
            require(len(buttons) <= 1)
            if buttons:
                button = buttons[0]
                description = button.get("content-desc")
                require(button.get("enabled") == "true" and button.get("clickable") == "true"
                        and _bounds(button) and description in (None, "", name, name + ", lượt quét 1"))
                if description:
                    return button
        by_id = _control_id(name)
        matches = []
        for node in tree.iter("node"):
            if node.get("package") != _PACKAGE or not _bounds(node):
                continue
            if node.get("enabled") != "true" and not (include_disabled and node.get("enabled") == "false"):
                continue
            if key(node) == name or (not by_id and name in (node.get("text"), node.get("content-desc"))):
                matches.append(node)
        if name == "Lấy hàng" and len(matches) == 2:
            # Android may expose the tab label on both the button and its TextView.
            parent, label = matches
            if parent.get("clickable") != "true":
                parent, label = label, parent
            if (parent.get("clickable") == "true" and label.get("clickable") == "false"
                    and label in list(parent)):
                left, top, right, bottom = _bounds(parent)
                label_left, label_top, label_right, label_bottom = _bounds(label)
                if left <= label_left < label_right <= right and top <= label_top < label_bottom <= bottom:
                    return parent
        require(len(matches) <= 1)
        return matches[0] if matches else None

    def scroll(self, top=False):
        self.guard(True)
        sizes = re.findall(rb"(?:Physical|Override) size: (\d+)x(\d+)", self._shell("wm", "size"))
        require(sizes)
        width, height = map(int, sizes[-1])
        require(width >= 320 and height >= 640)
        # Never swipe on a permission dialog or a foreign foreground application.
        tree = self.dump()
        require(tree[0].get("package") == _PACKAGE)
        x = str(width // 2)
        y1, y2 = (0.34, 0.78) if top else (0.79, 0.35)
        self._shell("input", "swipe", x, str(int(height * y1)), x, str(int(height * y2)), "300")

    def wait(self, name, seconds=25, scroll=False, *, _action=False):
        end = min(self._stop, monotonic() + seconds)
        attempts = 0
        shutter = _action and name in _SHUTTERS
        warming = False
        while monotonic() < end:
            tree = self.dump()
            node = self.find(tree, name, include_disabled=shutter)
            if warming:
                require(node is not None)
            if node is not None and _action:
                parents = {child: parent for parent in tree.iter("node") for child in parent}
                disabled = node.get("enabled") == "false"
                while node is not None and node.get("clickable") != "true":
                    node = parents.get(node)
                    if node is not None and node.get("enabled") == "false":
                        disabled = True
                # Delivery Release uses the same shutter label. Check this frame
                # even if the first observed button is already enabled.
                if shutter:
                    camera = self.find(tree, "pickup-camera")
                    require(camera is not None and key(camera) == "pickup-camera")
                    require(all(n.get("package") == _PACKAGE and key(n) != "delivery-release-camera"
                                for n in tree.iter("node")))
                if shutter and disabled:
                    warming = True
                    sleep(.2)
                    continue
                require(not disabled and (not warming or node is not None))
                if node is not None:
                    require(node.get("package") == _PACKAGE and node.get("enabled") == "true" and _bounds(node))
            if node is not None:
                require(monotonic() < end)
                return node
            if scroll and attempts < 15 and tree[0].get("package") == _PACKAGE:
                self.scroll(top=4 <= attempts < 10)
                attempts += 1
            else:
                sleep(.2)
        raise PickupDeviceError("PICKUP_CONTROL_UNAVAILABLE")

    def tap(self, name, scroll=False):
        require(name in _ACTIONS or _control_id(name))
        node = self.wait(name, scroll=scroll, _action=True)
        if name == "Kiểm tra và đồng bộ":
            # Never choose a row by visible text alone after a scroll or refresh.
            require(key(node) == "pickup-sync-single")
        left, top, right, bottom = _bounds(node)
        self.guard(True)
        self._shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def camera_permission(self, camera_id):
        # The actor answers Android's dialog. MemorySnapshots observes the
        # transition and handles a privacy return before the first shutter.
        require(camera_id == "pickup-camera")
        self.wait(camera_id, seconds=45, scroll=True)


class PickupAndroidUI(MemorySnapshots, _Android):
    """Use with PickupDevice, which verifies the installed APK before navigation."""
