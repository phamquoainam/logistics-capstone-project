"""Observe one already open Courier TEST screen on the host holding E.

Run python -B scripts/runtime/cod_device.py STEP on the already authorized host
with the same TEST trust and Metro variables. Feed a single JSON object on stdin:
  build: sourceSha, helperSha256, jarSha256, origin, certificateDerSha256,
         originalExpiry (pin these at activation, never refresh the deadline)
  apkSha256: digest of the qualified debug APK
  adb: [absolute SDK adb, "-P", port string, "-s", emulator serial]
  pair: assignmentId, movementId, parcelIds (two UUIDs in operator order),
        expectedVnd (integer from the owning COD obligation, never freight).
  collection (reference or recovered): collectionId and collectedAt from the
        independently verified Finance receipt for this shipment, never the UI.
Use delivered1 and delivered2 on the individual result screens after reload.
Do not supply credentials. Steps are independent UI observations. The host
must recheck the assignment/version, Courier, site, shipment and both parcels,
and read back the single committed collection and two PODs separately.
No DB/HTTP client, login, device input, image, saved hierarchy or retry.
Assignment steps must identify the expanded row. Older builds require the
header in view. Only after explicit receipt recovery with no open load, use
recovered to compare the single Station card with the host's verified collection.
It cannot attest assignment, Release or POD. Do not infer them from this card.
A permission window alone proves neither identity nor a grant.
Review verifies the displayed obligation on the cash form, never the typed
amount or consent. Keep the form label and amount in view together.
Evidence requires MainActivity focus before and after the frame. Only camera
diagnostics report a focus change or unknown focus, both inconclusive.
Busy media does not prove an upload.
"""
from datetime import datetime, timedelta
from pathlib import Path
from urllib.parse import urlsplit
import json
import re
import subprocess
import sys

from pickup_device import MemorySnapshots, identifier, instant, key, nodes


PACKAGE = "com.elogistic.shipper.dev"
BUILD = {"sourceSha", "helperSha256", "jarSha256", "certificateDerSha256", "origin", "originalExpiry"}
PHOTOS = ("before1", "after1", "before2", "after2")
RESULTS = ("delivered1", "delivered2")
REFERENCES = ("reference", "recovered")
STEPS = ("assignment", "release", "camera", "review", "confirm", "receipt", *REFERENCES, *PHOTOS, *RESULTS)


def require(ok):
    if not ok:
        raise ValueError("COD_EVIDENCE_MISMATCH")


def validate(pair):
    require(set(pair) == {"assignmentId", "movementId", "parcelIds", "expectedVnd"})
    parcels = pair["parcelIds"]
    require(type(parcels) is list and len(parcels) == 2)
    require(len({identifier(v) for v in [pair["assignmentId"], pair["movementId"], *parcels]}) == 4)
    amount = pair["expectedVnd"]
    require(type(amount) is int and 1 <= amount <= 10_000_000)
    return ["AP-P-" + value.replace("-", "") for value in parcels]


def camera_state(panel):
    if nodes(panel, "delivery-pod-permission"):
        return "POD_PERMISSION_PENDING"
    if nodes(panel, "delivery-completion-loading"):
        if nodes(panel, "delivery-pod-camera"):
            return "POD_CAMERA_BUSY"
        if nodes(panel, "delivery-pod-preview"):
            return "POD_PREVIEW_BUSY"
        return "POD_REFRESH_VISIBLE"
    visible = [n for n in panel.iter("node") if n.get("class") != "android.widget.EditText"]
    messages = {n.get("text") for n in visible if n.get("enabled") == "true"}
    # Android leaves the start button visible under either of these errors.
    if "Cần quyền camera để chụp ảnh giao hàng." in messages:
        return "POD_CAMERA_DENIED"
    if "Không mở được camera. Hãy thử lại." in messages:
        return "POD_CAMERA_MOUNT_ERROR"
    if "Phiên đã thay đổi. Vui lòng đăng nhập lại." in messages:
        return "POD_SESSION_CHANGED"
    if "Bạn chưa có quyền xác nhận giao kiện này." in messages:
        return "POD_SCOPE_DENIED"
    if "Phân công hoặc trạng thái kiện đã thay đổi. Kiểm tra lại trên máy chủ trước khi tiếp tục." in messages:
        return "POD_PARCEL_CHANGED"
    if "Ảnh không được chấp nhận. Kiểm tra lại ảnh và yêu cầu đã lưu." in messages:
        return "POD_PHOTO_REJECTED"
    if "Chưa lưu được ảnh trên thiết bị. Ảnh chưa gửi. Hãy thử lại trước khi rời màn hình." in messages:
        return "POD_DRAFT_NOT_SENT"
    if any(text and text.startswith("Chưa thể xác minh kết quả.") for text in messages):
        return "POD_RESULT_UNCERTAIN"
    if "Ảnh đã gửi. Hãy kiểm tra lại kết quả của kiện này. Không cần chụp lại." in messages:
        return "POD_RESULT_UNCERTAIN"
    if nodes(panel, "delivery-pod-preview"):
        return "POD_PREVIEW_VISIBLE"
    if nodes(panel, "delivery-pod-camera"):
        shutters = [n for n in visible if n.get("class") == "android.widget.Button"
                    and "Chụp ảnh POD" in (n.get("text"), n.get("content-desc"))]
        if len(shutters) == 1 and shutters[0].get("enabled") in ("true", "false"):
            return "POD_SHUTTER_ENABLED" if shutters[0].get("enabled") == "true" else "POD_SHUTTER_DISABLED"
        return "POD_CAMERA_VISIBLE"
    # React Native can group both Text children in the Android button description.
    hint = "Mở camera chụp ảnh POD"
    starts = [n for n in visible if n.get("class") == "android.widget.Button"
              and n.get("content-desc") in (hint, "Bắt đầu giao, " + hint)]
    if starts:
        require(len(starts) == 1 and starts[0].get("enabled") in ("true", "false"))
        return "POD_START_STILL_VISIBLE" if starts[0].get("enabled") == "true" else "POD_START_DISABLED"
    if hint in messages:
        return "POD_START_STILL_VISIBLE"
    return "POD_PANEL_ONLY"


def reference_fields(collection, pair):
    require(type(collection) is dict and set(collection) == {"collectionId", "collectedAt"})
    code = identifier(collection["collectionId"])
    require(code not in (pair["assignmentId"], pair["movementId"], *pair["parcelIds"]))
    # Mobile cashTime displays Vietnam local time to the minute. Compare only
    # that precision; the original instant remains with the Finance operator.
    utc = datetime.strptime(instant(collection["collectedAt"])[:19], "%Y-%m-%dT%H:%M:%S")
    local = utc + timedelta(hours=7)
    return code, local.strftime("%H:%M"), local.strftime("%d/%m/%Y")


def visible_texts(panel):
    return [n.get("text", "") for n in panel.iter("node")
            if n.get("class") != "android.widget.EditText" and n.get("enabled") == "true"]



def node_bounds(n, allow_empty=False):
    match = re.fullmatch(r"\[(\d+),(\d+)]\[(\d+),(\d+)]", n.get("bounds", ""))
    require(match is not None)
    left, top, right, bottom = map(int, match.groups())
    require(left <= right and top <= bottom)
    require(allow_empty or left < right and top < bottom)
    return left, top, right, bottom

def contains_bounds(outer, inner):
    return outer[0] <= inner[0] < inner[2] <= outer[2] and outer[1] <= inner[1] < inner[3] <= outer[3]


def bounded_subtree(n, region):
    """Anonymous zero-area layout supplies no facts; every semantic node stays bounded."""
    from xml.etree.ElementTree import Element

    box = node_bounds(n, allow_empty=True)
    if box[0] == box[2] or box[1] == box[3]:
        require(not key(n) and not n.get("text", "") and not n.get("content-desc", ""))
    else:
        require(contains_bounds(region, box))
    copied = Element(n.tag, n.attrib)
    for child in n:
        copied.append(bounded_subtree(child, region))
    return copied


def flattened_release_texts(row, load, headers, expanded, assignment):
    """Require the four same-parent Android markers before reading flattened text."""
    require(headers == ["delivery-assignment-" + assignment])
    require(len(expanded) == 1 and key(expanded[0]) == "delivery-expanded-" + assignment)
    workspaces = nodes(row, "delivery-release-workspace")
    require(len(workspaces) == 1)
    workspace = workspaces[0]
    header = [n for n in row if key(n) == headers[0]]
    require(len(header) == 1)
    markers = (expanded[0], header[0], load, workspace)
    require(all(n in list(row) and n.get("enabled") == "true" for n in markers))
    require(all(len(n) == 0 for n in (expanded[0], load, workspace)))

    expanded_bounds, _, load_bounds, workspace_bounds = map(node_bounds, markers)
    require(contains_bounds(expanded_bounds, node_bounds(header[0])))
    require(contains_bounds(expanded_bounds, load_bounds) and contains_bounds(load_bounds, workspace_bounds))
    texts = []
    for n in row.iter("node"):
        text = n.get("text", "")
        if text == "Đã hoàn tất bàn giao tại Station." or text.startswith("Mã bàn giao:"):
            require(n in list(row) and n.get("enabled") == "true"
                    and n.get("class") != "android.widget.EditText"
                    and contains_bounds(workspace_bounds, node_bounds(n)))
            texts.append(text)
    return texts



def flattened_content(row, load, headers, assignment, labels, parcel_panel):
    """Project only siblings inside the uniquely bound Android assignment region."""
    from xml.etree.ElementTree import Element

    expected = "delivery-assignment-" + assignment
    require(headers in ([], [expected]))
    require([key(n) for n in row.iter("node") if key(n).startswith("delivery-assignment-")] == headers)
    expanded = [n for n in row.iter("node") if key(n).startswith("delivery-expanded-")]
    require(len(expanded) == 1 and key(expanded[0]) == "delivery-expanded-" + assignment)
    header = [n for n in row if key(n) == expected]
    require(len(header) == len(headers))
    markers = (expanded[0], load, *header)
    require(all(n in list(row) and n.get("enabled") == "true" for n in markers))
    require(len(expanded[0]) == len(load) == 0)
    outer, load_box = node_bounds(expanded[0]), node_bounds(load)
    require(contains_bounds(outer, load_box))
    if header:
        require(contains_bounds(outer, node_bounds(header[0])))
    panel = load
    if parcel_panel:
        panels = nodes(row, "courier-delivery-completion")
        require(len(panels) == 1)
        panel = panels[0]
        require(panel in list(row) and panel.get("enabled") == "true")
        require(contains_bounds(load_box, node_bounds(panel)))
    else:
        require(not nodes(row, "courier-delivery-completion"))
    region = node_bounds(panel)
    projected = Element("node", panel.attrib)
    if parcel_panel:
        # The load marker may flatten while the non-collapsable POD View retains
        # children. Keep that subtree, subject to the same proven panel bounds
        # as flattened siblings; no text from outside may supply evidence.
        for child in panel:
            projected.append(bounded_subtree(child, region))
    for child in row:
        if child in markers or child is panel:
            continue
        # Text outside the proven assignment/panel cannot supply this step's state.
        if parcel_panel:
            clipped = re.fullmatch(r"\[(\d+),(\d+)]\[(\d+),(\d+)]", child.get("bounds", ""))
            if clipped:
                left, top, right, bottom = map(int, clipped.groups())
                if left > right or top > bottom:
                    # Android clips off-screen siblings to reversed rectangles.
                    # Exclude the entire sibling; it supplies no parcel/photo facts.
                    continue
        box = node_bounds(child, allow_empty=True)
        if box[0] == box[2] or box[1] == box[3] or contains_bounds(region, box):
            projected.append(bounded_subtree(child, region))
    if parcel_panel:
        barcodes = [t for t in visible_texts(projected) if t.startswith("AP-P-")]
        require(len(barcodes) == 1 and barcodes[0] in labels)
        result = Element("node", load.attrib)
        result.append(projected)
        return result
    return projected


def check_reference(texts, reference):
    require(reference is not None and texts.count("Mã khoản thu") == 1)
    code, clock, date = reference
    require([t for t in texts if re.fullmatch(r"[0-9a-fA-F-]{36}", t)] == [code])
    times = [t for t in texts if t.startswith("Giờ thu ")]
    require(len(times) == 1 and re.fullmatch(
        rf"Giờ thu (?:{clock},? {date}|{date},? {clock}) · Giờ Việt Nam", times[0]))


def observe(tree, pair, step, reference=None):
    labels = validate(pair)
    require(step in STEPS and tree.tag == "hierarchy" and len(tree) == 1)
    if step == "camera" and tree[0].get("package") == "com.android.permissioncontroller":
        require(all(n.get("package") == "com.android.permissioncontroller" for n in tree.iter("node")))
        return "SYSTEM_PERMISSION_WINDOW_ONLY"
    require(all(n.get("package") == PACKAGE and n.get("password") != "true"
                for n in tree.iter("node")))
    loads = nodes(tree, "delivery-full-load")
    if step == "recovered":
        cards = nodes(tree, "courier-cod-recovered")
        require(not loads and len(cards) == 1)
        texts = visible_texts(cards[0])
        require([t for t in texts if t.startswith("Đã khớp ")] ==
                ["Đã khớp 1 biên nhận thu hộ. Không thu lại tiền."])
        check_reference(texts, reference)
        return "RECOVERED_REFERENCE_UI_ONLY"
    require(len(loads) == 1)
    load = loads[0]
    # Each call is independent. An earlier screen cannot bind this frame.
    rows = [n for n in tree.iter("node") if load in list(n)]
    require(len(rows) == 1)
    row = rows[0]
    headers = [key(n) for n in row if key(n).startswith("delivery-assignment-")]
    # Android can omit a scrolled-off button. Trust the enclosing row in
    # that case, and reject conflicting IDs whenever both are visible.
    if key(row).startswith("delivery-expanded-"):
        require(key(row) == "delivery-expanded-" + pair["assignmentId"])
    else:
        # A clipped anonymous Android row is usable only for flattened content:
        # flattened_content below independently requires the unique current
        # expanded full Assignment ID and same-parent bounded load/panel.
        # Assignment and Station Release retain their visible-header rules.
        require(headers or step not in ("assignment", "release") and len(load) == 0)
    if headers:
        require(headers == ["delivery-assignment-" + pair["assignmentId"]])
    if step == "assignment":
        return "ASSIGNMENT_VISIBLE"
    if step != "release" and len(load) == 0:
        load = flattened_content(row, load, headers, pair["assignmentId"], labels,
                                 step == "camera" or step in PHOTOS)
    if step == "camera" or step in PHOTOS:
        panels = nodes(load, "courier-delivery-completion")
        if step == "camera" and not panels:
            # A background transition can retire the panel before a camera mounts.
            alerts = [n.get("text") for n in load.iter("node")
                      if n.get("enabled") == "true" and n.get("class") != "android.widget.EditText"]
            require(alerts.count("Kiểm tra lại đơn sau khi trở về ứng dụng.") == 1)
            return "POD_RECHECK_REQUIRED"
        require(len(panels) == 1)
        load = panels[0]
        state = camera_state(load)
        if step == "camera":
            return state
        # A stale counter in a transitional or failed frame is not photo evidence.
        require(state == "POD_PANEL_ONLY" or step.startswith("before") and state == "POD_START_STILL_VISIBLE")
    texts = visible_texts(load)
    if step == "release":
        # Android can flatten the load's text into its already bound assignment row.
        row_headers = [key(n) for n in row.iter("node") if key(n).startswith("delivery-assignment-")]
        expanded_rows = [n for n in row.iter("node") if key(n).startswith("delivery-expanded-")]
        require(row_headers == headers)
        if (expanded_rows and expanded_rows != [row]
                or len(load) == 0 and not key(row).startswith("delivery-expanded-")):
            texts = flattened_release_texts(row, load, headers, expanded_rows, pair["assignmentId"])
        else:
            require(expanded_rows == ([row] if key(row).startswith("delivery-expanded-") else []))
            texts = visible_texts(row)
        require(texts.count("Đã hoàn tất bàn giao tại Station.") == 1)
        require([t for t in texts if t.startswith("Mã bàn giao:")] == ["Mã bàn giao: " + pair["movementId"]])
        return "RELEASE_VISIBLE"
    if step in RESULTS:
        index = int(step[-1]) - 1
        require(texts.count("Kết quả giao hàng") == texts.count("Đã xác nhận ảnh POD.") == 1)
        require([t for t in texts if t.startswith("AP-P-")] == [labels[index]])
        facts = [t for t in texts if t.startswith("Máy chủ ")]
        require(len(facts) == 1)
        when = re.fullmatch(r"Máy chủ đã ghi nhận giao kiện lúc ([0-9:/]+),? ([0-9:/]+)\.", facts[0])
        require(when)
        clock, date = when.groups() if ":" in when[1] else (when[2], when[1])
        datetime.strptime(clock + " " + date, "%H:%M:%S %d/%m/%Y")
        require(not nodes(load, "courier-delivery-completion"))
        return step.upper() + "_UI_ONLY"
    if step in ("receipt", "reference"):
        require(texts.count("Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ.") == 1)
        if step == "receipt":
            return "MATCHED_UI_ONLY"
        check_reference(texts, reference)
        return "COLLECTION_REFERENCE_UI_ONLY"
    # The displayed amount comes from the authenticated COD detail, never from freight.
    values = [t for t in texts if t.endswith(" VND")]
    require(len(values) == 1 and re.fullmatch(r"[1-9][0-9]{0,2}(?:\.[0-9]{3})* VND", values[0]))
    require(int(values[0][:-4].replace(".", "")) == pair["expectedVnd"])
    if step == "review":
        require(texts.count("Số tiền phải thu · 2 kiện") == texts.count("Tiền mặt mô phỏng") == 1)
        # The read-only pre-POD view shows the same amount and payment method.
        require(texts.count("Số tiền đã nhận (VND)") == 1)
        require(not any(t.startswith(("Chờ máy chủ xác nhận ảnh", "Số tiền chưa khớp.")) for t in texts))
        return "REVIEW_VND_MATCH"
    if step == "confirm":
        require(texts.count("Xác nhận giao đủ 2 kiện") == 1)
        require(texts.count("Tiền mặt mô phỏng cho cả đơn. Chỉ xác nhận nếu đã nhận đủ tiền.") == 1)
        return "CONFIRM_VND_MATCH"
    require(step in PHOTOS)
    index = int(step[-1]) - 1
    require([t for t in texts if t.startswith("AP-P-")] == [labels[index]])
    require(texts.count("Thu hộ cả đơn · 2 kiện") == 1)
    accepted = step.startswith("after")
    count = index + int(accepted)
    require([t for t in texts if t.startswith("Đã nhận ảnh của ")] == [f"Đã nhận ảnh của {count}/2 kiện"])
    status = ("Máy chủ đã chấp nhận ảnh POD. Kiện chưa được xác nhận đã giao." if accepted else
              "Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận.")
    require(texts.count(status) == 1)
    return step.upper() + "_VND_MATCH"


class Device(MemorySnapshots):
    def __init__(self, plan):
        require(set(plan) == {"build", "apkSha256", "adb", "pair"})
        validate(plan["pair"])
        self.build = plan["build"]
        require(set(self.build) == BUILD)
        instant(self.build["originalExpiry"])
        self.apk = plan["apkSha256"]
        require(re.fullmatch("[0-9a-f]{64}", self.apk))
        self.pickup_adb = plan["adb"]
        require(type(self.pickup_adb) is list and all(type(v) is str for v in self.pickup_adb))
        exe = Path(self._device()[0])
        require(exe.is_absolute() and exe.name in ("adb", "adb.exe") and exe.is_file())

    def guard(self, deep=True):
        result = subprocess.run(["node", str(Path(__file__).with_name("cod_ready.cjs"))],
                                input=json.dumps(self.build).encode(), stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, timeout=6, check=False)
        require(result.returncode == 0 and result.stdout == b"COD_READY")

    def read(self, *args):
        self.guard()
        result = subprocess.run([*self._device(), *args], stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=10, check=True)
        return result.stdout.decode().strip()

    def installed(self):
        port = "tcp:" + str(urlsplit(self.build["origin"]).port)
        mappings = [line.split()[-2:] for line in self.read("reverse", "--list").splitlines()]
        require([m for m in mappings if m and m[0] == port] == [[port, port]])
        path = self.read("shell", "pm", "path", PACKAGE)
        require(re.fullmatch(r"package:/data/app/[a-zA-Z0-9_.=~+/-]+/base\.apk", path) and ".." not in path)
        require(self.read("shell", "sha256sum", path[8:]).split() == [self.apk, path[8:]])

    def focus(self):
        lines = [line for line in self.read("shell", "dumpsys", "window").splitlines()
                 if "mCurrentFocus=" in line]
        if len(lines) != 1 or "/" not in lines[0]:
            return "UNKNOWN_FOCUS"
        pkg = re.escape(PACKAGE)
        if re.search(r"(?:^|[\s{])" + pkg + r"/(?:" + pkg + r")?\.MainActivity(?=[\s}]|$)", lines[0]):
            return "MAIN_FOCUS"
        return "OTHER_FOCUS"


def run(plan, step):
    require(step in STEPS)
    reference = None
    if step in REFERENCES:
        plan = dict(plan)
        reference = reference_fields(plan.pop("collection", None), plan["pair"])
    device = Device(plan)
    device.installed()
    focus = device.focus()
    if step != "camera":
        require(focus == "MAIN_FOCUS")
    result = observe(device.dump(), plan["pair"], step, reference)
    after = device.focus()
    device.guard()
    if step == "camera":
        if focus != after:
            focus = "UNKNOWN_FOCUS" if "UNKNOWN_FOCUS" in (focus, after) else "FOCUS_CHANGED"
        return f"{focus} {result}"
    require(after == "MAIN_FOCUS")
    return result


if __name__ == "__main__":
    try:
        require(len(sys.argv) == 2)
        raw = sys.stdin.buffer.read(8193)
        require(len(raw) <= 8192)
        print(run(json.loads(raw), sys.argv[1]))
    except Exception:
        sys.exit("COD_DEVICE_CHECK_STOPPED")
