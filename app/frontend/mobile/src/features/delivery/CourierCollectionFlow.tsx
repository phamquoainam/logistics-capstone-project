import React, { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { randomUUID } from 'expo-crypto';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierCodQuery } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService, MatchedCollection } from './courierDeliveryAssignmentService';
import { CollectionReference } from './CourierCodRecovery';
import type { CourierDeliveryReleaseService } from './courierDeliveryReleaseService';
import type { CourierDeliveryCompletionService } from './courierDeliveryCompletionService';
import type { CourierDeliveryItem, CourierDeliveryLoad } from './courierDeliveryAssignments';
import { parseCourierCompletionDetail, type CourierCompletionDetail } from './courierDeliveryCompletion';
import { parseCourierCodDetail, type CourierCodLookup } from './courierCodCollection';
import type { CodReviewSource } from './CourierCodReview';
import { CourierFailureReview } from './CourierFailureReview';
import { CourierDeliveryCompletionPanel } from './CourierDeliveryCompletionPanel';

interface Props {
  assignments: CourierDeliveryAssignmentService;
  releases?: CourierDeliveryReleaseService;
  service: CourierDeliveryCompletionService;
  load: CourierDeliveryLoad;
  binding: CourierDeliveryItem['binding'];
  onClose(): void;
  onOpenParcel?(parcelId: string): void;
  revealPod?: (panel: React.RefObject<View | null>) => void;
}

type Turn = { id: symbol; sending: boolean; interrupted: boolean; parcel: boolean };

type Stage = { kind: 'loading' | 'failureReceipt' | 'nonCod' | 'posting' | 'unknown' }
  | { kind: 'done'; receipt?: MatchedCollection }
  | { kind: 'blocked'; message: string }
  | { kind: 'photos'; due: string; total: number; otherMissing: number; next?: () => void; refusal?: CourierCodQuery }
  | { kind: 'review'; source: CodReviewSource }
  | { kind: 'confirm'; turn: symbol; lookup: CourierCodLookup; query: CourierCodQuery; due: string; total: number };

class NotInForeground extends Error {}

function explain(error: unknown, check = 'yêu cầu thu hộ') {
  if (error instanceof CourierApiError) {
    if (error.code === 'COD_RECEIPT_REQUIRED') return 'Đơn đã có lệnh thu. Quay lại danh sách để đối chiếu biên nhận.';
    if (error.code === 'COD_FAILURE_RECEIPT_REQUIRED') return 'Đơn COD đã có báo cáo giao thất bại. Mở kiện đã báo để tra biên nhận. Không giao hoặc thu tiền.';
    if (error.status === 403) return 'Bạn không còn quyền thực hiện bước này tại trạm.';
    if (error.status === 401) return 'Phiên đã thay đổi. Hãy đăng nhập lại.';
    if (error.status === 412 || error.status === 404) return 'Phân công đã thay đổi. Quay lại và làm mới danh sách.';
    if (error.status === 409) return 'Trạng thái đơn đã thay đổi. Quay lại và làm mới danh sách.';
    if (error.code === 'INVALID_RESPONSE') return `Dữ liệu ${check} không hợp lệ. Quay lại và làm mới danh sách.`;
  }
  return `Chưa kiểm tra được ${check}. Vui lòng thử lại.`;
}

/** Enable only on a delivery profile that exposes the owning collection-mode contract. */
export function CourierCollectionFlow({ assignments, releases, service, load, binding, onClose, onOpenParcel, revealPod }: Props) {
  const [stage, setStage] = useState<Stage>({ kind: 'loading' });
  const [revision, refresh] = useState(0);
  const turn = useRef<Turn | null>(null);
  const focused = useRef(true);
  const foreground = useRef(AppState.currentState === 'active');
  const reload = () => {
    if (!focused.current || !foreground.current || turn.current?.sending) return;
    turn.current = null;
    setStage({ kind: 'loading' });
    refresh(value => value + 1);
  };
  useEffect(() => {
    const scope: Turn = { id: Symbol(), sending: false, interrupted: false, parcel: false };
    turn.current = scope;
    const live = () => turn.current === scope && !scope.interrupted;
    let check = 'phương thức thu hộ';
    async function loadMode() {
      if (!foreground.current || !focused.current) throw new NotInForeground();
      const { id, version, courierId, siteId, items } = load.assignment;
      const selected = { assignmentId: id, assignmentVersion: version, ...binding };
      if (assignments.routesFailures && assignments.durableReceipts) {
        await assignments.restoreFailure(load, selected);
        if (!live()) return;
      }
      // A transmitted observation can only be reconciled by its original
      // receipt. Do not make this lookup depend on another collection preflight.
      const saved = assignments.routesFailures ? assignments.failureStatus(load, selected) : null;
      if (saved === 'unknown' || saved?.cod) {
        scope.parcel = true;
        setStage({ kind: 'failureReceipt' });
        return;
      }
      const { origin, mode } = await assignments.collectionMode(load, selected);
      if (!live()) return;
      if (mode === 'NON_COD') { scope.parcel = true; setStage({ kind: 'nonCod' }); return; }
      if (mode !== 'COD' || !releases) throw new Error('SOURCE_UNAVAILABLE');
      if (saved) throw new CourierApiError({ status: 409, code: 'FAILURE_CONTEXT_CHANGED' });
      const owner = { origin, courierId, siteId };
      check = 'biên nhận trên thiết bị';
      await assignments.requireNoCodReceipt(owner, selected.shipmentId);
      if (!live()) return;
      check = 'bàn giao tại trạm';
      const release = await releases.detail(id);
      if (!live()) return;
      if (!release.completed) {
        setStage({ kind: 'blocked', message: 'Chưa có biên nhận bàn giao. Kiểm tra lại sau khi hai bên xác nhận.' });
        return;
      }
      check = 'nhãn kiện';
      await releases.labels(release, load);
      check = 'trạng thái kiện';
      const details: CourierCompletionDetail[] = [];
      for (const item of items) {
        if (!live()) return;
        if (item.binding.shipmentId !== selected.shipmentId) continue;
        const value = await service.detail(load, item.binding);
        details.push(parseCourierCompletionDetail(value, {
          assignmentId: id, assignmentVersion: version, ...item.binding,
        }));
      }
      if (!live()) return;
      if (details.some(item => item.state !== 'NONE')) {
        setStage({ kind: 'blocked', message: 'Trạng thái kiện đã thay đổi. Quay lại và làm mới danh sách.' });
        return;
      }
      check = 'số tiền thu hộ';
      const query = { origin, selected, release, details };
      const { body, headers } = await assignments.codDetail(query);
      if (!live()) return;
      const result = parseCourierCodDetail(body, headers, release, courierId, siteId, selected.shipmentId, details);
      const total = result.pending.terms.bookedParcelIds.length;
      const due = String(result.pending.terms.expected.minorUnits).replace(/\B(?=(\d{3})+(?!\d))/g, '.') + ' VND';
      if (result.state === 'AWAITING_POD') {
        // The open panel owns the selected parcel's newer upload and recovery results.
        const others = details.filter(item => item.parcelId !== selected.parcelId && !item.acceptedPodId);
        const nextId = others[0]?.parcelId;
        const next = nextId && onOpenParcel ? () => {
          if (!live() || !foreground.current || !focused.current) return;
          scope.interrupted = true;
          onOpenParcel(nextId);
        } : undefined;
        scope.parcel = true;
        const refusal = assignments.durableReceipts && assignments.canReportFailure(siteId)
          && details.length === total && details.every(item => !item.acceptedPodId) ? query : undefined;
        setStage({ kind: 'photos', due, total, otherMissing: others.length, next, refusal });
        return;
      }
      check = 'biên nhận giao hàng';
      const pending = await service.pending();
      if (!live()) return;
      if (pending) {
        setStage({ kind: 'blocked', message: 'Còn thao tác giao hàng đang chờ đối chiếu. Hãy kiểm tra biên nhận trước khi thu hộ.' });
        return;
      }
      if (!assignments.canConfirmCollection(siteId)) {
        setStage({ kind: 'blocked', message: 'Chưa có quyền xác nhận thu hộ tại trạm này. Không thu tiền.' });
        return;
      }
      setStage({ kind: 'review', source: {
        state: 'CURRENT', selected, body, headers, release, details, actor: courierId, station: siteId,
        commandKey: randomUUID().toLowerCase(),
        onReview(original) {
          if (live()) setStage({ kind: 'confirm', turn: scope.id, lookup: { origin, requested: original.intent, original }, query, due, total });
        },
      } });
    }
    function interrupt() {
      if (!live()) return;
      scope.interrupted = true;
      // Stop preflight immediately. An already sent command must still settle on
      // this same screen, or its matched receipt would disappear after journal cleanup.
      if (!scope.sending) setStage({ kind: 'blocked', message: 'Kiểm tra lại đơn sau khi trở về ứng dụng.' });
      else setStage(current => current.kind === 'done' ? { kind: 'done' } : current);
    }
    const subscription = AppState.addEventListener('change', state => {
      foreground.current = state === 'active';
      if (!foreground.current) interrupt();
    });
    const blur = AppState.addEventListener('blur', () => {
      focused.current = false;
      // Camera and permission dialogs are managed by the parcel panel.
      if (!scope.parcel) interrupt();
    });
    const focus = AppState.addEventListener('focus', () => { focused.current = true; });
    void loadMode().catch(error => {
      if (live()) setStage({ kind: 'blocked', message: error instanceof NotInForeground
        ? 'Kiểm tra lại đơn sau khi trở về ứng dụng.' : explain(error, check) });
    });
    return () => { turn.current = null; subscription.remove(); blur.remove(); focus.remove(); };
  }, [assignments, releases, service, load, binding, onOpenParcel, revision]);

  function close() {
    if (stage.kind === 'confirm') {
      const scope = turn.current;
      if (!scope || scope.id !== stage.turn || scope.sending) return;
      // Retire the financial action before the parent unmounts this parcel.
      turn.current = null;
    }
    onClose();
  }

  async function send() {
    const scope = turn.current;
    if (!scope || scope.interrupted || scope.sending || stage.kind !== 'confirm' || stage.turn !== scope.id) return;
    scope.sending = true;
    setStage({ kind: 'posting' });
    let transmitted = false;
    try {
      const receipt = await assignments.collectCod(stage.lookup, stage.query, {
        active: () => turn.current === scope && !scope.interrupted,
        sending: () => { transmitted = true; },
      });
      if (turn.current === scope) setStage(receipt.state === 'MATCHED'
        ? { kind: 'done', receipt: scope.interrupted ? undefined : receipt } : { kind: 'unknown' });
    } catch (error) {
      if (turn.current !== scope) return;
      if (transmitted || (error instanceof CourierApiError && error.code === 'COD_RECEIPT_REQUIRED')) {
        setStage({ kind: 'unknown' });
        return;
      }
      scope.sending = false;
      setStage({ kind: 'blocked', message: scope.interrupted
        ? 'Kiểm tra lại đơn sau khi trở về ứng dụng.' : 'Chưa gửi lệnh thu. ' + explain(error) });
    }
  }

  if (stage.kind === 'failureReceipt' || (stage.kind === 'nonCod' && assignments.canReportFailure(load.assignment.siteId))
    || (stage.kind === 'photos' && stage.refusal)) {
    return <CourierFailureReview key={[load.assignment.id, load.assignment.version, binding.shipmentId, binding.parcelId].join('/')}
      cod={stage.kind === 'photos' && stage.refusal ? { query: stage.refusal, evidence: { ...stage, refresh: reload } } : undefined}
      receiptOnly={stage.kind === 'failureReceipt'} assignments={assignments} service={service} load={load} binding={binding} onClose={onClose} revealPod={revealPod} />;
  }
  if (stage.kind === 'nonCod' || stage.kind === 'photos') {
    return <CourierDeliveryCompletionPanel service={service} load={load} binding={binding} onClose={onClose}
      revealPod={revealPod} codEvidence={stage.kind === 'photos' ? { ...stage, refresh: reload } : undefined} />;
  }
  if (stage.kind === 'review') return <CourierDeliveryCompletionPanel cod={stage.source} onClose={onClose} />;
  return <View style={styles.section}>
    {stage.kind !== 'posting' && <Pressable accessibilityRole="button" style={styles.button} onPress={close}>
      <Text style={styles.action}>Quay lại danh sách kiện</Text>
    </Pressable>}
    {stage.kind === 'loading' || stage.kind === 'posting' ? <>
      <ActivityIndicator color={courierTheme.colors.action} />
      <Text accessibilityLiveRegion="polite" style={styles.text}>
        {stage.kind === 'loading' ? 'Đang kiểm tra yêu cầu giao hàng…' : 'Đang xác nhận giao hàng và thu hộ…'}
      </Text>
    </> : null}
    {stage.kind === 'blocked' && <>
      <Text accessibilityRole="alert" style={styles.text}>{stage.message}</Text>
      <Pressable accessibilityRole="button" onPress={reload} style={styles.button}>
        <Text style={styles.action}>Kiểm tra lại đơn</Text>
      </Pressable>
    </>}
    {stage.kind === 'confirm' && <>
      <Text accessibilityRole="header" style={styles.action}>Xác nhận giao đủ {stage.total} kiện</Text>
      <Text style={styles.amount}>{stage.due}</Text>
      <Text style={styles.text}>Tiền mặt mô phỏng cho cả đơn. Chỉ xác nhận nếu đã nhận đủ tiền.</Text>
      <Pressable accessibilityRole="button" onPress={() => void send()} style={[styles.button, styles.primary]}>
        <Text style={styles.primaryText}>Xác nhận giao hàng và thu hộ</Text>
      </Pressable>
      <Pressable accessibilityRole="button" onPress={reload} style={styles.button}>
        <Text style={styles.action}>Kiểm tra lại số tiền</Text>
      </Pressable>
    </>}
    {stage.kind === 'done' && <Text accessibilityLiveRegion="polite" style={styles.action}>
      Đã khớp biên nhận thu hộ cho cả đơn. Chưa xác nhận nộp quỹ.
    </Text>}
    {stage.kind === 'done' && stage.receipt && <CollectionReference receipt={stage.receipt} />}
    {stage.kind === 'unknown' && <Text accessibilityRole="alert" style={styles.text}>
      Chưa xác minh được kết quả. Không thu lại tiền. Quay lại danh sách và kiểm tra biên nhận đang chờ.
    </Text>}
  </View>;
}

const styles = StyleSheet.create({
  section: { gap: 8, paddingVertical: 8 },
  button: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center', paddingVertical: 8 },
  action: { color: courierTheme.colors.action, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 16 },
  text: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 15, lineHeight: 22 },
  amount: { color: courierTheme.colors.ink, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 24 },
  primary: { backgroundColor: courierTheme.colors.accent, borderRadius: 8, paddingHorizontal: 12 },
  primaryText: { color: courierTheme.colors.ink, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 16, textAlign: 'center' },
});
