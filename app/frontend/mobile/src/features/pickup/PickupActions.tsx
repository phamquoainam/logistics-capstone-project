import React, { useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { CameraView, useCameraPermissions } from 'expo-camera';
import { courierTheme } from '../../components/courierTheme';
import { readBookingLabels } from '../../platform/evidence/readBookingLabels';
import { usePickupView } from './usePickupView';
import type { PickupCommand, PickupDetail, PickupLookup } from './courierPickup';

type Reason = Extract<PickupLookup, { kind: 'FAIL' }>['reason'];
type Decision = { failed: false; checked: boolean } | { failed: true; reason: Reason | null };
export const failureLabels: Record<Reason, string> = {
  SENDER_ABSENT: 'Người gửi vắng mặt',
  GOODS_NOT_READY: 'Người gửi chưa chuẩn bị đủ hàng',
  HANDOVER_REFUSED: 'Người gửi từ chối giao hàng',
  INACCESSIBLE: 'Không tiếp cận được điểm lấy hàng',
};

function Button({ title, onPress, disabled = false, secondary = false }:
  { title: string; onPress: () => void; disabled?: boolean; secondary?: boolean }) {
  return <Pressable accessibilityRole="button" disabled={disabled} accessibilityState={{ disabled }}
    style={({ pressed }) => [styles.button, secondary && styles.secondary, (disabled || pressed) && styles.dim]}
    onPress={onPress}>
    <Text style={[styles.buttonText, secondary && styles.label]}>{title}</Text>
  </Pressable>;
}

export function PickupActions({ task, retry, send, queue, queued = [] }: {
  task: PickupDetail; retry?: PickupLookup; send: (command: PickupCommand) => void;
  queue?: (command: PickupCommand) => void; queued?: string[];
}) {
  const [permission, requestPermission] = useCameraPermissions();
  const [camera, setCamera] = useState(false);
  const [offline, setOffline] = useState(false);
  const [ready, setReady] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const { view, setView, isCurrent } = usePickupView<Decision>(() => retry?.kind === 'FAIL'
    ? { failed: true, reason: retry.reason } : { failed: false, checked: false });
  const checked = !view.failed && view.checked;
  const reason = view.failed ? view.reason : null;
  const cameraRef = useRef<CameraView>(null);
  const active = useRef(true);
  const reading = useRef(false);
  useEffect(() => {
    active.current = true;
    return () => { active.current = false; };
  }, []);
  const scanIds = task.parcels.flatMap(item => item.scanId ? [item.scanId] : []);
  const complete = scanIds.length === task.parcelCount;
  const available = retry?.kind === 'SCAN'
    ? task.parcels.some(item => item.parcelId === retry.parcelId && !item.scanId)
    : retry?.kind !== 'COLLECT' || complete;

  async function openCamera(local = false) {
    if (reading.current) return;
    reading.current = true;
    setBusy(true);
    setMessage('');
    try {
      const allowed = permission?.granted || (await requestPermission()).granted;
      if (!active.current) return;
      if (allowed) { setOffline(local); setReady(false); setCamera(true); }
      else setMessage('Hãy cho phép dùng camera trong cài đặt để quét nhãn.');
    } catch {
      if (active.current) setMessage('Không mở được camera. Hãy thử lại.');
    } finally {
      reading.current = false;
      if (active.current) setBusy(false);
    }
  }

  async function capture() {
    const view = cameraRef.current;
    if (!view || !ready || reading.current) return;
    reading.current = true;
    setBusy(true);
    setMessage('');
    try {
      const codes = await readBookingLabels(view);
      if (!active.current || cameraRef.current !== view) return;
      if (codes.length !== 1) {
        setMessage(codes.length ? 'Chỉ đưa một nhãn vào khung.' : 'Chưa đọc được mã. Đưa trọn nhãn vào khung và thử lại.');
        return;
      }
      const barcode = codes[0];
      const parcel = task.parcels.find(p => barcode === 'AP-P-' + p.parcelId.replace(/-/g, ''));
      if (!parcel) { setMessage('Mã này không thuộc nhiệm vụ đang mở.'); return; }
      if (parcel.scanId) { setMessage('Kiện này đã được quét.'); return; }
      if (queued.includes(parcel.parcelId)) { setMessage('Kiện này đã có trong hàng đợi.'); return; }
      if (retry?.kind === 'SCAN' && parcel.parcelId !== retry.parcelId) {
        setMessage('Hãy quét lại đúng kiện của lần gửi chưa có biên nhận.');
        return;
      }
      const command = { kind: 'SCAN', body: { barcode, parcelId: parcel.parcelId, shipmentId: task.shipmentId } } as const;
      if (offline) {
        setCamera(false);
        queue?.(command);
      } else send(command);
    } catch {
      if (active.current) setMessage('Không xử lý được ảnh nhãn. Hãy thử lại.');
    } finally {
      reading.current = false;
      if (active.current) setBusy(false);
    }
  }

  if (!available) return <Text accessibilityRole="alert" style={styles.error}>
    Dữ liệu kiện đã thay đổi. Quay lại danh sách để tra biên nhận gốc.
  </Text>;
  return <View style={styles.section}>
    {retry && <Text accessibilityRole="alert" style={styles.error}>
      Chưa tìm thấy biên nhận. Chỉ gửi lại nếu bạn đã kiểm tra đúng thao tác trước.
    </Text>}
    {message && <Text accessibilityRole="alert" style={styles.error}>{message}</Text>}
    {view.failed ? <>
      <Text style={styles.label}>Lý do không lấy được hàng</Text>
      {(Object.keys(failureLabels) as Reason[]).filter(item => retry?.kind !== 'FAIL' || item === retry.reason)
        .map(item => <Pressable accessibilityRole="radio" key={item} accessibilityState={{ checked: reason === item }}
          style={[styles.option, reason === item && styles.selected]} onPress={() => setView({ failed: true, reason: item })}>
          <Text style={styles.label}>{failureLabels[item]}</Text>
        </Pressable>)}
      <Button key={reason} disabled={!reason} title={retry ? 'Gửi lại báo cáo chưa lấy được hàng' : 'Xác nhận không lấy được hàng'}
        onPress={() => { if (reason && isCurrent()) send({ kind: 'FAIL', body: { reason } }); }} />
      {!retry && <Button secondary title="Hủy báo cáo" onPress={() => setView({ failed: false, checked: false })} />}
    </> : <>
      {!complete && !camera && !queued.length && <Button disabled={busy} title={retry ? 'Quét lại kiện chưa có biên nhận' : 'Quét nhãn lấy hàng'}
        onPress={() => void openCamera()} />}
      {queue && !retry && !camera && task.parcels.some(p => !p.scanId && !queued.includes(p.parcelId)) &&
        <Button disabled={busy} secondary title="Quét để gửi sau" onPress={() => void openCamera(true)} />}
      {camera && <>
        {offline && <Text style={styles.label}>Chỉ lưu nhãn trên thiết bị. Chưa xác nhận lấy hàng.</Text>}
        <CameraView testID="pickup-camera" ref={cameraRef} facing="back" style={styles.camera}
          onCameraReady={() => setReady(true)}
          onMountError={() => { setCamera(false); setMessage('Camera không khả dụng. Hãy thử mở lại.'); }} />
        <Button disabled={busy || !ready} title={busy ? 'Đang đọc mã…' : offline ? 'Đọc mã và lưu chờ gửi'
          : retry ? 'Đọc mã và gửi lại' : 'Chụp để đọc mã'}
          onPress={() => void capture()} />
        <Button secondary disabled={busy} title="Đóng camera" onPress={() => { setCamera(false); setMessage(''); }} />
      </>}
      {complete && !queued.length && <>
        <Pressable accessibilityRole="checkbox" accessibilityState={{ checked }}
          onPress={() => setView(previous => previous.failed ? previous : { failed: false, checked: !previous.checked })}
          style={[styles.option, checked && styles.selected]}>
          <Text style={styles.label}>{checked ? '✓ ' : '□ '}Tôi đã nhận đủ {task.parcelCount} kiện từ người gửi</Text>
        </Pressable>
        <Button title={retry ? 'Gửi lại xác nhận đã lấy' : 'Xác nhận đã lấy'} disabled={!checked}
          onPress={() => { if (checked && isCurrent()) send({ kind: 'COLLECT', body: { received: true, scanIds } }); }} />
      </>}
      {!camera && !retry && !queued.length && <Button secondary disabled={busy} title="Báo không lấy được"
        onPress={() => { setView({ failed: true, reason: null }); setMessage(''); }} />}
    </>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  section: { gap: 10 },
  button: { justifyContent: 'center', alignItems: 'center', minHeight: minimumTouchSize, borderRadius: 8,
    padding: 12, backgroundColor: colors.accent },
  buttonText: { color: colors.ink, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 16 },
  secondary: { backgroundColor: colors.canvas },
  dim: { opacity: 0.55 },
  label: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '600' },
  option: { borderWidth: 1, borderColor: colors.fieldBorder, padding: 12, minHeight: minimumTouchSize,
    borderRadius: 8, justifyContent: 'center' },
  selected: { borderColor: colors.action, borderLeftWidth: 5, backgroundColor: '#EBFABD' },
  camera: { width: '100%', aspectRatio: 1 },
  error: { color: '#a32922', fontFamily: 'BeVietnamPro', fontSize: 16, lineHeight: 22 },
});
