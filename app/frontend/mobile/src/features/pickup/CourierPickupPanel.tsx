import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { useCourierFocus } from '../../platform/useCourierFocus';
import { courierTheme } from '../../components/courierTheme';
import { CourierIcon, LoadProgress } from '../../components/CourierVisuals';
import { siteAllows } from '../../platform/api/courierNativeApi';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { PickupCommand, PickupDetail, PickupLookup, PickupPage, PickupReceipt, PickupSelection,
  HandoverState, PickupHandover, PickupHandovers, PickupTeam } from './courierPickup';
import type { CourierPickupService } from './courierPickupService';
import { failureLabels, PickupActions } from './PickupActions';
import { usePickupView } from './usePickupView';
import { scanRetryAt, type ScanStatus } from './pickupScanQueue';

const conflicts = {
  CHANGED: 'Phân công hoặc kiện đã thay đổi.',
  DENIED: 'Quyền truy cập đã thay đổi.',
  KEY: 'Mã thao tác đã được dùng với dữ liệu khác.',
  EXPIRED: 'Đã hết thời hạn gửi nhãn.',
  SCANNED: 'Đã có lượt quét khác cho kiện này.',
};

type Props = { service: CourierPickupService; sites: CourierSite[] };
type Display = { mode: 'loading' } | { mode: 'hidden' } | { mode: 'error'; message: string }
  | { mode: 'sending' } | { mode: 'checking' }
  | { mode: 'queue'; rows: ScanStatus[]; confirmedKey?: string; error?: string; connection?: string }
  | { mode: 'station' }
  | { mode: 'handovers'; page: PickupHandovers; cursors: string[] }
  | { mode: 'receipt'; saved: PickupReceipt; selected?: PickupSelection; cursors: string[] }
  | { mode: 'list'; page: PickupPage; cursors: string[]; pending?: PickupLookup }
  | { mode: 'detail'; detail: PickupDetail; selected: PickupSelection; cursors: string[]; pending?: PickupLookup; queued: string[] };

function windowText({ slot }: Pick<PickupSelection, 'slot'>) {
  const format = new Intl.DateTimeFormat('vi-VN', { timeZone: slot.zone, hour: '2-digit', minute: '2-digit',
    day: '2-digit', month: '2-digit', year: 'numeric', hourCycle: 'h23' });
  return 'Từ ' + format.format(new Date(slot.start)) + '\nĐến ' + format.format(new Date(slot.end));
}

function failureMessage(error: unknown) {
  if (error instanceof CourierApiError) {
    if (error.status === 401) return 'Phiên đã hết hạn. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa có quyền xem nhiệm vụ lấy hàng tại trạm này.';
    if (error.code === 'PICKUP_OUTCOME_UNKNOWN')
      return 'Chưa tìm thấy biên nhận. Tải lại danh sách để kiểm tra lệnh gốc trước khi thử lại.';
    if (error.code === 'PICKUP_COMMAND_CLOSED')
      return 'Phân công đã thay đổi. Máy chủ xác nhận thao tác trước chưa được ghi nhận. Hãy tải lại danh sách.';
    if ([404, 409, 412].includes(error.status)) return 'Phân công hoặc quyền truy cập đã thay đổi. Hãy tải lại danh sách.';
  }
  return 'Chưa tải được nhiệm vụ lấy hàng. Kiểm tra kết nối rồi thử lại.';
}

function Action({ title, onPress, testID, disabled, label, expanded }: {
  title: string; onPress: () => void; testID?: string; disabled?: boolean; label?: string; expanded?: boolean;
}) {
  return <Pressable testID={testID} accessibilityRole="button" accessibilityLabel={label}
    disabled={disabled} accessibilityState={{ disabled: !!disabled, expanded }} onPress={onPress}
    style={({ pressed }) => [styles.action, pressed && styles.pressed]}>
    <Text style={disabled ? styles.unavailable : styles.link}>{title}</Text>
  </Pressable>;
}

function ScanAction({ row, number, single, onPress }: {
  row: ScanStatus; number: number; single: boolean; onPress: () => void;
}) {
  const [now, setNow] = useState(() => Date.now());
  const retryAt = scanRetryAt(row);
  const waiting = now < retryAt;
  useEffect(() => {
    if (now >= retryAt) return;
    // Refresh only the button. A new sync always requires an explicit press.
    const timer = setTimeout(() => setNow(Date.now()), Math.min(60_000, Math.max(0, retryAt - Date.now())));
    return () => clearTimeout(timer);
  }, [now, retryAt]);
  const title = row.outcome.state === 'CONFLICT' ? 'Tra biên nhận gốc' : 'Kiểm tra và đồng bộ';
  const hint = retryAt - now > 60_000 ? 'Kiểm tra ngày giờ trên thiết bị.'
    : 'Có thể thử lại lúc ' + new Date(Math.ceil(retryAt / 1000) * 1000).toLocaleTimeString('vi-VN') + '.';
  return <>
    {waiting && <Text style={styles.text}>{hint}</Text>}
    <Action title={title} disabled={waiting} label={title + ', lượt quét ' + number}
      testID={single && row.outcome.state === 'PENDING_SYNC' && row.attempts === 0 ? 'pickup-sync-single' : undefined}
      onPress={onPress} />
  </>;
}

function ScanRows({ rows, confirmedKey, sync }: {
  rows: ScanStatus[]; confirmedKey?: string; sync: (row: ScanStatus) => void;
}) {
  const [shown, setShown] = useState(0);
  if (!rows.length) return <Text style={styles.text}>Chưa có lượt quét được lưu.</Text>;
  // Keep the original ordinal for review. History never becomes a target for synchronization.
  const indexed = rows.map((row, index) => ({ row, number: index + 1 }));
  const current = indexed.filter(({ row }) => row.outcome.state !== 'ACK');
  const pending = current.filter(({ row }) => row.outcome.state === 'PENDING_SYNC').length;
  const receipt = indexed.find(({ row }) => row.outcome.state === 'ACK' && row.lookup.operationKey === confirmedKey);
  const history = indexed.filter(item => item.row.outcome.state === 'ACK' && item !== receipt).reverse();
  function renderRow({ row, number }: typeof indexed[number]) {
    return <View style={styles.row} key={row.lookup.operationKey}>
      <Text style={styles.label}>Lượt quét {number}/{rows.length}{row.outcome.state === 'CONFLICT' ? ' cần đối soát' : ''}</Text>
      <Text style={styles.text}>Đã lưu trên máy lúc {new Date(row.created).toLocaleString('vi-VN')}</Text>
      <Text style={styles.code}>Số lần đối soát {row.attempts}</Text>
      {row.outcome.state === 'ACK' ? <Text accessibilityLiveRegion={number === receipt?.number ? 'polite' : 'none'} style={styles.text}>
        Máy chủ đã ghi nhận quét lúc {new Date(row.outcome.recordedAt).toLocaleString('vi-VN')}</Text> : <>
        {row.outcome.state === 'CONFLICT'
          ? <Text accessibilityRole="alert" style={styles.error}>{conflicts[row.outcome.reason]} Giữ lại để đối soát với trạm.</Text>
          : <Text style={styles.text}>Chờ đồng bộ · Máy chủ chưa xác nhận.</Text>}
        <ScanAction row={row} number={number} single={rows.length === 1} onPress={() => sync(row)} />
      </>}
    </View>;
  }
  return <>
    <Text style={styles.label} accessibilityLiveRegion="polite">{current.length
      ? pending + ' chờ đồng bộ · ' + (current.length - pending) + ' cần đối soát'
      : 'Không còn lượt quét chờ xử lý.'}</Text>
    {receipt && renderRow(receipt)}
    {current.map(renderRow)}
    {history.length > 0 && <>
      <Action expanded={shown > 0} title={shown ? 'Thu gọn lịch sử' : 'Xem ' + history.length + ' lượt đã xác nhận'}
        onPress={() => setShown(shown ? 0 : 10)} />
      {history.slice(0, shown).map(renderRow)}
      {shown > 0 && shown < history.length && <Action title="Xem thêm lượt đã xác nhận"
        onPress={() => setShown(value => value + 10)} />}
    </>}
  </>;
}

function HandoverRow({ item }: { item: PickupHandover }) {
  const [expanded, setExpanded] = useState(false);
  return <View style={styles.row} testID="pickup-handover-row">
    <Text style={styles.label}>{item.parcelIds.length} kiện · Đã lấy lúc {new Date(item.collectedAt).toLocaleString('vi-VN')}</Text>
    <Text style={styles.code} testID="pickup-reference">Phân công {item.assignmentId} · v{item.assignmentVersion}</Text>
    {item.parcelIds.map((id, index) => <Text style={styles.code} key={id} testID="pickup-parcel">Kiện {index + 1} · {id}</Text>)}
    {item.receivedAt && <View>
      <Text style={styles.label}>Trạm nhận lúc {new Date(item.receivedAt).toLocaleString('vi-VN')}</Text>
      <Text style={styles.code} testID="pickup-receipt">Biên nhận {item.receiptId}</Text>
    </View>}
    <Pressable accessibilityRole="button" accessibilityState={{ expanded }}
      testID={`pickup-reconcile-${item.assignmentId}`} onPress={() => setExpanded(value => !value)}
      style={({ pressed }) => [styles.action, pressed && styles.pressed]}>
      <Text style={styles.link}>{expanded ? 'Thu gọn thông tin đối soát' : 'Xem thông tin đối soát'}</Text>
    </Pressable>
    {expanded && <View style={styles.reconciliation}>
      <Text style={styles.label}>Thời điểm máy chủ (UTC)</Text>
      <Text testID="pickup-station" style={styles.code}>Mã trạm {item.stationId}</Text>
      <Text testID="pickup-collected" style={styles.code}>Lấy hàng {item.collectedAt}</Text>
      {item.receivedAt
        ? <Text testID="pickup-received" style={styles.code}>Trạm nhận {item.receivedAt}</Text>
        : <Text testID="pickup-waiting" style={styles.code}>Chưa có biên nhận của trạm</Text>}
    </View>}
  </View>;
}

export function CourierPickupPanel({ service, sites, openQueue }: Props & { openQueue?: boolean }) {
  const { view, setView, isCurrent } = usePickupView<Display>(() => AppState.currentState !== 'active'
    ? { mode: 'hidden' } : { mode: 'loading' });
  const generation = useRef(0);
  const sending = useRef(false);
  const hide = useCallback(() => {
    generation.current++;
    service.dismiss();
    setView({ mode: 'hidden' });
  }, [service, setView]);
  const visible = useCourierFocus(hide);
  function canAct() { return visible() && isCurrent(); }
  const station = (id: string) => sites.find(site => site.id === id && site.type === 'STATION')?.name;

  const read = useCallback((cursors: string[], selected?: PickupSelection, localQueue = false) => {
    const turn = ++generation.current;
    async function current(): Promise<Display> {
      if (localQueue && service.showQueue) return { mode: 'queue', rows: await service.queued() };
      const saved = service.showCommands ? await service.resume() : null;
      if (turn !== generation.current) return { mode: 'hidden' };
      if (saved?.receipt) return { mode: 'receipt', saved: saved.receipt, cursors: [] };
      const pending = saved?.unresolved?.lookup;
      if (!selected) {
        const page = await service.list(cursors.at(-1), 10);
        return { mode: 'list', page, cursors, pending };
      }
      if (pending && (selected.assignmentId !== pending.assignmentId || selected.assignmentVersion !== pending.assignmentVersion
          || selected.stationId !== saved?.unresolved?.stationId)) throw new Error('PICKUP_RECOVERY_REQUIRED');
      const detail = await service.detail(selected);
      const queued = service.showQueue ? (await service.queued()).filter(row => row.lookup.assignmentId === selected.assignmentId
        && row.outcome.state !== 'ACK').map(row => row.lookup.parcelId) : [];
      return { mode: 'detail', detail, selected, cursors, pending, queued };
    }
    return current().then(
      next => { if (turn === generation.current) setView(next); },
      error => { if (turn === generation.current) setView({ mode: 'error', message: failureMessage(error) }); },
    );
  }, [service, setView]);

  function load(cursors: string[], selected?: PickupSelection) {
    if (!canAct()) return;
    setView({ mode: 'loading' });
    return read(cursors, selected);
  }

  async function handovers(stationId: string, state: HandoverState, cursors: string[] = []) {
    if (!canAct()) return;
    const turn = ++generation.current;
    setView({ mode: 'loading' });
    try {
      const page = await service.handovers(stationId, state, cursors.at(-1));
      if (turn === generation.current) setView({ mode: 'handovers', page, cursors });
    } catch (error) {
      if (turn === generation.current) setView({ mode: 'error', message: error instanceof CourierApiError
        && [401, 403].includes(error.status) ? failureMessage(error)
        : 'Chưa xác minh được bàn giao tại trạm. Hãy kiểm tra kết nối và tải lại.' });
    }
  }

  function chooseStation() {
    if (!canAct()) return;
    const stations = sites.filter(s => s.type === 'STATION');
    if (stations.length === 1) void handovers(stations[0].id, 'PENDING');
    else setView({ mode: 'station' });
  }

  async function queueView(action?: ScanStatus | 'check') {
    if (!canAct() || sending.current) return;
    const turn = ++generation.current;
    service.dismiss();
    sending.current = true;
    setView({ mode: action === 'check' ? 'checking' : action ? 'sending' : 'loading' });
    try {
      let error, connection, confirmedKey;
      if (action === 'check') {
        try {
          await service.list(undefined, 1);
          connection = 'Máy chủ đã phản hồi lúc ' + new Date().toLocaleTimeString('vi-VN') + ' theo giờ thiết bị.';
        } catch (failure) {
          if (failure instanceof CourierApiError && [401, 403, 409].includes(failure.status)) throw failure;
          if (failure instanceof CourierApiError && failure.code === 'NETWORK_ERROR')
            connection = 'Không kết nối được với máy chủ. Hãy kiểm tra mạng.';
          else if (failure instanceof CourierApiError && failure.status === 503)
            connection = 'Dịch vụ lấy hàng tạm thời chưa sẵn sàng.';
          else connection = 'Chưa xác minh được kết nối. Hãy thử lại.';
        }
      } else if (action) {
        try {
          const result = await service.syncScan(action.stationId, action.lookup.operationKey);
          if (result.outcome.state === 'ACK') confirmedKey = result.lookup.operationKey;
        }
        catch (failure) {
          if (failure instanceof CourierApiError && [401, 403].includes(failure.status)) throw failure;
          error = failure instanceof Error && failure.message === 'PICKUP_RETRY_LATER'
            ? 'Lượt quét này chưa đến giờ thử lại.'
            : 'Chưa đối soát được. Kiểm tra kết nối và tra biên nhận trước khi thử lại.';
        }
      }
      if (generation.current !== turn) return;
      const rows = await service.queued();
      if (generation.current === turn) setView({ mode: 'queue', rows, confirmedKey, error, connection });
    } catch (error) {
      if (generation.current === turn) setView({ mode: 'error', message: error instanceof CourierApiError
        ? failureMessage(error) : 'Chưa mở được hàng đợi bảo mật. Hãy thử lại.' });
    } finally { sending.current = false; }
  }

  async function keep(command: PickupCommand) {
    if (!canAct() || sending.current || view.mode !== 'detail') return;
    sending.current = true;
    const turn = ++generation.current;
    setView({ mode: 'loading' });
    try {
      const saved = await service.queueScan(view.selected, command);
      if (generation.current === turn) setView({ ...view, queued: [...view.queued, saved.lookup.parcelId] });
    } catch {
      if (generation.current === turn) setView({ mode: 'error', message: 'Chưa xác minh được lượt lưu. Kiểm tra hàng đợi trước khi quét lại.' });
    } finally { sending.current = false; }
  }

  async function send(command: PickupCommand) {
    if (!canAct() || sending.current || view.mode !== 'detail') return;
    sending.current = true;
    const turn = ++generation.current;
    setView({ mode: 'sending' });
    try {
      const saved = await service.perform(view.selected, view.detail, command, !!view.pending);
      if (generation.current === turn) setView({ mode: 'receipt', saved, selected: view.selected, cursors: view.cursors });
    } catch (error) {
      if (generation.current === turn) setView({ mode: 'error', message: error instanceof CourierApiError
        && (error.code === 'PICKUP_OUTCOME_UNKNOWN' || [400, 401, 403, 409, 412].includes(error.status))
        ? failureMessage(error)
        : 'Chưa xác minh được kết quả. Tải lại để tra biên nhận trước khi thực hiện tiếp.' });
    } finally { sending.current = false; }
  }

  useEffect(() => {
    const unsubscribe = service.onScopeChange(hide);
    if (visible()) void read([], undefined, openQueue);
    function clear() { generation.current++; service.dismiss(); }
    return () => { unsubscribe(); clear(); };
  }, [service, read, hide, visible, openQueue]);

  if (view.mode === 'loading' || view.mode === 'sending' || view.mode === 'checking') return <View style={styles.loading}>
    <ActivityIndicator color={courierTheme.colors.action} />
    <Text style={styles.text} accessibilityLiveRegion="polite">
      {view.mode === 'checking' ? 'Đang kiểm tra kết nối…'
        : view.mode === 'sending' ? 'Đang chờ biên nhận…' : 'Đang kiểm tra phân công…'}
    </Text>
  </View>;
  const queueLink = service.showQueue && sites.some(site => siteAllows(site, 'PICKUP_CONFIRM')) && <Action title="Hàng đợi quét nhãn" onPress={() => void queueView()} />;
  const stationLink = service.showHandovers && <Action testID="pickup-handovers" title="Bàn giao tại trạm" onPress={chooseStation} />;
  if (view.mode === 'hidden' || view.mode === 'error') return <View style={styles.panel}>
    {view.mode === 'error' && <Text accessibilityRole="alert" style={styles.error}>{view.message}</Text>}
    <Action title="Tải lại danh sách lấy hàng" onPress={() => void load([])} />
    {stationLink}
    {queueLink}
  </View>;
  if (view.mode === 'station') return <View style={styles.panel}>
    <Text accessibilityRole="header" style={styles.title}>Chọn trạm bàn giao</Text>
    {sites.filter(s => s.type === 'STATION').map(s =>
      <Action key={s.id} testID={`pickup-station-${s.id}`} title={s.name + ' · ' + s.code} onPress={() => void handovers(s.id, 'PENDING')} />)}
    {!sites.some(s => s.type === 'STATION') && <Text style={styles.text}>Bạn chưa có trạm được phép xem.</Text>}
    <Action title="Xem lịch lấy hàng" onPress={() => void load([])} />
  </View>;
  if (view.mode === 'handovers') {
    const { stationId, state, items, nextAfter } = view.page;
    const pending = state === 'PENDING';
    const cursors = view.cursors;
    return <View style={styles.panel}>
      <Action title="Xem lịch lấy hàng" onPress={() => void load([])} />
      <Text accessibilityRole="header" style={styles.title}>{station(stationId)}</Text>
      <Text style={styles.label} accessibilityLiveRegion="polite">{pending ? 'Chờ trạm tiếp nhận' : 'Trạm đã nhận đủ'}</Text>
      <View style={styles.paging}>
        <Action testID={pending ? 'pickup-open-received' : 'pickup-open-pending'}
          title={pending ? 'Xem biên nhận của trạm' : 'Xem kiện chờ bàn giao'}
          onPress={() => void handovers(stationId, pending ? 'RECEIVED' : 'PENDING')} />
        <Action title="Làm mới" onPress={() => void handovers(stationId, state)} />
      </View>
      {sites.filter(s => s.type === 'STATION').length > 1 && <Action title="Đổi trạm" onPress={chooseStation} />}
      {!items.length && <Text style={styles.text}>{cursors.length ? 'Không còn kết quả trên trang này.'
        : pending ? 'Không có kiện chờ bàn giao tại trạm này.' : 'Chưa có biên nhận tại trạm này.'}</Text>}
      {items.map(item => <HandoverRow item={item} key={item.assignmentId} />)}
      {(cursors.length > 0 || nextAfter) && <View style={styles.paging}>
        {cursors.length > 0 && <Action title="Trang trước" onPress={() => void handovers(stationId, state, cursors.slice(0, -1))} />}
        <Text style={styles.text}>Trang {cursors.length + 1}</Text>
        {nextAfter && <Action title="Trang sau" onPress={() => void handovers(stationId, state, [...cursors, nextAfter])} />}
      </View>}
    </View>;
  }
  if (view.mode === 'queue') return <View style={styles.panel}>
    <View style={styles.inline}>
      <CourierIcon name="refresh" />
      <Text style={styles.label}>{view.rows.filter(row => row.outcome.state === 'ACK').length} đã xác nhận · {view.rows.length} lượt đã lưu</Text>
    </View>
    <Text accessibilityRole="header" style={styles.title}>Hàng đợi quét nhãn</Text>
    <Text accessibilityLiveRegion="polite" style={styles.text}>{view.connection ?? 'Chưa kiểm tra kết nối với máy chủ.'}</Text>
    <View style={styles.paging}>
      <Action title="Kiểm tra kết nối" onPress={() => void queueView('check')} />
      <Action title="Tải lại lịch lấy hàng" onPress={() => void load([])} />
    </View>
    {view.error && <Text accessibilityRole="alert" style={styles.error}>{view.error}</Text>}
    <ScanRows rows={view.rows} confirmedKey={view.confirmedKey} sync={row => void queueView(row)} />
  </View>;

  if (view.mode === 'receipt') {
    const { saved, selected, cursors } = view;
    return <View style={styles.panel}>
      <Text style={styles.title} accessibilityRole="header" accessibilityLiveRegion="polite">
        {saved.kind === 'SCAN' ? 'Đã ghi nhận quét kiện' : saved.kind === 'COLLECT'
          ? 'Đã xác nhận lấy hàng' : 'Đã ghi nhận lấy hàng thất bại'}
      </Text>
      {saved.kind === 'FAIL' && <Text style={styles.text}>{failureLabels[saved.reason]}</Text>}
      {saved.kind === 'SCAN' && <Text style={styles.code}>Kiện {saved.parcelId}</Text>}
      {saved.kind === 'COLLECT' && (service.showHandovers ? stationLink
        : <Text style={styles.text}>Kiểm tra biên nhận tại trạm khi bàn giao kiện.</Text>)}
      <Text style={styles.text}>{new Date(saved.recordedAt).toLocaleString('vi-VN')}</Text>
      <Text style={styles.code} testID="pickup-reference">Phân công {saved.assignmentId} · v{saved.assignmentVersion}</Text>
      <Text style={styles.code}>Mã thao tác {saved.operationKey}</Text>
      {saved.kind === 'SCAN' && selected && <Action title="Tiếp tục đối chiếu kiện" onPress={() => void load(cursors, selected)} />}
      <Action title="Xem lịch lấy hàng" onPress={() => void load([])} />
    </View>;
  }
  if (view.mode === 'detail') {
    const task = view.detail;
    const address = task.pickupAddress;
    const scanned = task.parcels.filter(item => item.scanId !== null).length;
    return <View style={styles.panel}>
      <Action title="Quay lại danh sách lấy hàng" onPress={() => void load(view.cursors)} />
      <View style={styles.inline}><CourierIcon name="box" />
        <Text accessibilityRole="header" style={[styles.title, styles.grow]}>{station(task.stationId)}</Text>
      </View>
      <Text style={styles.code} testID="pickup-reference">Phân công {task.assignmentId} · v{task.assignmentVersion}</Text>
      <View style={styles.inline}><CourierIcon name="clock" />
        <Text style={[styles.label, styles.grow]}>{windowText(task)}</Text>
      </View>
      <View style={styles.reconciliation}>
      <Text style={styles.label}>Địa chỉ lấy hàng</Text>
      <Text style={styles.text}>{[address.addressLine, address.locality, address.administrativeArea].join(', ')}</Text>
      </View>
      <Text accessibilityRole="header" style={styles.title}>Đã quét {scanned}/{task.parcelCount} kiện</Text>
      <LoadProgress done={scanned} total={task.parcelCount} />
      {view.queued.length > 0 && <>
        <Text accessibilityLiveRegion="polite" style={styles.text}>Cần đối soát {view.queued.length} nhãn trước khi xác nhận lấy hàng.</Text>
        {queueLink}
      </>}
      {service.showCommands && sites.some(site => site.id === task.stationId && siteAllows(site, 'PICKUP_CONFIRM'))
        && <PickupActions task={task} retry={view.pending} send={command => void send(command)}
        queued={view.queued} queue={service.showQueue ? command => void keep(command) : undefined} />}
      {task.parcels.map((item, index) => <View style={styles.row} key={item.parcelId}>
        <Text style={styles.label}>Kiện {index + 1} · {view.queued.includes(item.parcelId)
          ? 'Chờ đối soát' : item.scanId ? 'Đã quét' : 'Chưa quét'}</Text>
        <Text style={styles.code}>{item.parcelId}</Text>
      </View>)}
    </View>;
  }

  const { items, nextAfter } = view.page;
  const cursors = view.cursors;
  return <View style={styles.panel}>
    <Text accessibilityRole="header" style={styles.title}>Lịch lấy hàng</Text>
    {stationLink}
    {queueLink}
    {view.pending && <>
      <Text style={styles.error} accessibilityRole="alert">Chưa tìm thấy biên nhận cho phân công {view.pending.assignmentId}.
        Chỉ mở đúng nhiệm vụ này để kiểm tra trước khi gửi lại.</Text>
      <Action title="Tra lại biên nhận" onPress={() => void load([])} />
    </>}
    {!items.length && !view.pending && <Text style={styles.text} accessibilityLiveRegion="polite">{cursors.length
      ? 'Không còn nhiệm vụ ở trang này.' : 'Bạn chưa có nhiệm vụ lấy hàng đang mở.'}</Text>}
    {items.map(item => <Pressable key={item.assignmentId} testID={`pickup-task-${item.assignmentId}`}
      accessibilityRole="button" accessibilityHint="Xem địa chỉ và từng kiện"
      disabled={!!view.pending && item.assignmentId !== view.pending.assignmentId}
      accessibilityState={{ disabled: !!view.pending && item.assignmentId !== view.pending.assignmentId }}
      style={({ pressed }) => [styles.row, pressed && styles.pressed]} onPress={() => void load(cursors, item)}>
      <View style={styles.inline}><CourierIcon name="box" />
        <Text style={[styles.label, styles.grow]}>{station(item.stationId)} · {item.parcelCount} kiện</Text>
        <CourierIcon name="next" />
      </View>
      <Text style={styles.text}>{windowText(item)}</Text>
      <Text style={styles.code}>Mã phân công {item.assignmentId}</Text>
      {view.pending && item.assignmentId !== view.pending.assignmentId
        ? <Text style={styles.code}>Đang chờ đối chiếu biên nhận</Text> : <Text style={styles.link}>Xem nhiệm vụ</Text>}
    </Pressable>)}
    {(cursors.length > 0 || nextAfter) && <View style={styles.paging}>
      {cursors.length > 0 && <Action title="Trang trước" onPress={() => void load(cursors.slice(0, -1))} />}
      <Text style={styles.text}>Trang {cursors.length + 1}</Text>
      {nextAfter && <Action title="Trang sau" onPress={() => void load([...cursors, nextAfter])} />}
    </View>}
  </View>;
}

type TeamScreen = { state: 'choose' | 'loading' | 'hidden' }
  | { state: 'error'; message: string; stationId: string }
  | { state: 'ready'; team: PickupTeam; stationId: string };

export function PickupTeamPanel({ service, sites }: Props) {
  const stations = sites.filter(s => s.type === 'STATION');
  const single = stations.length === 1 ? stations[0].id : null;
  const { view, setView, isCurrent } = usePickupView<TeamScreen>(() =>
    AppState.currentState !== 'active'
      ? { state: 'hidden' } : { state: single ? 'loading' : 'choose' });
  const [onlyOverdue, setOnlyOverdue] = useState(false);
  const generation = useRef(0);
  const hide = useCallback(() => {
    generation.current++;
    service.dismiss();
    setView({ state: 'hidden' });
  }, [service, setView]);
  const visible = useCourierFocus(hide);
  const read = useCallback((stationId: string) => {
    const turn = ++generation.current;
    return service.team(stationId).then(team => {
      if (turn === generation.current) setView({ state: 'ready', team, stationId });
    }, error => {
      if (turn !== generation.current) return;
      const status = error instanceof CourierApiError ? error.status : null;
      setView({ state: 'error', stationId, message: status === 401 ? 'Phiên đã hết hạn. Vui lòng đăng nhập lại.'
        : status === 403 ? 'Bạn không có quyền xem đội lấy hàng tại trạm này trong ca hiện tại.'
        : 'Chưa xác minh được công việc của đội. Hãy thử lại.' });
    });
  }, [service, setView]);
  function canAct() { return visible() && isCurrent(); }
  function load(stationId: string) {
    if (!canAct()) return;
    setOnlyOverdue(false);
    setView({ state: 'loading' });
    return read(stationId);
  }
  useEffect(() => {
    const unsubscribe = service.onScopeChange(hide);
    if (service.showTeam && single && visible()) void read(single);
    function clear() { generation.current++; service.dismiss(); }
    return () => { unsubscribe(); clear(); };
  }, [read, service, single, hide, visible]);

  if (!service.showTeam) return null;
  if (view.state === 'loading') return <View style={styles.loading}>
    <ActivityIndicator color={colors.action} />
    <Text style={styles.text} accessibilityLiveRegion="polite">Đang kiểm tra ca làm việc…</Text>
  </View>;
  const selected = 'stationId' in view ? stations.find(s => s.id === view.stationId) : undefined;
  if (!selected || view.state === 'choose' || view.state === 'hidden') return <View style={styles.panel}>
    <Text style={styles.title} accessibilityRole="header">Chọn trạm để xem đội lấy hàng</Text>
    {stations.map(s => <Action key={s.id} title={s.name + ' · ' + s.code} onPress={() => void load(s.id)} />)}
    {!stations.length && <Text style={styles.text}>Bạn chưa có trạm được phép xem.</Text>}
  </View>;
  const controls = <View style={styles.paging}>
    <Action title="Tải lại công việc" onPress={() => void load(selected.id)} />
    {stations.length > 1 && <Action title="Đổi trạm" onPress={() => { if (canAct()) setView({ state: 'choose' }); }} />}
  </View>;
  if (view.state === 'error') return <View style={styles.panel}>
    <Text accessibilityRole="alert" style={styles.error}>{view.message}</Text>
    {controls}
  </View>;
  if (view.state !== 'ready') return null;
  const { team } = view;
  const people = team.members.filter(m => !onlyOverdue || m.overdueCount > 0);
  return <View style={styles.panel}>
    <Text style={styles.title} accessibilityRole="header">Đội {team.teamCode} · {selected.name}</Text>
    <Text style={styles.label} accessibilityLiveRegion="polite">{team.openCount} việc đang mở · {team.overdueCount} quá hạn</Text>
    {controls}
    {team.openCount === 0 && <Text style={styles.text}>Đội chưa có việc lấy hàng đang mở trong ca này.</Text>}
    {team.overdueCount > 0 && <Action title={onlyOverdue ? 'Xem cả đội' : 'Chỉ xem người có việc quá hạn'}
      onPress={() => { if (canAct()) setOnlyOverdue(value => !value); }} />}
    {people.map((member, index) => <View key={index} style={styles.row}>
      <Text style={styles.label} accessibilityRole="header">{member.displayName}</Text>
      <Text style={member.overdueCount > 0 ? styles.error : styles.text}>
        {member.openCount} việc đang mở · {member.overdueCount} quá hạn
      </Text>
      {member.tasks.map(task => <View key={task.assignmentId} style={styles.reconciliation}>
        <Text style={styles.label}>{task.parcelCount} kiện</Text>
        <Text style={styles.text}>{windowText(task)} · {task.slot.zone}</Text>
        <Text style={styles.code}>Phân công {task.assignmentId}</Text>
      </View>)}
    </View>)}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  panel: { padding: 16, gap: 12, backgroundColor: colors.surface, borderRadius: 16, borderColor: colors.border, borderWidth: 1 },
  inline: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  grow: { flex: 1 },
  loading: { paddingVertical: 20, gap: 10, alignItems: 'center' },
  row: { borderTopWidth: 1, borderColor: colors.border, paddingVertical: 12, gap: 6 },
  reconciliation: { gap: 6, padding: 10, borderRadius: 8, backgroundColor: colors.canvas },
  title: { fontFamily: 'BeVietnamPro', fontSize: 19, fontWeight: '700', color: colors.ink },
  label: { fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '600', color: colors.ink },
  text: { fontFamily: 'BeVietnamPro', fontSize: 16, lineHeight: 23, color: colors.ink },
  code: { fontFamily: 'monospace', fontSize: 12, lineHeight: 18, color: '#5D6258', flexShrink: 1 },
  action: { justifyContent: 'center', minHeight: minimumTouchSize, paddingHorizontal: 4 },
  link: { color: colors.action, fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600' },
  unavailable: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '600' },
  pressed: { backgroundColor: colors.canvas },
  paging: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 8 },
  error: { color: '#a32922', fontFamily: 'BeVietnamPro', fontSize: 16, lineHeight: 22 },
});
