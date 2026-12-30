import { CameraView, useCameraPermissions } from 'expo-camera';
import React, { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, AppState, Image, Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import { createExpoPodPhotoCapture } from '../../platform/evidence/expoPodPhotoCapture';
import type { PendingCourierCompletion } from '../../platform/secure-storage/courierCompletionStorage';
import type { CourierDeliveryLoad, CourierDeliveryItem } from './courierDeliveryAssignments';
import { type CourierDeliveryAddress, sameCompletionReference, type CourierCompletionDetail, type CourierCompletionReference } from './courierDeliveryCompletion';
import { PodDraftSaveError, samePendingCompletion, type CourierDeliveryCompletionService } from './courierDeliveryCompletionService';
import type { CapturedPodPhoto, CourierPodPhotoCapture } from './courierPodPhoto';
import { CourierFailureDraft, type FailureReview, hasFailureOptions } from './CourierFailureDraft';
import { CourierCodReview, type CodReviewSource } from './CourierCodReview';

function invalidatesCapture(failure: unknown): boolean {
  return failure instanceof CourierApiError && [401, 403, 404, 409, 412].includes(failure.status);
}
function message(failure: unknown): string {
  if (failure instanceof CourierApiError) {
    if (failure.status === 401) return 'Phiên đã thay đổi. Vui lòng đăng nhập lại.';
    if (failure.status === 403) return 'Bạn chưa có quyền xác nhận giao kiện này.';
    if ([404,409,412].includes(failure.status)) return 'Phân công hoặc trạng thái kiện đã thay đổi. Kiểm tra lại trên máy chủ trước khi tiếp tục.';
    if (failure.status === 422) return 'Ảnh không được chấp nhận. Kiểm tra lại ảnh và yêu cầu đã lưu.';
    if (failure.status === 400) return 'Thông tin ảnh hoặc kiện không hợp lệ.';
  }
  if (failure instanceof Error) {
    if (failure.message === 'COMPLETION_PENDING_CHANGED') return 'Yêu cầu đã lưu đã thay đổi. Kiểm tra lại trước khi tiếp tục.';
    if (failure.message === 'COMPLETION_PENDING_OTHER_CONTEXT') return 'Có yêu cầu chưa rõ kết quả thuộc tài khoản hoặc máy chủ khác trên thiết bị. Hãy trở về đúng tài khoản và máy chủ để khôi phục.';
    if (failure.message === 'POD_LOCAL_FILE_UNAVAILABLE') return 'Ảnh tạm không còn hoặc đã thay đổi. Kiểm tra kết quả trên máy chủ; chưa thể gửi lại ảnh này.';
    if (failure.message.includes('SECURE_STORAGE')) return 'Chưa thể lưu yêu cầu an toàn trên thiết bị. Chưa gửi thao tác mới.';
  }
  return 'Chưa thể xác minh kết quả. Hãy kiểm tra trên máy chủ trước khi tiếp tục.';
}
function fact(value: CourierCompletionDetail): string {
  return value.state === 'DELIVERED' ? `Máy chủ đã ghi nhận giao kiện lúc ${new Date(value.deliveredAt!).toLocaleString('vi-VN')}.`
    : value.acceptedPodId ? 'Máy chủ đã chấp nhận ảnh POD. Kiện chưa được xác nhận đã giao.' : 'Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận.';
}
interface RecoveryProps {
  service: CourierDeliveryCompletionService;
  selected?: CourierCompletionReference;
  onResolved?: (value: CourierCompletionDetail) => void;
  onInvalidated?: () => void;
  onPendingChange?: (value: PendingCourierCompletion | null) => void;
}
export function CourierDeliveryCompletionRecovery({
  service, selected, onResolved, onInvalidated, onPendingChange,
}: RecoveryProps) {
  const [pending, setPending] = useState<PendingCourierCompletion | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [owner, setOwner] = useState<CourierDeliveryCompletionService | null>(null);
  const scope = useRef<{ active: boolean; running: boolean } | null>(null);
  useEffect(() => {
    const turn = { active: true, running: false };
    scope.current = turn;
    async function restore() {
      let value: PendingCourierCompletion | null = null;
      let problem = '';
      try {
        value = await service.pending();
      } catch (failure) {
        problem = message(failure);
      }
      if (!turn.active) return;
      setPending(value);
      setBusy(false);
      setNotice('');
      setError(problem);
      setOwner(service);
    }
    void restore();
    return () => { turn.active = false; };
  }, [service]);
  if (owner !== service) return null;
  const mismatch = !!pending && !!selected && !sameCompletionReference(pending.reference, selected);
  async function recover(action: 'RETRY' | 'READ' | 'DISCARD') {
    const turn = scope.current;
    if (!turn?.active || turn.running || !pending || mismatch) return;
    turn.running = true;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      if (action === 'DISCARD') {
        await service.discardStaged(pending);
        if (turn.active) setNotice('Đã bỏ ảnh chưa gửi.');
      } else {
        const value = await (action === 'READ' ? service.reconcile(pending) : service.retry(pending));
        if (!turn.active) return;
        if (onResolved) onResolved(value);
        else setNotice(fact(value));
      }
    } catch (failure) {
      if (turn.active) {
        if (invalidatesCapture(failure)) onInvalidated?.();
        setError(message(failure));
      }
    } finally {
      if (turn.active) {
        try {
          const next = await service.pending();
          if (turn.active) {
            setPending(next);
            onPendingChange?.(next);
          }
        } catch (failure) {
          if (turn.active) {
            setPending(null);
            setError(message(failure));
          }
        }
      }
      turn.running = false;
      if (turn.active) setBusy(false);
    }
  }
  if (mismatch) return (
    <Text accessibilityRole="alert" style={styles.text}>
      Có yêu cầu giao hàng khác đang chờ. Quay lại danh sách để kiểm tra yêu cầu đã lưu.
    </Text>
  );
  if(!pending&&!error&&!notice)return null;
  return <View style={styles.section}>
    {pending&&<><Text style={styles.text}>{pending.kind === 'CLEANUP'
      ? 'Ảnh đã gửi. Hãy kiểm tra lại kết quả của kiện này. Không cần chụp lại.'
      : 'Có yêu cầu giao hàng cần kiểm tra kết quả.'}</Text>
      {pending.kind !== 'CLEANUP' && <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={()=>void recover('RETRY')}><Text style={styles.action}>{pending.kind === 'COMPLETE' ? 'Gửi lại xác nhận đã giao kiện' : 'Gửi lại đúng yêu cầu giao hàng đã lưu'}</Text></Pressable>}
      <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={()=>void recover('READ')}><Text style={styles.action}>Kiểm tra kết quả giao hàng trên máy chủ</Text></Pressable>
      {pending.kind==='STAGING'&&<Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={()=>void recover('DISCARD')}><Text style={styles.action}>Bỏ ảnh chưa gửi</Text></Pressable>}</>}
    {busy&&<ActivityIndicator/>}{error?<Text accessibilityRole="alert" style={styles.error}>{error}</Text>:null}{notice?<Text accessibilityLiveRegion="polite" style={styles.text}>{notice}</Text>:null}
  </View>;
}
interface ParcelProps {
  cod?: never;
  service: CourierDeliveryCompletionService;
  /** Absent until a current, scoped failure source is available. */
  failureReview?: FailureReview;
  codEvidence?: { due: string; total: number; otherMissing: number; next?(): void; refresh(): void };
  load: CourierDeliveryLoad;
  binding: CourierDeliveryItem['binding'];
  onClose(): void;
  captureFactory?: typeof createExpoPodPhotoCapture;
  revealPod?: (panel: React.RefObject<View | null>) => void;
}

// Collection mode admits pending work only. An explicit status read must never
// mount a command, open a camera, consume a journal or infer that cash was paid.
export function CourierDeliveryResult({ service, load, binding, onClose }: Pick<ParcelProps, 'service' | 'load' | 'binding' | 'onClose'>) {
  const [result, setResult] = useState<{ service: typeof service; load: typeof load; binding: typeof binding;
    detail?: CourierCompletionDetail; error?: string }>();
  const { detail, error } = result?.service === service && result.load === load && result.binding === binding ? result : {};
  useEffect(() => {
    let active = true;
    const source = { service, load, binding };
    const interrupt = () => {
      active = false;
      setResult({ ...source, error: 'Đã đóng kết quả. Quay lại danh sách để kiểm tra lại.' });
    };
    const blur = AppState.addEventListener('blur', interrupt);
    const change = AppState.addEventListener('change', state => { if (state !== 'active') interrupt(); });
    async function read() {
      if (AppState.currentState !== 'active') return interrupt();
      try {
        const value = await service.detail(load, binding);
        if (active) setResult({ ...source, detail: value });
      } catch (failure) {
        if (!active) return;
        let problem = 'Chưa thể xác minh kết quả giao. Quay lại danh sách và thử lại.';
        if (failure instanceof CourierApiError) {
          if (failure.status === 403) problem = 'Bạn không còn quyền xem kết quả giao kiện này.';
          else if ([401, 404, 409, 412].includes(failure.status)) problem = message(failure);
        }
        setResult({ ...source, error: problem });
      }
    }
    void read();
    return () => { active = false; blur.remove(); change.remove(); };
  }, [service, load, binding]);
  const label = load.labels.find(item => item.parcelId === binding.parcelId && item.shipmentId === binding.shipmentId);
  return <View style={styles.section}>
    <Text accessibilityRole="header" style={styles.heading}>Kết quả giao hàng</Text>
    <Text selectable style={styles.text}>{label?.barcode}</Text>
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text>
      : detail ? <View accessibilityLiveRegion="polite">
        <Text style={styles.text}>{fact(detail)}</Text>
        {detail.state === 'DELIVERED' && detail.acceptedPodId && <Text style={styles.text}>Đã xác nhận ảnh POD.</Text>}
      </View> : <ActivityIndicator accessibilityLabel="Đang kiểm tra kết quả giao" color={courierTheme.colors.action} />}
    <Pressable accessibilityRole="button" style={styles.button} onPress={onClose}>
      <Text style={styles.action}>Quay lại danh sách kiện</Text>
    </Pressable>
  </View>;
}

/** One selected Parcel replaces the release scanner, keeping only one camera mounted. */
export function CourierDeliveryCompletionPanel(props: ParcelProps | { cod: CodReviewSource; onClose(): void }) {
  // COD is shipment-wide. Never mount single-parcel completion or its recovery for this selection.
  if ('cod' in props) return <CourierCodReview source={props.cod} onClose={props.onClose} />;
  return <ParcelCompletion {...props} />;
}

function ParcelCompletion({service,load,binding,onClose,captureFactory=createExpoPodPhotoCapture,revealPod,failureReview,codEvidence}:ParcelProps) {
  const panel = useRef<View>(null);
  const draftScope = React.useMemo(() => ({ service, load, binding, failureReview }),
    [service, load, binding, failureReview]);
  const [draft, setDraft] = useState<{ scope: typeof draftScope; turn: object } | null>(null);
  const focused = useRef(true);
  const foreground = useRef(AppState.currentState === 'active');
  const draftTurn = useRef<object | null>(null);
  const cameraStart = useRef<{ requesting: boolean } | null>(null);
  const [askingPermission, setAskingPermission] = useState(false);
  useEffect(() => () => { draftTurn.current = null; }, [draftScope]);
  const revealActions = () => revealPod?.(panel);
  const [detail,setDetail]=useState<CourierCompletionDetail|null>(null),[pending,setPending]=useState<PendingCourierCompletion|null>(null),[busy,setBusy]=useState(true),[error,setError]=useState(''),[camera,setCamera]=useState(false),[ready,setReady]=useState(false),[photo,setPhoto]=useState<CapturedPodPhoto|null>(null),[sequence,setSequence]=useState(0);
  // Android may deliver an old press after blur and focus, before React renders.
  // Retire the controls synchronously, preserving the photo and any in-flight request.
  const [checked, setChecked] = useState(false);
  const [controlTurn, setControlTurn] = useState(0);
  const currentTurn = useRef(0);
  function canPress() {
    return live.current && focused.current && foreground.current && !running.current
      && currentTurn.current === controlTurn;
  }
  const cameraRef=useRef<CameraView|null>(null),readyRef=useRef(false),live=useRef(true),running=useRef(false);const [permission,requestPermission]=useCameraPermissions();
  const capture=useRef<CourierPodPhotoCapture|null>(null);
  const captureTurn = useRef<object | null>(null);
  const [shown, setAddress] = useState<{
    address: CourierDeliveryAddress; service: ParcelProps['service']; binding: ParcelProps['binding']; load: ParcelProps['load'];
  } | null>(null);
  const address = shown?.service === service && shown.binding === binding && shown.load === load ? shown.address : null;
  const addressTurn = useRef<object | null>(null);
  function hideAddress() {
    addressTurn.current = null;
    setAddress(null);
  }
  function closeDraft() {
    draftTurn.current = null;
    setDraft(null);
  }
  useEffect(() => {
    function interrupt() {
      // The system permission prompt itself can cause blur. A background
      // transition always retires the tap, even if access is granted later.
      if (!foreground.current || !cameraStart.current?.requesting) cameraStart.current = null;
      setControlTurn(++currentTurn.current);
      setChecked(false);
      hideAddress();
      closeDraft();
    }
    const visibility = AppState.addEventListener('change', state => {
      foreground.current = state === 'active';
      if (!foreground.current) interrupt();
    });
    // Android can obscure the Activity without changing AppState.
    const blur = AppState.addEventListener('blur', () => { focused.current = false; interrupt(); });
    const focus = AppState.addEventListener('focus', () => { focused.current = true; });
    return () => { cameraStart.current = null; addressTurn.current = null; visibility.remove(); blur.remove(); focus.remove(); };
  }, [service, load, binding]);
  const [failedStage, setFailedStage] = useState<PendingCourierCompletion | null>(null);
  const [cleanupPending, setCleanupPending] = useState(false);
  useEffect(()=>{live.current=true;const owned=captureFactory(()=>cameraRef.current,()=>readyRef.current);capture.current=owned;return()=>{live.current=false;readyRef.current=false;capture.current=null;try{owned.clear();}catch{/* No foreign cache paths are removed after a failed exact cleanup. */}};},[captureFactory]);
  useEffect(()=>{let current=true;void Promise.all([service.detail(load,binding),service.pending()]).then(([value,original])=>{if(current){setDetail(value);setPending(original);}}).catch(failure=>{if(current){setDetail(null);setError(message(failure));}}).finally(()=>{if(current)setBusy(false);});return()=>{current=false;};},[service,load,binding]);
  async function run(action: () => Promise<CourierCompletionDetail>, submittingPhoto = false) {
    if (!canPress()) return;
    running.current = true;
    setBusy(true);
    setError('');
    setChecked(false);
    hideAddress();
    let unsent: PendingCourierCompletion | undefined;
    let current: CourierCompletionDetail | undefined;
    try {
      const value = await action();
      if (live.current) {
        applyDetail(value);
        current = value;
      }
    } catch (failure) {
      if (!live.current) return;
      if (submittingPhoto && failure instanceof PodDraftSaveError) {
        unsent = failure.staging;
      } else {
        if (invalidatesCapture(failure)) retireCapture();
        setDetail(null);
        setError(message(failure));
      }
    } finally {
      let retain = false;
      try {
        const saved = await service.pending();
        if (live.current) {
          if (saved) current = undefined;
          setPending(saved);
          setSequence(value => value + 1);
          if (failedStage && !samePendingCompletion(saved, failedStage)) retireCapture();
          if (unsent && photo) {
            const staged = samePendingCompletion(saved, unsent);
            if (staged || samePendingCompletion(saved, pending)) {
              photo.metadata();
              setFailedStage(staged ? unsent : null);
              retain = true;
              setError('Chưa lưu được ảnh trên thiết bị. Ảnh chưa gửi. Hãy thử lại trước khi rời màn hình.');
            } else {
              setDetail(null);
              setError(message(new Error('COMPLETION_PENDING_CHANGED')));
            }
          }
        }
      } catch (failure) {
        current = undefined;
        if (live.current) {
          setDetail(null);
          setError(message(failure));
        }
      }
      // Once a request may have left the device, only the journal can recover it.
      if (submittingPhoto && !retain && captureTurn.current) clearLocalPhoto();
      running.current = false;
      if (live.current) setBusy(false);
    }
    return current;
  }
  async function showAddress() {
    let destination: CourierDeliveryAddress | null = null;
    const turn = {};
    const fresh = await run(async () => {
      addressTurn.current = turn;
      const result = await service.destination(load, binding);
      destination = result.deliveryAddress;
      return result.detail;
    });
    if (live.current && turn === addressTurn.current && fresh?.state === 'NONE' && destination) {
      setAddress({ address: destination, service, binding, load });
    }
  }
  async function startDelivery() {
    // A parcel can stay open while access, the accepted POD or the pending request changes.
    if (running.current || !focused.current || !foreground.current) return;
    const turn = { requesting: false };
    cameraStart.current = turn;
    const fresh = await run(() => service.detail(load, binding));
    if (cameraStart.current !== turn) return;
    cameraStart.current = null;
    if (live.current && fresh?.state === 'NONE' && !fresh.acceptedPodId) await openCamera();
  }
  async function openFailureDraft(offer: FailureReview) {
    if (!canPress()) return;
    const turn = {};
    draftTurn.current = turn;
    const fresh = await run(() => service.detail(load, binding));
    if (draftTurn.current !== turn) return;
    if (fresh?.state === 'NONE' && fresh.acceptedPodId === null
      && sameCompletionReference(fresh, offer.reference)) setDraft({ scope: draftScope, turn });
    else draftTurn.current = null;
  }
  function clearLocalPhoto(): boolean {
    // clear() invalidates the preview even if removing its file fails. Only the
    // capture owner retains the file for retry. Server results stay independent.
    if (!live.current || !capture.current) return false;
    captureTurn.current = null;
    setFailedStage(null);
    setPhoto(null);
    try {
      capture.current.clear();
      setCleanupPending(false);
      return true;
    } catch {
      setCleanupPending(true);
      return false;
    }
  }
  function retireCapture() {
    readyRef.current = false;
    setReady(false);
    setCamera(false);
    if (captureTurn.current) clearLocalPhoto();
  }
  function applyDetail(value: CourierCompletionDetail) {
    if (value.acceptedPodId) retireCapture();
    setDetail(value);
    setChecked(false);
  }
  async function openCamera() {
    if (running.current || !focused.current || !foreground.current) return;
    // Keep an existing preview valid while permission for a retake is pending.
    const turn = captureTurn.current ??= {};
    const start = { requesting: !permission?.granted };
    cameraStart.current = start;
    try {
      if (start.requesting) {
        running.current = true;
        setBusy(true);
        setAskingPermission(true);
        setError('');
      }
      const allowed = !start.requesting || (await requestPermission()).granted;
      if (!live.current || captureTurn.current !== turn || cameraStart.current !== start) return;
      if (!allowed) { setError('Cần quyền camera để chụp ảnh giao hàng.'); return; }
      setError('');
      if (!clearLocalPhoto()) return;
      captureTurn.current = {};
      readyRef.current = false;
      setReady(false);
      setCamera(true);
    }
    catch (failure) {
      if (live.current && captureTurn.current === turn && cameraStart.current === start) setError(message(failure));
    } finally {
      if (cameraStart.current === start) cameraStart.current = null;
      if (start.requesting) {
        running.current = false;
        if (live.current) { setAskingPermission(false); setBusy(false); }
      }
    }
  }
  async function takePhoto() {
    const turn = captureTurn.current;
    if (!turn || !canPress() || !readyRef.current) return;
    running.current=true;setBusy(true);setError('');
    try {
      const original = service.captureScope(load, binding);
      const value = await capture.current!.capture({ requireCurrent: () => {
        if (!live.current || turn !== captureTurn.current) throw new Error('PHOTO_SCOPE_CHANGED');
        original.requireCurrent();
      } });
      if (live.current && turn === captureTurn.current) { setPhoto(value); setCamera(false); }
    } catch (failure) {
      if (live.current && turn === captureTurn.current) {
        if (invalidatesCapture(failure)) { retireCapture(); setDetail(null); }
        setError(message(failure));
      }
    }
    finally{running.current=false;if(live.current)setBusy(false);}
  }
  const selected = { assignmentId: load.assignment.id, assignmentVersion: load.assignment.version, ...binding };
  const canReplace = !!pending && !pending.prior && (pending.kind === 'RESERVE' || pending.kind === 'UPLOAD')
    && sameCompletionReference(pending.reference, selected);
  const barcode=load.labels.find(label=>label.parcelId===binding.parcelId&&label.shipmentId===binding.shipmentId)?.barcode;
  const stagedDraft = failedStage && photo && pending?.kind === 'STAGING'
    && samePendingCompletion(failedStage, pending) ? failedStage : null;
  const canCapture = detail?.state === 'NONE' && !detail.acceptedPodId && (!pending || canReplace || !!stagedDraft);
  const capturing = canCapture && (camera || !!photo);
  const review = failureReview && hasFailureOptions(failureReview)
    && sameCompletionReference(failureReview.reference, selected)
    && detail?.state === 'NONE' && detail.acceptedPodId === null
    && sameCompletionReference(detail, selected) && barcode && !busy && !error && !pending
    && !capturing && !failedStage && !cleanupPending ? failureReview : null;
  if (review && draft?.scope === draftScope) return (
    <View ref={panel} collapsable={false} style={styles.section} onLayout={revealActions}>
      <Text selectable style={styles.text}>{barcode}</Text>
      <CourierFailureDraft review={{ ...review, onReview(reference, observation) {
        if (draftTurn.current !== draft.turn || !foreground.current || !focused.current) return;
        closeDraft();
        review.onReview(reference, observation);
      } }} onCancel={closeDraft} />
    </View>
  );
  const codProgress = codEvidence && detail?.state === 'NONE' && sameCompletionReference(detail, selected)
    && !busy && !pending && !error && !cleanupPending && !failedStage
    ? codEvidence.total - codEvidence.otherMissing - (detail.acceptedPodId ? 0 : 1) : null;
  const status = detail && <Text accessibilityLiveRegion="polite" style={styles.text}>{fact(detail)}</Text>;
  const policy = <Text style={styles.text}>Chụp một ảnh JPEG hoặc PNG tối đa 5 MiB. Ảnh được giữ riêng trong 7 ngày sau khi máy chủ chấp nhận.</Text>;
  // Keep the parcel, media and controls together even before the ScrollView can reveal the expanded panel.
  return <View ref={panel} collapsable={false} style={styles.section} testID="courier-delivery-completion">
    <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={onClose}><Text style={styles.action}>Quay lại danh sách kiện</Text></Pressable>
    <Text accessibilityRole="header" style={styles.heading}>Chi tiết kiện</Text><Text selectable style={styles.text}>{barcode}</Text>
    {askingPermission
      ? <Text accessibilityLiveRegion="polite" style={styles.text} testID="delivery-pod-permission">Đang chờ quyền camera…</Text>
      : busy && <ActivityIndicator accessibilityLabel="Đang kiểm tra trạng thái kiện" color={courierTheme.colors.action} testID="delivery-completion-loading"/>}
    {error?<Text accessibilityRole="alert" style={styles.error}>{error}</Text>:null}
    {codEvidence && !capturing && <View style={styles.destination}>
      <Text style={styles.heading}>Thu hộ cả đơn · {codEvidence.total} kiện</Text>
      <Text style={styles.heading}>{codEvidence.due}</Text>
      {codProgress !== null && <Text accessibilityLiveRegion="polite" style={styles.action}>
        Đã nhận ảnh của {codProgress}/{codEvidence.total} kiện
      </Text>}
      <Text style={styles.text}>Tiền mặt mô phỏng. Chỉ xác nhận thu một lần sau khi đủ ảnh của tất cả kiện.</Text>
    </View>}
    {!capturing && status}
    {detail?.state === 'NONE' && !capturing && !pending && !busy && <View style={styles.destination}>
      {address && <View accessibilityLiveRegion="polite">
        <Text accessibilityRole="header" style={styles.heading}>Địa chỉ giao</Text>
        <Text style={styles.text}>{address.addressLine}</Text>
        <Text style={styles.text}>{address.locality}, {address.administrativeArea}</Text>
      </View>}
      <Pressable accessibilityRole="button" accessibilityState={{ expanded: !!address }}
        style={styles.button} onPress={address ? hideAddress : () => void showAddress()}>
        <Text style={styles.action}>{address ? 'Ẩn địa chỉ giao' : 'Xem địa chỉ giao'}</Text>
      </Pressable>
    </View>}
    {cleanupPending && <>
      <Text accessibilityRole="alert" style={styles.error}>Chưa thể xóa ảnh tạm trên thiết bị. Hãy thử xóa lại để bảo vệ thông tin người nhận.</Text>
      <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={clearLocalPhoto}>
        <Text style={styles.action}>Thử xóa lại ảnh tạm</Text>
      </Pressable>
    </>}
    {!(stagedDraft && capturing) && <CourierDeliveryCompletionRecovery
      service={service}
      selected={selected}
      key={sequence}
      onPendingChange={setPending}
      onInvalidated={() => {
        hideAddress();
        retireCapture();
        setDetail(null);
        setChecked(false);
      }}
      onResolved={value => {
        if (!sameCompletionReference(value, selected)) return;
        setError('');
        applyDetail(value);
      }}
    />}
    {canCapture&&<>
      {canReplace&&<Text style={styles.text}>Ảnh cũ chưa được máy chủ chấp nhận. Bạn có thể chụp ảnh thay thế; yêu cầu cũ được giữ đến khi máy chủ xác nhận.</Text>}
      {!capturing && policy}
      {!camera && !photo && !cleanupPending && <Pressable key={`start-${controlTurn}`} accessibilityRole="button"
        accessibilityState={{ disabled: busy }} disabled={busy}
        style={[styles.button, styles.primary, busy && styles.disabled]}
        onPress={() => { if (canPress()) void (canReplace ? openCamera() : startDelivery()); }}>
        {!canReplace && <Text style={styles.primaryText}>Bắt đầu giao</Text>}
        <Text style={canReplace ? styles.primaryText : styles.cameraHint}>Mở camera chụp ảnh POD</Text>
      </Pressable>}
      {review && <Pressable accessibilityRole="button" style={styles.button}
        onPress={() => void openFailureDraft(review)}>
        <Text style={styles.action}>Không giao được kiện</Text>
      </Pressable>}
      {/* Expo's delayed white shutter overlay can outlive this camera when capture opens the preview. */}
      {camera&&<><CameraView ref={cameraRef} facing="back" animateShutter={false} style={styles.camera} onLayout={revealActions} testID="delivery-pod-camera" onCameraReady={()=>{readyRef.current=true;setReady(true);}} onMountError={()=>{readyRef.current=false;setReady(false);setCamera(false);setError('Không mở được camera. Hãy thử lại.');}}/>
        <Pressable key={`shutter-${controlTurn}`} accessibilityRole="button" onLayout={revealActions} disabled={busy||!ready}
          style={[styles.button,styles.primary,(busy||!ready)&&styles.disabled]} onPress={() => void takePhoto()}>
          <Text style={styles.primaryText}>Chụp ảnh POD</Text>
        </Pressable></>}
      {photo&&<><Image testID="delivery-pod-preview" source={{uri:photo.previewUri()}} style={styles.photo} onLayout={revealActions} accessibilityLabel="Ảnh POD vừa chụp"/>
        <Pressable key={`send-${controlTurn}`} accessibilityRole="button" disabled={busy} style={[styles.button,styles.primary,busy&&styles.disabled]}
          onPress={() => void run(() => stagedDraft ? service.retry(stagedDraft, photo)
            : canReplace ? service.replacePhoto(load,binding,photo,pending) : service.sendPhoto(load,binding,photo), true)}>
          <Text style={styles.primaryText}>{stagedDraft ? 'Thử lưu và gửi ảnh' : canReplace ? 'Gửi ảnh thay thế' : 'Gửi ảnh POD này'}</Text>
        </Pressable>
        {stagedDraft ? <Pressable key={`discard-${controlTurn}`} accessibilityRole="button" disabled={busy} style={styles.button} onLayout={revealActions}
          onPress={() => void run(async () => {
            await service.discardStaged(stagedDraft);
            clearLocalPhoto();
            return service.detail(load, binding);
          })}><Text style={styles.action}>Bỏ ảnh chưa gửi</Text></Pressable>
        : <Pressable key={`retake-${controlTurn}`} accessibilityRole="button" disabled={busy} style={styles.button}
          onLayout={revealActions} onPress={() => { if (canPress()) void openCamera(); }}>
          <Text style={styles.action}>Chụp lại ảnh POD</Text>
        </Pressable>}</>}
      {capturing && status}
      {capturing && policy}
    </>}
    {codEvidence && codProgress !== null && detail?.acceptedPodId && !capturing && <>
      {codEvidence.otherMissing > 0 && codEvidence.next && <Pressable accessibilityRole="button"
        style={[styles.button, styles.primary]} onPress={codEvidence.next}>
        <Text style={styles.primaryText}>Mở kiện tiếp theo cần ảnh</Text>
      </Pressable>}
      <Pressable accessibilityRole="button" style={styles.button} onPress={codEvidence.refresh}>
        <Text style={styles.action}>Kiểm tra ảnh của cả đơn</Text>
      </Pressable>
    </>}
    {!codEvidence && detail?.state === 'NONE' && detail.acceptedPodId && !pending && <React.Fragment key={`confirm-${controlTurn}`}>
      <Pressable accessibilityRole="checkbox" accessibilityState={{ checked, disabled: busy }} disabled={busy}
        style={styles.button} onPress={() => { if (canPress()) setChecked(!checked); }}>
        <Text style={styles.text}>{checked ? '☑' : '☐'} Tôi đã trao kiện này cho người nhận</Text>
      </Pressable>
      <Pressable accessibilityRole="button" accessibilityState={{ disabled: busy || !checked }} disabled={busy || !checked}
        style={[styles.button, styles.primary, (!checked || busy) && styles.disabled]}
        onPress={() => { if (checked) void run(() => service.complete(load, binding, detail, true)); }}>
        <Text style={styles.primaryText}>Xác nhận đã giao kiện</Text>
      </Pressable>
    </React.Fragment>}
    <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={()=>void run(()=>service.detail(load,binding))}><Text style={styles.action}>Làm mới trạng thái giao kiện</Text></Pressable>
  </View>;
}
const styles = StyleSheet.create({
  section: { borderTopWidth: 1, borderTopColor: courierTheme.colors.border, paddingTop: 10, gap: 8 },
  button: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center', paddingVertical: 10 },
  primary: { backgroundColor: courierTheme.colors.accent, paddingHorizontal: 12, borderRadius: 8 },
  primaryText: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '700', textAlign: 'center' },
  action: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.action },
  text: { fontFamily: 'BeVietnamPro', fontSize: 13, color: courierTheme.colors.ink, lineHeight: 20 },
  heading: { fontFamily: 'BeVietnamPro', fontSize: 15, fontWeight: '600', color: courierTheme.colors.ink },
  error: { fontFamily: 'BeVietnamPro', fontSize: 13, color: '#8a1c17', lineHeight: 20 },
  destination: { backgroundColor: courierTheme.colors.canvas, paddingHorizontal: 12, paddingTop: 4, borderRadius: 8 },
  cameraHint: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 19, textAlign: 'center' },
  camera: { height: 240 },
  photo: { height: 240, resizeMode: 'contain' },
  disabled: { opacity: 0.55 },
});
