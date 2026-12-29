import { CameraView, useCameraPermissions } from 'expo-camera';
import React, { useRef, useState } from 'react';
import { ActivityIndicator, Platform, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { LoadProgress } from '../../components/CourierVisuals';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import { bookingLabelBarcodeTypes } from '../../platform/evidence/expoPodPhotoCapture';
import { readBookingLabels } from '../../platform/evidence/readBookingLabels';
import type { PendingCourierDeliveryRelease } from '../../platform/secure-storage/courierDeliveryReleaseStorage';
import type { CourierDeliveryLoad } from './courierDeliveryAssignments';
import type { CourierReleaseInput, CourierReleaseWorkspace } from './courierDeliveryRelease';
import type { CourierDeliveryReleaseService } from './courierDeliveryReleaseService';

function message(failure: unknown): string {
  if (failure instanceof CourierApiError) {
    if (failure.status === 401) return 'Phiên đã thay đổi. Vui lòng đăng nhập lại.';
    if (failure.status === 403) return 'Bạn chưa có quyền nhận tải tại Station này.';
    if (failure.code === 'RELEASE_READBACK_MISMATCH') return 'Dữ liệu nhận tải không khớp với xác nhận trước đó. Chọn “Làm mới nhận tải” để kiểm tra lại.';
    if (failure.status === 404 || failure.status === 409 || failure.status === 412) return 'Phân công hoặc tải đã thay đổi. Làm mới để kiểm tra trước khi tiếp tục.';
    if (failure.status === 400) return 'Kiểm tra mã kiện và toàn bộ tải trước khi xác nhận.';
  }
  if (failure instanceof Error && failure.message === 'DELIVERY_RELEASE_PENDING_CHANGED') return 'Thao tác nhận tải đã thay đổi. Kiểm tra lại yêu cầu trước khi tiếp tục.';
  if (failure instanceof Error && failure.message === 'DELIVERY_RELEASE_PENDING_OTHER_CONTEXT') return 'Cần dùng đúng máy chủ và có quyền tại điểm giao nhận ban đầu để khôi phục nhận tải.';
  if (failure instanceof Error && failure.message === 'DELIVERY_RELEASE_PENDING_UNBOUND') return 'Yêu cầu cũ thiếu thông tin máy chủ hoặc điểm giao nhận. Hãy đối chiếu với Station trước khi tiếp tục.';
  if (failure instanceof Error && failure.message === 'DELIVERY_RELEASE_PENDING_OTHER_ACCOUNT') return 'Có thao tác chưa rõ của tài khoản khác trên thiết bị. Cần khôi phục bằng đúng tài khoản đó.';
  if (failure instanceof Error && failure.message.includes('SECURE_STORAGE')) return 'Chưa thể lưu an toàn thao tác trên thiết bị. Chưa gửi yêu cầu.';
  return 'Chưa thể xác minh bàn giao từ Station. Hãy thử lại; chưa có biên nhận không có nghĩa là đã nhận hàng.';
}

function savedCommandText(pending: PendingCourierDeliveryRelease): string {
  const action = pending.input.operation === 'SCAN' ? 'Quét kiện' : 'Xác nhận kiểm đủ tải';
  return `${action} · Phân công ${pending.reference.assignmentId.slice(-8)} · Phiên bản ${pending.reference.assignmentVersion}`;
}

/** An assignment may disappear after a lost write. Recovery stays reachable on Home. */
export function CourierDeliveryReleaseRecovery({ service }: { service: CourierDeliveryReleaseService }) {
  const [pending, setPending] = useState<PendingCourierDeliveryRelease | null>(null);
  const [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [owner, setOwner] = useState<CourierDeliveryReleaseService>();
  const scope = useRef<{ active: boolean; running: boolean } | null>(null);
  React.useEffect(() => {
    const turn = { active: true, running: false };
    scope.current = turn;
    async function restore() {
      let operation: PendingCourierDeliveryRelease | null = null;
      let problem = '';
      try { operation = await service.pending(); }
      catch (failure) { problem = message(failure); }
      if (!turn.active) return;
      setPending(operation);
      setError(problem);
      setNotice('');
      setBusy(false);
      setOwner(service);
    }
    void restore();
    return () => { turn.active = false; };
  }, [service]);

  async function recover() {
    const turn = scope.current;
    if (!turn?.active || turn.running || !pending) return;
    turn.running = true;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const result = await service.retry(pending);
      if (!turn.active) return;
      setPending(null);
      setNotice(result.workspace.completed ? 'Đã xác minh biên nhận bàn giao từ Station.'
        : 'Đã khôi phục thao tác nhận tải. Làm mới nhiệm vụ để xem trạng thái hiện hành.');
    } catch (failure) {
      if (!turn.active) return;
      setError(message(failure));
      try {
        const current = await service.pending();
        if (turn.active) setPending(current);
      } catch (readFailure) {
        if (turn.active) { setPending(null); setError(message(readFailure)); }
      }
    } finally {
      turn.running = false;
      if (turn.active) setBusy(false);
    }
  }
  if (owner !== service || (!pending && !error && !notice)) return null;
  return <View style={styles.section}>
    {pending && <>
      <Text style={styles.text}>{savedCommandText(pending)}</Text>
      <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={() => void recover()}>
        <Text style={styles.action}>Khôi phục nhận tải đã lưu</Text>
      </Pressable>
    </>}
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {notice ? <Text accessibilityLiveRegion="polite" style={styles.text}>{notice}</Text> : null}
  </View>;
}

/** Keep the scanner in view until the Courier asks for the remaining codes. */
function OutstandingLabels({ load, scans }: { load: CourierDeliveryLoad; scans: CourierReleaseWorkspace['scans'] }) {
  const [visible, setVisible] = useState(0);
  const remaining = React.useMemo(() => {
    const checked = new Set(scans.parcelIds);
    return load.labels.filter(label => !checked.has(label.parcelId));
  }, [load, scans]);
  if (!remaining.length) return null;
  const single = remaining.length === 1;
  const pageSize = 5;
  return <View style={styles.outstanding}>
    {single ? <Text style={styles.heading}>Mã kiện chưa quét</Text> :
      <Pressable accessibilityRole="button" accessibilityState={{ expanded: visible > 0 }} style={styles.button}
        onPress={() => setVisible(visible ? 0 : pageSize)}>
        <Text style={styles.action}>{visible ? 'Thu gọn mã chưa quét' : `Xem ${remaining.length} mã chưa quét`}</Text>
      </Pressable>}
    {remaining.slice(0, single ? 1 : visible).map(label =>
      <Text key={label.parcelId} selectable style={styles.text}>{label.barcode}</Text>)}
    {visible > 0 && visible < remaining.length && <Pressable accessibilityRole="button" style={styles.button}
      onPress={() => setVisible(count => count + pageSize)}>
      <Text style={styles.action}>Xem thêm mã chưa quét</Text>
    </Pressable>}
  </View>;
}

/** Genuine scan/attestation inputs; only the owning completed movement proves release. */
export function CourierDeliveryReleasePanel({ selected, service, onAssignmentFailure }: {
  selected: CourierDeliveryLoad;
  service: CourierDeliveryReleaseService;
  onAssignmentFailure?: (failure: unknown) => void;
}) {
  const { id: assignmentId, version: assignmentVersion, siteId, courierId } = selected.assignment;
  const [workspace, setWorkspace] = useState<CourierReleaseWorkspace>(), [labels, setLabels] = useState<CourierDeliveryLoad>();
  const [opened, setOpened] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [uncertain, setUncertain] = useState<PendingCourierDeliveryRelease | null>(null), [checked, setChecked] = useState(false), [barcode, setBarcode] = useState('');
  const [camera, setCamera] = useState(false), [permission, requestPermission] = useCameraPermissions();
  const [cameraReady, setCameraReady] = useState(false), [readingLabel, setReadingLabel] = useState(false);
  const cameraRef = useRef<CameraView>(null);
  const running = useRef(false), live = useRef(true);
  React.useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  function closeCamera() {
    setCameraReady(false);
    setCamera(false);
  }
  function showPending(value: PendingCourierDeliveryRelease | null) {
    if (value && (value.reference.assignmentId !== assignmentId || value.reference.assignmentVersion !== assignmentVersion)) {
      setUncertain(null);
      setNotice('Có thao tác chờ của phân công hoặc phiên bản khác. Thu gọn phân công để kiểm tra yêu cầu đã lưu.');
      return;
    }
    if (value) {
      const { input } = value;
      if (value.siteId !== siteId || value.accountId !== courierId || (input.operation === 'SCAN'
        && !selected.labels.some(label => label.parcelId === input.body.parcelId
          && label.shipmentId === input.body.shipmentId && label.barcode === input.body.barcode))) {
        setUncertain(null);
        setNotice('Thao tác đã lưu không khớp với danh sách kiện. Hãy làm mới nhiệm vụ để kiểm tra.');
        return;
      }
    }
    setUncertain(value);
    if (value) setNotice(savedCommandText(value));
  }
  async function readLabels(current: CourierReleaseWorkspace) {
    try {
      return await service.labels(current, selected);
    } catch (failure) {
      // Only the assignment read can invalidate the parent list. A denial
      // from the separate load-confirmation endpoint stays in this panel.
      if (live.current) onAssignmentFailure?.(failure);
      throw failure;
    }
  }
  async function refresh() {
    if (running.current) return; running.current = true; setBusy(true); setUncertain(null); setOpened(true); setError(''); setNotice(''); setWorkspace(undefined); setLabels(undefined); setChecked(false); closeCamera();
    try {
      const pending = await service.pending();
      if (!live.current) return;
      showPending(pending);
      if (pending) return;
      const current = await service.detail(assignmentId);
      if (!live.current) return;
      const full = await readLabels(current);
      if (live.current) { setWorkspace(current); setLabels(full); setNotice(''); }
    } catch (failure) { if (live.current) setError(message(failure)); }
    finally { running.current = false; if (live.current) setBusy(false); }
  }
  async function execute(input?: CourierReleaseInput) {
    if (running.current || !input && !uncertain || input && !workspace) return;
    running.current = true; setBusy(true); setError(''); setNotice(''); closeCamera(); setChecked(false);
    let received = false;
    try {
      const result = input ? await service.command(workspace!, input) : await service.retry(uncertain!);
      if (!live.current) return;
      received = true;
      setUncertain(null); setBarcode('');
      setWorkspace(undefined); setLabels(undefined);
      // Replay proves the original write, but its scans and canConfirm belong to the original session.
      const current = result.receipt.replayed ? await service.detail(assignmentId) : result.workspace;
      if (!live.current) return;
      const full = await readLabels(current);
      if (!live.current) return;
      setWorkspace(current); setLabels(full);
      setNotice(current.completed ? 'Station đã hoàn tất bàn giao. Biên nhận đã được ghi nhận.'
        : current.courierConfirmed ? 'Đã xác nhận kiểm đủ tải. Đang chờ Station hoàn tất bàn giao.'
        : result.receipt.replayed ? 'Đã khôi phục biên nhận. Số kiện đã quét tính theo phiên hiện tại.'
        : 'Đã đối chiếu kiện với tải được giao.');
    } catch (failure) {
      if (live.current) {
        setWorkspace(undefined); setLabels(undefined);
        if (received) {
          const reason = failure instanceof CourierApiError && ([401, 403, 404, 409, 412].includes(failure.status)
            || failure.code === 'RELEASE_READBACK_MISMATCH')
            ? message(failure) : 'Chưa tải được trạng thái hiện tại. Chọn “Làm mới nhận tải” để thử lại.';
          setError(`Đã có biên nhận cho thao tác này. ${reason}`);
          return;
        }
        setError(message(failure));
        try { const pending = await service.pending(); if (live.current) showPending(pending); }
        catch { if (live.current) { setUncertain(null); setError('Không thể xác minh thao tác đã lưu. Không gửi yêu cầu mới.'); } }
      }
    } finally { running.current = false; if (live.current) setBusy(false); }
  }
  function scan(value: string) {
    if (!workspace || !labels || running.current) return;
    const label = labels.labels.find(item => item.barcode === value);
    if (!label) { closeCamera(); setError('Mã này không thuộc toàn bộ tải được giao. Chưa gửi quét.'); return; }
    if (workspace.scans.parcelIds.includes(label.parcelId)) { closeCamera(); setError('Kiện này đã được đối chiếu.'); return; }
    void execute({ operation: 'SCAN', body: { ...label } });
  }
  async function readLabelPhoto() {
    const view = cameraRef.current;
    if (!view || !cameraReady || running.current) return;
    running.current = true;
    setReadingLabel(true);
    setError('');
    let detected: string | undefined;
    try {
      const codes = await readBookingLabels(view);
      if (codes.length === 1) detected = codes[0];
      else if (live.current) setError(codes.length > 1
        ? 'Trong ảnh có nhiều mã. Hãy đưa một nhãn vào khung.'
        : 'Chưa đọc được mã. Hãy đưa trọn mã in vào khung và thử lại.');
    } catch {
      detected = undefined;
      if (live.current) setError('Không đọc được ảnh từ camera. Hãy thử lại hoặc nhập mã trên kiện.');
    } finally {
      running.current = false;
      if (live.current) setReadingLabel(false);
    }
    if (detected !== undefined && live.current && cameraRef.current === view) scan(detected);
  }
  async function enableCamera() {
    try {
      const actual = permission?.granted ? permission : await requestPermission();
      if (!live.current) return;
      if (actual.granted) { setCamera(true); setError(''); }
      else setError('Camera chưa được cấp quyền. Bạn có thể nhập mã in trên kiện.');
    } catch { if (live.current) setError('Camera chưa khả dụng. Bạn có thể nhập mã in trên kiện.'); }
  }
  const editable = workspace && labels && !workspace.completed && !workspace.courierConfirmed && !uncertain;
  const unavailable = busy || readingLabel;
  // The workspace parser verifies every scan against the exact load. Only the server can allow confirmation.
  const allScanned = workspace != null && workspace.scans.parcelIds.length === workspace.load.items.length;
  const canCheck = allScanned && workspace.canConfirm && !unavailable;
  const canSubmit = canCheck && checked;
  return <View style={styles.section}>
    <Pressable accessibilityRole="button" disabled={unavailable} style={styles.button} onPress={() => void refresh()}><Text style={styles.action}>{opened ? 'Làm mới nhận tải' : 'Nhận tải từ Station'}</Text></Pressable>
    {busy && <ActivityIndicator testID="delivery-release-loading" />}
    {opened && error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {opened && notice ? <Text accessibilityRole="summary" style={styles.text}>{notice}</Text> : null}
    {opened && uncertain && <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={() => void execute()}><Text style={styles.action}>Khôi phục đúng yêu cầu đã lưu</Text></Pressable>}
    {workspace && labels && <View testID="delivery-release-workspace">
      <Text style={styles.heading}>Đối chiếu kiện bàn giao</Text>
      <LoadProgress done={workspace.completed || workspace.courierConfirmed ? workspace.load.items.length
        : workspace.scans.parcelIds.length} total={workspace.load.items.length} />
      {/* Scans belong to this session. A new login can have zero scans for an already confirmed load. */}
      <Text accessibilityLiveRegion="polite" style={styles.heading}>
        {workspace.completed ? `Đã bàn giao ${workspace.load.items.length} kiện`
          : workspace.courierConfirmed ? `Đã kiểm đủ ${workspace.load.items.length} kiện`
          : `Đã đối chiếu ${workspace.scans.parcelIds.length}/${workspace.load.items.length} kiện`}
      </Text>
      {workspace.completed ? <><Text style={styles.text}>Đã hoàn tất bàn giao tại Station.</Text><Text selectable style={styles.text}>Mã bàn giao: {workspace.completed.movementId}</Text></>
        : workspace.courierConfirmed ? <Text style={styles.text}>Bạn đã xác nhận kiểm đủ tải. Chờ Station hoàn tất; người giữ kiện chưa được suy ra từ xác nhận này.</Text> : null}
      {editable && <>
        {!allScanned && <>
          {!busy && !camera && workspace.scans.parcelIds.length > 0 &&
            <OutstandingLabels load={labels} scans={workspace.scans} />}
          <Pressable accessibilityRole="button" disabled={unavailable} style={styles.button} onPress={() => void enableCamera()}><Text style={styles.action}>Quét kiện bằng camera</Text></Pressable>
          {camera && !busy ? <>
            <CameraView ref={cameraRef} testID="delivery-release-camera" style={styles.camera} facing="back"
              barcodeScannerSettings={{ barcodeTypes: bookingLabelBarcodeTypes }} onCameraReady={() => setCameraReady(true)}
              onBarcodeScanned={Platform.OS === 'android' ? undefined : event => scan(event.data)}
              onMountError={() => { closeCamera(); setError('Không mở được camera. Hãy nhập mã trên kiện.'); }} />
            {Platform.OS === 'android' ? <Pressable accessibilityRole="button" accessibilityState={{ busy: readingLabel }}
              disabled={!cameraReady || readingLabel} style={[styles.button, (!cameraReady || readingLabel) && styles.disabled]}
              onPress={() => void readLabelPhoto()}><Text style={styles.action}>{readingLabel ? 'Đang đọc mã…' : 'Chụp để đọc mã'}</Text></Pressable> : null}
          </> : null}
          <TextInput accessibilityLabel="Mã kiện nhận tải" value={barcode} editable={!unavailable} onChangeText={setBarcode} autoCapitalize="none" autoCorrect={false} style={styles.input} placeholder="AP-P-…" />
          <Pressable accessibilityRole="button" disabled={unavailable || !barcode.trim()} style={styles.button} onPress={() => scan(barcode)}><Text style={styles.action}>Đối chiếu mã đã nhập</Text></Pressable>
        </>}
        {allScanned && !workspace.canConfirm && (
          <Text accessibilityLiveRegion="polite" style={styles.text}>
            Chưa thể xác nhận. Chọn “Làm mới nhận tải” để kiểm tra trạng thái tại Station.
          </Text>
        )}
        <Pressable accessibilityRole="checkbox" accessibilityState={{ checked, disabled: !canCheck }} disabled={!canCheck}
          style={styles.button} onPress={() => setChecked(value => !value)}>
          <Text style={styles.text}>{checked ? '☑' : '☐'} Tôi đã kiểm tra đủ toàn bộ tải</Text>
        </Pressable>
        <Pressable accessibilityRole="button" accessibilityState={{ disabled: !canSubmit }} disabled={!canSubmit}
          style={[styles.button, styles.confirm, !canSubmit && styles.confirmDisabled]}
          onPress={() => void execute({ operation: 'CONFIRM', body: { loadChecked: true } })}>
          <Text style={[styles.action, canSubmit && styles.confirmText]}>Xác nhận đã kiểm đủ tải</Text>
        </Pressable>
      </>}
    </View>}
  </View>;
}
const styles = StyleSheet.create({
  section: { borderTopWidth: 1, borderTopColor: courierTheme.colors.border, marginTop: 12, paddingTop: 8, gap: 8 },
  outstanding: { borderStartColor: courierTheme.colors.accent, borderStartWidth: 3, paddingStart: 10, gap: 4 },
  button: { minHeight: courierTheme.minimumTouchSize, paddingVertical: 10, justifyContent: 'center' },
  confirm: { alignItems: 'center', paddingHorizontal: 12, borderRadius: 6, backgroundColor: courierTheme.colors.accent },
  confirmDisabled: { backgroundColor: courierTheme.colors.border },
  confirmText: { color: courierTheme.colors.ink },
  action: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.action },
  text: { fontFamily: 'BeVietnamPro', fontSize: 13, color: courierTheme.colors.ink, lineHeight: 20 }, heading: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.ink },
  error: { fontFamily: 'BeVietnamPro', fontSize: 13, color: '#8a1c17', lineHeight: 20 }, input: { minHeight: courierTheme.minimumTouchSize, borderWidth: 1, borderColor: courierTheme.colors.fieldBorder, borderRadius: 6, padding: 10 },
  camera: { height: 220, marginVertical: 8, overflow: 'hidden', borderRadius: 16 }, disabled: { opacity: 0.5 },
});
