import { CameraView, scanFromURLAsync, useCameraPermissions, type BarcodeType } from 'expo-camera';
import React, { useRef, useState } from 'react';
import { ActivityIndicator, Platform, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import { adoptExpoCameraCachePhoto, captureExpoCameraPicture } from '../../platform/evidence/expoPodPhotoCapture';
import type { CourierDeliveryLoad } from './courierDeliveryAssignments';
import { PodPhotoFailure } from './courierPodPhoto';
import type { CourierReleaseInput, CourierReleaseWorkspace } from './courierDeliveryRelease';
import type { CourierDeliveryReleaseService } from './courierDeliveryReleaseService';

const releaseBarcodeTypes: BarcodeType[] = ['code128', 'qr'];

function message(failure: unknown): string {
  if (failure instanceof CourierApiError) {
    if (failure.status === 401) return 'Phiên đã thay đổi. Vui lòng đăng nhập lại.';
    if (failure.status === 403) return 'Bạn chưa có quyền nhận tải tại Station này.';
    if (failure.status === 404 || failure.status === 409 || failure.status === 412) return 'Phân công hoặc tải đã thay đổi. Làm mới để kiểm tra trước khi tiếp tục.';
    if (failure.status === 400) return 'Kiểm tra mã kiện và toàn bộ tải trước khi xác nhận.';
  }
  if (failure instanceof Error && failure.message === 'DELIVERY_RELEASE_PENDING_OTHER_ACCOUNT') return 'Có thao tác chưa rõ của tài khoản khác trên thiết bị. Cần khôi phục bằng đúng tài khoản đó.';
  if (failure instanceof Error && failure.message.includes('SECURE_STORAGE')) return 'Chưa thể lưu an toàn thao tác trên thiết bị. Chưa gửi yêu cầu.';
  return 'Chưa thể xác minh bàn giao từ Station. Hãy thử lại; chưa có biên nhận không có nghĩa là đã nhận hàng.';
}

/** An assignment may disappear after a lost write. Recovery stays reachable on Home. */
export function CourierDeliveryReleaseRecovery({ service }: { service: CourierDeliveryReleaseService }) {
  const [pending, setPending] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const live = useRef(true), running = useRef(false);
  React.useEffect(() => {
    live.current = true;
    void service.pending().then(value => { if (live.current) setPending(value !== null); })
      .catch(failure => { if (live.current) setError(message(failure)); });
    return () => { live.current = false; };
  }, [service]);
  async function recover() {
    if (running.current) return; running.current = true; setBusy(true); setError('');
    try {
      const result = await service.retry();
      if (live.current) { setPending(false); setNotice(result.workspace.completed ? 'Đã xác minh biên nhận bàn giao từ Station.' : 'Đã khôi phục thao tác nhận tải. Làm mới nhiệm vụ để xem trạng thái hiện hành.'); }
    } catch (failure) {
      if (live.current) setError(message(failure));
      try { const value = await service.pending(); if (live.current) setPending(value !== null); } catch { /* Preserve failure and do not disclose another account's command. */ }
    } finally { running.current = false; if (live.current) setBusy(false); }
  }
  if (!pending && !error && !notice) return null;
  return <View style={styles.section}>
    {pending && <><Text style={styles.text}>Có thao tác nhận tải đã lưu cần xác minh kết quả.</Text><Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={() => void recover()}><Text style={styles.action}>Khôi phục nhận tải đã lưu</Text></Pressable></>}
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {notice ? <Text style={styles.text}>{notice}</Text> : null}
  </View>;
}

/** Genuine scan/attestation inputs; only the owning completed movement proves release. */
export function CourierDeliveryReleasePanel({ assignmentId, service }: { assignmentId: string; service: CourierDeliveryReleaseService }) {
  const [workspace, setWorkspace] = useState<CourierReleaseWorkspace>(), [labels, setLabels] = useState<CourierDeliveryLoad>();
  const [opened, setOpened] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [uncertain, setUncertain] = useState(false), [checked, setChecked] = useState(false), [barcode, setBarcode] = useState('');
  const [camera, setCamera] = useState(false), [permission, requestPermission] = useCameraPermissions();
  const [cameraReady, setCameraReady] = useState(false), [readingLabel, setReadingLabel] = useState(false);
  const cameraRef = useRef<CameraView>(null);
  const running = useRef(false), live = useRef(true);
  React.useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  function closeCamera() {
    setCameraReady(false);
    setCamera(false);
  }
  async function refresh() {
    if (running.current) return; running.current = true; setBusy(true); setOpened(true); setError(''); setNotice(''); setWorkspace(undefined); setLabels(undefined); setChecked(false); closeCamera();
    try {
      const pending = await service.pending();
      if (!live.current) return;
      setUncertain(pending !== null);
      if (pending) { setNotice('Có thao tác đã lưu chưa rõ kết quả. Khôi phục đúng yêu cầu trước khi quét tiếp.'); return; }
      const current = await service.detail(assignmentId), full = await service.labels(current);
      if (live.current) { setWorkspace(current); setLabels(full); setNotice(''); }
    } catch (failure) { if (live.current) setError(message(failure)); }
    finally { running.current = false; if (live.current) setBusy(false); }
  }
  async function execute(input?: CourierReleaseInput) {
    if (running.current || !input && !uncertain || input && !workspace) return;
    running.current = true; setBusy(true); setError(''); closeCamera(); setChecked(false);
    try {
      const result = input ? await service.command(workspace!, input) : await service.retry();
      if (!live.current) return;
      setUncertain(false); setBarcode('');
      // Recovery may belong to another formerly assigned load. Do not combine it
      // with this screen's assignment, labels or future actions.
      setWorkspace(undefined); setLabels(undefined);
      setNotice(result.workspace.completed ? 'Station đã hoàn tất bàn giao. Biên nhận đã được ghi nhận.'
        : result.workspace.courierConfirmed ? 'Đã xác nhận kiểm đủ tải. Đang chờ Station hoàn tất bàn giao.' : 'Đã đối chiếu kiện với tải được giao.');
      if (result.workspace.load.reference.assignmentId === assignmentId) {
        const full = await service.labels(result.workspace); if (live.current) { setWorkspace(result.workspace); setLabels(full); }
      }
    } catch (failure) {
      if (live.current) {
        setWorkspace(undefined); setLabels(undefined); setError(message(failure));
        try { const pending = await service.pending(); if (live.current) setUncertain(pending !== null); }
        catch { if (live.current) { setUncertain(false); setError('Không thể xác minh thao tác đã lưu. Không gửi yêu cầu mới.'); } }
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
      const picture = await captureExpoCameraPicture(view, 1);
      const photo = adoptExpoCameraCachePhoto(picture.uri);
      let decodeTimer: ReturnType<typeof setTimeout> | undefined;
      try {
        const results = await Promise.race([
          scanFromURLAsync(photo.uri, releaseBarcodeTypes),
          new Promise<never>((_, reject) => {
            decodeTimer = setTimeout(() => reject(new Error('Camera label decoding timed out')), 12_000);
          }),
        ]);
        const codes = [...new Set(results.map(result => result.data))];
        if (codes.length === 1) detected = codes[0];
        else if (live.current) setError(codes.length > 1
          ? 'Trong ảnh có nhiều mã. Hãy đưa một nhãn vào khung.'
          : 'Chưa đọc được mã. Hãy đưa trọn mã in vào khung và thử lại.');
      } finally {
        clearTimeout(decodeTimer);
        photo.remove();
      }
    } catch (failure) {
      detected = undefined;
      if (live.current) setError(failure instanceof PodPhotoFailure && failure.code === 'PHOTO_CLEANUP_UNAVAILABLE'
        ? 'Chưa thể dọn ảnh tạm. Hãy thử lại hoặc nhập mã trên kiện.'
        : 'Không đọc được ảnh từ camera. Hãy thử lại hoặc nhập mã trên kiện.');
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
  return <View style={styles.section}>
    <Pressable accessibilityRole="button" disabled={unavailable} style={styles.button} onPress={() => void refresh()}><Text style={styles.action}>{opened ? 'Làm mới nhận tải' : 'Nhận tải từ Station'}</Text></Pressable>
    {busy && <ActivityIndicator testID="delivery-release-loading" />}
    {opened && error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {opened && notice ? <Text accessibilityRole="summary" style={styles.text}>{notice}</Text> : null}
    {opened && uncertain && <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={() => void execute()}><Text style={styles.action}>Khôi phục đúng yêu cầu đã lưu</Text></Pressable>}
    {workspace && labels && <View testID="delivery-release-workspace">
      <Text style={styles.heading}>Đã đối chiếu {workspace.scans.parcelIds.length}/{workspace.load.items.length} kiện</Text>
      {workspace.completed ? <><Text style={styles.text}>Đã hoàn tất bàn giao tại Station.</Text><Text selectable style={styles.text}>Mã bàn giao: {workspace.completed.movementId}</Text></>
        : workspace.courierConfirmed ? <Text style={styles.text}>Bạn đã xác nhận kiểm đủ tải. Chờ Station hoàn tất; người giữ kiện chưa được suy ra từ xác nhận này.</Text> : null}
      {editable && <>
        <Pressable accessibilityRole="button" disabled={unavailable} style={styles.button} onPress={() => void enableCamera()}><Text style={styles.action}>Quét kiện bằng camera</Text></Pressable>
        {camera && !busy ? <>
          <CameraView ref={cameraRef} testID="delivery-release-camera" style={styles.camera} facing="back"
            barcodeScannerSettings={{ barcodeTypes: releaseBarcodeTypes }} onCameraReady={() => setCameraReady(true)}
            onBarcodeScanned={event => scan(event.data)} onMountError={() => { closeCamera(); setError('Không mở được camera. Hãy nhập mã trên kiện.'); }} />
          {Platform.OS === 'android' ? <Pressable accessibilityRole="button" accessibilityState={{ busy: readingLabel }}
            disabled={!cameraReady || readingLabel} style={[styles.button, (!cameraReady || readingLabel) && styles.disabled]}
            onPress={() => void readLabelPhoto()}><Text style={styles.action}>{readingLabel ? 'Đang đọc mã…' : 'Chụp để đọc mã'}</Text></Pressable> : null}
        </> : null}
        <TextInput accessibilityLabel="Mã kiện nhận tải" value={barcode} editable={!unavailable} onChangeText={setBarcode} autoCapitalize="none" autoCorrect={false} maxLength={37} style={styles.input} placeholder="AP-P-…" />
        <Pressable accessibilityRole="button" disabled={unavailable || !barcode} style={styles.button} onPress={() => scan(barcode.trim())}><Text style={styles.action}>Đối chiếu mã đã nhập</Text></Pressable>
        <Pressable accessibilityRole="checkbox" accessibilityState={{ checked, disabled: unavailable || !workspace.canConfirm }} disabled={unavailable || !workspace.canConfirm}
          style={styles.button} onPress={() => setChecked(value => !value)}><Text style={styles.text}>{checked ? '☑' : '☐'} Tôi đã kiểm tra đủ toàn bộ tải</Text></Pressable>
        <Pressable accessibilityRole="button" disabled={unavailable || !workspace.canConfirm || !checked} style={[styles.button, (!workspace.canConfirm || !checked) && styles.disabled]}
          onPress={() => void execute({ operation: 'CONFIRM', body: { loadChecked: true } })}><Text style={styles.action}>Xác nhận đã kiểm đủ tải</Text></Pressable>
      </>}
    </View>}
  </View>;
}
const styles = StyleSheet.create({
  section: { borderTopWidth: 1, borderTopColor: '#d9e0e6', marginTop: 12, paddingTop: 8, gap: 8 },
  button: { minHeight: 44, paddingVertical: 10, justifyContent: 'center' },
  action: { fontSize: 14, fontWeight: '600', color: '#0f52ba' },
  text: { fontSize: 13, color: '#344a60', lineHeight: 20 }, heading: { fontSize: 14, fontWeight: '600', color: '#12263a' },
  error: { fontSize: 13, color: '#8a1c17', lineHeight: 20 }, input: { minHeight: 44, borderWidth: 1, borderColor: '#bcc9d6', borderRadius: 6, padding: 10 },
  camera: { height: 220, marginVertical: 8 }, disabled: { opacity: 0.5 },
});
