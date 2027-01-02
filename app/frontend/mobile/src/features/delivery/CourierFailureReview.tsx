import React, { useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { randomUUID } from 'expo-crypto';
import { courierTheme } from '../../components/courierTheme';
import type { CourierCodQuery } from '../../platform/api/courierNativeApi';
import { CourierDeliveryCompletionPanel } from './CourierDeliveryCompletionPanel';
import type { CourierDeliveryAssignmentService } from './courierDeliveryAssignmentService';
import type { CourierDeliveryCompletionService } from './courierDeliveryCompletionService';
import type { CourierDeliveryItem, CourierDeliveryLoad } from './courierDeliveryAssignments';
import { reasons, outcomes, sites, paymentReason, type FailureObservation, type FailureReason } from './courierFailureObservation';
import type { FailureReview } from './CourierFailureDraft';
import type { FailureResult } from './courierFailureReport';
import type { HandbackSelection } from '../returns/courierHandbacks';

interface Props {
  receiptOnly: boolean;
  cod?: { query: CourierCodQuery; evidence: { due: string; total: number; otherMissing: number; next?(): void; refresh(): void } };
  assignments: CourierDeliveryAssignmentService;
  service: CourierDeliveryCompletionService;
  load: CourierDeliveryLoad;
  binding: CourierDeliveryItem['binding'];
  onClose(): void;
  revealPod?: (panel: React.RefObject<View | null>) => void;
}

type Stage = 'detail' | 'posting' | 'checking' | 'unknown' | 'blocked' | (FailureResult & { cod?: true })
  | { entry: FailureObservation; turn: number };

export function CourierFailureReview({ receiptOnly, cod, assignments, service, load, binding, onClose, revealPod }: Props) {
  const selected = useMemo(() => ({ assignmentId: load.assignment.id,
    assignmentVersion: load.assignment.version, ...binding }), [load, binding]);
  const [stage, setStage] = useState<Stage>(() => {
    try {
      const saved = assignments.failureStatus(load, selected);
      // Scope may have changed while reopening. Never fall through to a new
      // report, POD or a cached result without the normal parcel preflight.
      if (receiptOnly) return saved === 'unknown' || saved?.cod ? saved : 'blocked';
      return saved ?? 'detail';
    } catch { return 'blocked'; }
  });
  const turn = useRef(0);
  const [handback, setHandback] = useState<'idle' | 'sending' | 'unknown' | 'denied' | HandbackSelection>(() => {
    if (!assignments.canRequestHandback(load.assignment.siteId)) return 'denied';
    try { return assignments.handbackRequestStatus(load, selected) ?? 'idle'; }
    catch { return 'denied'; }
  });
  const focused = useRef(true);
  const live = useRef(true);
  const busy = useRef(false);
  const barcode = load.labels.find(item => item.parcelId === binding.parcelId
    && item.shipmentId === binding.shipmentId)?.barcode;
  useEffect(() => {
    live.current = true;
    const blur = AppState.addEventListener('blur', () => {
      focused.current = false;
      turn.current++;
      setStage(old => typeof old === 'object' && 'entry' in old ? 'detail' : old);
    });
    const focus = AppState.addEventListener('focus', () => { focused.current = true; });
    return () => { live.current = false; blur.remove(); focus.remove(); };
  }, []);
  const offer = useMemo<FailureReview>(() => ({
    reference: selected,
    codCount: cod?.evidence.total,
    reasons: (Object.keys(reasons) as FailureReason[]).filter(reason => !!cod || !paymentReason(reason)),
    onReview: (_, entry) => {
      if (live.current && focused.current && AppState.currentState === 'active')
        setStage({ entry, turn: ++turn.current });
    },
  }), [selected, cod]);

  async function send() {
    const entry = typeof stage === 'object' && 'entry' in stage ? stage : null;
    const epoch = turn.current;
    const active = () => live.current && focused.current && AppState.currentState === 'active' && turn.current === epoch;
    if (busy.current || !active() || (entry ? entry.turn !== epoch : stage !== 'unknown')) return;
    busy.current = true;
    setStage(entry ? 'posting' : 'checking');
    try {
      const result = await assignments.submitFailure(load, selected, entry
        ? { observation: entry.entry, key: randomUUID().toLowerCase(), confirmed: true,
          cod: cod && { query: cod.query, service } } : 'receipt', active);
      if (live.current) setStage(result);
    } catch {
      if (!live.current) return;
      try { setStage(assignments.failureStatus(load, selected) ?? 'blocked'); }
      catch { setStage('blocked'); }
    } finally {
      turn.current++;
      busy.current = false;
    }
  }

  async function requestHandback() {
    const epoch = turn.current;
    const active = () => live.current && focused.current && AppState.currentState === 'active' && epoch === turn.current;
    if (busy.current || !active() || (handback !== 'idle' && handback !== 'unknown')) return;
    const lookup = handback === 'unknown';
    busy.current = true; setHandback('sending');
    try {
      const saved = await assignments.requestHandback(load, selected,
        lookup ? 'receipt' : { key: randomUUID().toLowerCase(), confirmed: true }, active);
      if (active()) setHandback(saved);
    } catch {
      if (live.current) {
        try { setHandback(assignments.handbackRequestStatus(load, selected) ?? 'denied'); }
        catch { setHandback('denied'); }
      }
    } finally { busy.current = false; }
  }

  if (stage === 'detail') return <CourierDeliveryCompletionPanel service={service} load={load}
    binding={binding} onClose={onClose} revealPod={revealPod} failureReview={offer} codEvidence={cod?.evidence} />;

  const waiting = stage === 'posting' || stage === 'checking';
  return <View style={styles.panel}>
    <Text style={styles.title} accessibilityRole="header">Giao không thành công</Text>
    <Text selectable style={styles.code}>{barcode}</Text>
    {waiting && <><ActivityIndicator color={courierTheme.colors.action} />
      <Text accessibilityLiveRegion="polite" style={styles.text}>
        {stage === 'checking' ? 'Đang tra biên nhận…' : 'Đang gửi xác nhận…'}
      </Text></>}
    {typeof stage === 'object' && 'entry' in stage && <>
      <Text style={styles.title}>{reasons[stage.entry.reason]}</Text>
      <Text style={styles.text}>{outcomes[stage.entry.outcome]}</Text>
      <Text style={styles.text}>{sites[stage.entry.site]}</Text>
      {stage.entry.note && <Text style={styles.text}>Ghi chú · {stage.entry.note}</Text>}
      {stage.entry.proposedAt && <Text style={styles.text}>Hẹn giao lại · {new Date(stage.entry.proposedAt)
        .toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })} (giờ Việt Nam)</Text>}
      {cod && <Text style={styles.title}>Cả đơn COD · {cod.evidence.total} kiện · Chưa thu tiền</Text>}
      <Text style={styles.text}>Bạn vẫn giữ kiện sau khi báo. Chỉ bàn giao khi trạm xác nhận.</Text>
      <Pressable accessibilityRole="button" style={styles.primary} onPress={() => void send()}>
        <Text style={styles.submit}>Xác nhận giao thất bại</Text>
      </Pressable>
      <Pressable accessibilityRole="button" style={styles.back} onPress={() => { turn.current++; setStage('detail'); }}>
        <Text style={styles.title}>Hủy và quay lại kiện</Text>
      </Pressable>
    </>}
    {stage === 'unknown' && <>
      <Text accessibilityRole="alert" style={styles.text}>Chưa xác minh được kết quả. Hãy giữ kiện và tra biên nhận gốc. Không báo lại.</Text>
      <Pressable accessibilityRole="button" style={styles.primary} onPress={() => void send()}>
        <Text style={styles.submit}>Tra biên nhận</Text>
      </Pressable>
    </>}
    {stage === 'blocked' && <Text accessibilityRole="alert" style={styles.text}>
      Không thể xác minh quyền và trạng thái kiện. Hãy kiểm tra lại phân công.
    </Text>}
    {typeof stage === 'object' && 'attemptId' in stage && <>
      <Text accessibilityLiveRegion="polite" style={styles.title}>Đã ghi nhận lần giao thất bại</Text>
      <Text selectable style={styles.text}>Mã lần giao {stage.attemptId}</Text>
      <Text style={styles.text}>{new Date(stage.recordedAt).toLocaleString('vi-VN')}</Text>
      <Text style={styles.text}>Bạn vẫn giữ kiện. Chờ điều phối viên hướng dẫn bước tiếp theo.</Text>
      {stage.cod && <Text style={styles.text}>Cả đơn COD chưa giao. Không thu tiền hoặc chụp ảnh giao hàng.</Text>}
      {assignments.canRequestHandback(load.assignment.siteId) && <>
        {handback === 'idle' && <>
          <Text style={styles.text}>{stage.cod
            ? 'Yêu cầu trả về trạm áp dụng cho tất cả kiện của đơn. Bạn vẫn giữ các kiện cho đến khi trạm nhận.'
            : 'Nếu không còn đủ điều kiện giao lại, yêu cầu hệ thống xác minh trạm nhận lại. Thao tác này chưa bàn giao kiện.'}</Text>
          <Pressable accessibilityRole="button" style={styles.primary} onPress={() => void requestHandback()}>
            <Text style={styles.submit}>Yêu cầu trả về trạm</Text>
          </Pressable>
        </>}
        {handback === 'sending' && <Text accessibilityLiveRegion="polite" style={styles.text}>Đang xác minh yêu cầu trả trạm…</Text>}
        {handback === 'unknown' && <>
          <Text accessibilityRole="alert" style={styles.text}>Chưa xác nhận được yêu cầu trả trạm. Tra cứu yêu cầu gốc trước khi thao tác tiếp; không gửi yêu cầu mới.</Text>
          <Pressable accessibilityRole="button" style={styles.primary} onPress={() => void requestHandback()}>
            <Text style={styles.submit}>Tra yêu cầu trả trạm</Text>
          </Pressable>
        </>}
        {handback === 'denied' && <Text accessibilityRole="alert" style={styles.text}>Chưa xác minh được điều kiện trả trạm. Giữ kiện và liên hệ điều phối viên.</Text>}
        {typeof handback === 'object' && <>
          <Text accessibilityLiveRegion="polite" style={styles.title}>Đã ghi nhận yêu cầu trả trạm</Text>
          <Text selectable style={styles.text}>Mã yêu cầu {handback.requestId}</Text>
          {stage.cod && <Text style={styles.text}>Đủ {handback.parcels.length} kiện của đơn COD</Text>}
          <Text style={styles.text}>Quay lại màn hình chính → Trả về trạm để đọc trạm được chỉ định và xác nhận bàn giao. Bạn vẫn giữ kiện cho đến khi trạm nhận thành công.</Text>
        </>}
      </>}
    </>}
    {!waiting && !(typeof stage === 'object' && 'entry' in stage) &&
      <Pressable accessibilityRole="button" style={styles.back} onPress={onClose}>
        <Text style={styles.title}>Quay lại danh sách kiện</Text>
      </Pressable>}
  </View>;
}

const styles = StyleSheet.create({
  panel: { gap: 12, paddingVertical: 12 },
  title: { color: courierTheme.colors.action, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 17 },
  code: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, borderLeftWidth: 4, borderColor: courierTheme.colors.accent, paddingLeft: 8 },
  text: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, lineHeight: 23 },
  back: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center' },
  primary: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center', backgroundColor: courierTheme.colors.accent,
    alignItems: 'center', padding: 12, borderRadius: 8 },
  submit: { color: courierTheme.colors.ink, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 16 },
});
