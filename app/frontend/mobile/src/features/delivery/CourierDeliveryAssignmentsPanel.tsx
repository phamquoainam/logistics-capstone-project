import { CourierCollectionFlow } from './CourierCollectionFlow';
import { CourierCodRecovery } from './CourierCodRecovery';
import type { CourierDeliveryCompletionService } from './courierDeliveryCompletionService';
import { CourierDeliveryCompletionPanel, CourierDeliveryCompletionRecovery, CourierDeliveryResult } from './CourierDeliveryCompletionPanel';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { CourierIcon } from '../../components/CourierVisuals';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import { canConfirmCollection, canReceiveLoad, canConfirmDelivery, type CourierDeliveryAssignmentService } from './courierDeliveryAssignmentService';
import type { CourierDeliveryLoad, CourierDeliverySummary } from './courierDeliveryAssignments';
import type { CourierDeliveryReleaseService } from './courierDeliveryReleaseService';
import { CourierDeliveryReleasePanel, CourierDeliveryReleaseRecovery } from './CourierDeliveryReleasePanel';

function message(error: unknown): string {
  if (error instanceof CourierApiError) {
    if (error.status === 401) return 'Phiên truy cập đã thay đổi. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa được cấp quyền xem nhiệm vụ giao hàng.';
    if (error.status === 404) return 'Nhiệm vụ không còn được giao cho bạn. Hãy làm mới danh sách.';
    if (error.status === 412) return 'Phân công đã thay đổi. Hãy tải lại danh sách trước khi xem kiện.';
    if (error.status === 502) return 'Chưa thể xác minh thông tin nhiệm vụ. Hãy thử lại.';
  }
  return 'Chưa thể tải nhiệm vụ giao hàng. Hãy thử lại sau.';
}

interface Props {
  service?: CourierDeliveryAssignmentService;
  releaseService?: CourierDeliveryReleaseService;
  completionService?: CourierDeliveryCompletionService;
  revealPod?: (panel: React.RefObject<View | null>) => void;
  accountId: string | null;
  securityVersion: number | null;
  sites: CourierSite[];
  refreshSequence: number;
}

/** Expand current assignment details in Home; this is not a release/scan action. */
export function CourierDeliveryAssignmentsPanel({ service, releaseService, completionService, accountId, securityVersion, sites, refreshSequence, revealPod }: Props) {
  const scopeKey = JSON.stringify([accountId, securityVersion, sites.map(site => [site.id, site.type, site.version, site.permissions]).sort()]);
  return <DeliveryScope key={JSON.stringify([scopeKey, refreshSequence])} accountId={accountId} service={service}
    releaseService={releaseService} completionService={completionService} sites={sites} revealPod={revealPod} />;
}

type ScopeProps = Omit<Props, 'securityVersion' | 'refreshSequence'>;

function DeliveryScope(props: ScopeProps) {
  const { service } = props;
  const [interrupted, setInterrupted] = useState(false);
  useEffect(() => service?.onDeliveryScopeChange(() => setInterrupted(true)), [service]);
  // Retire the entire selection, including cached labels, camera and receipt
  // controls. Reload starts with a new list and never resumes a command.
  if (interrupted) return <View style={styles.section}>
    <Text style={styles.title} accessibilityRole="header">Nhiệm vụ giao hàng</Text>
    <Text style={styles.error} accessibilityRole="alert">Quyền truy cập đã thay đổi. Hãy tải lại để kiểm tra nhiệm vụ và biên nhận.</Text>
    <Pressable accessibilityRole="button" style={styles.button} onPress={() => setInterrupted(false)}>
      <Text style={styles.buttonText}>Tải lại nhiệm vụ giao hàng</Text>
    </Pressable>
  </View>;
  return <AssignmentPanel {...props} />;
}

function AssignmentPanel({ accountId, service, releaseService, completionService, sites, revealPod }: ScopeProps) {
  const [rows, setRows] = useState<CourierDeliverySummary[]>([]);
  const [search, setSearch] = useState('');
  const rowsRef = useRef<CourierDeliverySummary[]>([]);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<string | null>(null);
  const [detail, setDetail] = useState<CourierDeliveryLoad | null>(null);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [detailBusy, setDetailBusy] = useState(false);
  const [visible, setVisible] = useState(25);
  const [selection, setSelectedParcel] = useState<string | { result: string } | null>(null);
  const selectedParcel = typeof selection === 'string' ? selection : selection?.result;
  const listRequest = useRef(0), detailRequest = useRef(0);

  const readPage = useCallback(async (after?: string) => {
    const request = ++listRequest.current;
    try {
      if (!service) throw new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' });
      const page = await service.list({ after, limit: 25 });
      if (request !== listRequest.current) return;
      const combined = after ? [...rowsRef.current, ...page.items] : page.items;
      if (new Set(combined.map(row => row.id)).size !== combined.length) throw new Error('ASSIGNMENT_PAGE_CHANGED');
      rowsRef.current = combined; setRows(combined); setNextAfter(page.nextAfter);
    } catch (failure) {
      if (request !== listRequest.current) return;
      rowsRef.current = []; setRows([]); setNextAfter(null); setError(message(failure));
    } finally { if (request === listRequest.current) setBusy(false); }
  }, [service]);

  const invalidate = useCallback(() => { listRequest.current++; detailRequest.current++; }, []);

  useEffect(() => {
    void readPage();
    return invalidate;
  }, [readPage, invalidate]);

  function startRead(after?: string) {
    detailRequest.current++; setExpanded(null); setSelectedParcel(null); setDetail(null); setDetailError(null); setDetailBusy(false);
    setBusy(true); setError(null);
    if (!after) { rowsRef.current = []; setRows([]); setNextAfter(null); setSearch(''); }
    void readPage(after);
  }

  function invalidateAssignment(failure: unknown) {
    if (!(failure instanceof CourierApiError) || ![401, 403, 404, 412].includes(failure.status)) return;
    rowsRef.current = [];
    setRows([]);
    setNextAfter(null);
    setDetail(null);
    setExpanded(null);
    setSelectedParcel(null);
    setError(message(failure));
  }

  async function toggle(row: CourierDeliverySummary) {
    const { id } = row;
    if (expanded === id) { detailRequest.current++; setExpanded(null); setSelectedParcel(null); setDetail(null); setDetailError(null); setDetailBusy(false); return; }
    const request = ++detailRequest.current;
    setExpanded(id); setSelectedParcel(null); setDetail(null); setDetailError(null); setDetailBusy(true); setVisible(25);
    try {
      if (!service) throw new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' });
      const load = await service.detail(id);
      if (request !== detailRequest.current) return;
      const { assignment } = load;
      if (assignment.id !== row.id || assignment.version !== row.version || assignment.siteId !== row.siteId
        || assignment.courierId !== row.courierId || assignment.items.length !== row.parcelCount) {
        throw new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' });
      }
      setDetail(load);
    } catch (failure) {
      if (request !== detailRequest.current) return;
      setDetail(null); setDetailError(message(failure));
      invalidateAssignment(failure);
    } finally { if (request === detailRequest.current) setDetailBusy(false); }
  }

  const deliverySites = new Set(sites.filter(canConfirmDelivery).map(site => site.id));
  const query = search.trim().toLocaleLowerCase('vi-VN');
  const shown = rows.filter(row => !query || row.id.includes(query) || sites.some(site => site.id === row.siteId
    && (site.name + ' ' + site.code).toLocaleLowerCase('vi-VN').includes(query)));
  return <View style={styles.section}>
    <Text style={styles.title} accessibilityRole="header">Nhiệm vụ giao hàng</Text>
    {!expanded && !error && rows.length > 1 && <TextInput accessibilityLabel="Tìm trong phân công đã tải"
      placeholder="Trạm hoặc mã phân công đã tải" autoCorrect={false} autoCapitalize="none"
      style={styles.search} value={search} onChangeText={setSearch} />}
    {!busy && !error && !expanded && nextAfter && <Text accessibilityLiveRegion="polite" style={styles.caption}>
      Đã tải {rows.length} phân công. Còn nhiệm vụ ở trang sau.
    </Text>}
    {!busy && !error && !!query && !shown.length && <Text accessibilityLiveRegion="polite" style={styles.caption}>
      {nextAfter ? 'Chưa thấy kết quả. Chọn “Xem thêm nhiệm vụ” để tìm tiếp.' : 'Không có kết quả trong danh sách đã tải.'}
    </Text>}
    {accountId && service?.canInspectCodReceipts && !selectedParcel && sites.filter(canConfirmCollection)
      .map(station => <CourierCodRecovery key={station.id} service={service} courierId={accountId} station={station} />)}
    {releaseService && !detail && <CourierDeliveryReleaseRecovery service={releaseService} />}
    {/* The selected Parcel owns recovery and its pending state until it closes. */}
    {completionService && !selectedParcel && <CourierDeliveryCompletionRecovery service={completionService} />}
    {busy ? <ActivityIndicator accessibilityLabel="Đang tải nhiệm vụ giao hàng" testID="delivery-list-loading" size="small" color={courierTheme.colors.action} /> : null}
    {error ? <View accessibilityRole="alert"><Text style={styles.error}>{error}</Text>
      <Pressable accessibilityRole="button" style={styles.button} disabled={busy} onPress={() => startRead()}><Text style={styles.buttonText}>Thử lại</Text></Pressable>
    </View> : null}
    {!busy && !error && rows.length === 0 ? <Text testID="home-tasks-empty" style={styles.caption}>Chưa có nhiệm vụ được giao.</Text> : null}
    {!error ? shown.map(row => <View key={row.id} style={styles.row}
      testID={expanded === row.id && detail ? `delivery-expanded-${detail.assignment.id}` : undefined}>
      <Pressable accessibilityRole="button" accessibilityState={{ expanded: expanded === row.id }}
        accessibilityLabel={`${expanded === row.id ? 'Thu gọn' : 'Xem'} ${row.parcelCount} kiện tại ${sites.find(site => site.id === row.siteId)?.name ?? 'điểm giao nhận'} · Mã phân công ${row.id.slice(-8)}`}
        disabled={busy} onPress={() => void toggle(row)} testID={`delivery-assignment-${row.id}`} style={styles.assignment}>
        <CourierIcon name="truck" />
        <View style={styles.grow}>
        <Text style={styles.rowTitle}>{sites.find(site => site.id === row.siteId)?.name ?? 'Điểm giao nhận'}</Text>
        <Text style={styles.caption}>{row.parcelCount} kiện · Mã phân công {row.id.slice(-8)}</Text>
        <Text style={styles.buttonText}>{expanded === row.id ? 'Thu gọn' : 'Xem danh sách kiện'}</Text>
        </View>
        <CourierIcon name="next" />
      </Pressable>
      {expanded === row.id && detailBusy ? <ActivityIndicator accessibilityLabel="Đang tải danh sách kiện" testID="delivery-detail-loading" size="small" color={courierTheme.colors.action} /> : null}
      {expanded === row.id && detailError ? <Text accessibilityRole="alert" style={styles.error}>{detailError}</Text> : null}
      {expanded === row.id && detail ? <View testID="delivery-full-load">
        <Text style={styles.rowTitle}>{detail.labels.length} kiện trong phân công</Text>
        {releaseService && !selectedParcel && sites.some(site => site.id === row.siteId && canReceiveLoad(site))
          && <CourierDeliveryReleasePanel key={detail.assignment.id + ':' + detail.assignment.version} selected={detail} service={releaseService} onAssignmentFailure={invalidateAssignment} />}
        <Text style={styles.caption}>Cập nhật {new Date(detail.assignment.updatedAt).toLocaleString('vi-VN')}</Text>
        {completionService && deliverySites.has(row.siteId) && selectedParcel && detail.assignment.items.filter(item => item.binding.parcelId === selectedParcel).map(({ binding }) => {
          const props = { service: completionService, load: detail, binding, onClose: () => setSelectedParcel(null), revealPod };
          if (typeof selection !== 'string') return <CourierDeliveryResult key={selectedParcel} {...props} />;
          return service?.routesCollections
            ? <CourierCollectionFlow key={selectedParcel} {...props} assignments={service} releases={releaseService}
                onOpenParcel={setSelectedParcel} />
            : <CourierDeliveryCompletionPanel key={selectedParcel} {...props} />;
        })}
        {!selectedParcel && detail.labels.slice(0, visible).map((label, index) => <View key={label.parcelId} style={styles.parcel}>
          <Text style={styles.caption}>Kiện {index + 1}</Text><Text selectable style={styles.barcode}>{label.barcode}</Text>
          {completionService && deliverySites.has(row.siteId) && <Pressable accessibilityRole="button" style={styles.button}
            onPress={() => setSelectedParcel(label.parcelId)}>
            <Text style={styles.buttonText}>Xem chi tiết kiện {index + 1}</Text>
          </Pressable>}
          {completionService && service?.routesCollections && deliverySites.has(row.siteId) && <Pressable accessibilityRole="button" style={styles.button}
            onPress={() => setSelectedParcel({ result: label.parcelId })}>
            <Text style={styles.buttonText}>Xem kết quả giao kiện {index + 1}</Text>
          </Pressable>}
        </View>)}
        {!selectedParcel && visible < detail.labels.length ? <Pressable accessibilityRole="button" style={styles.button}
          onPress={() => setVisible(value => Math.min(value + 25, detail.labels.length))}>
          <Text style={styles.buttonText}>Hiển thị thêm kiện ({Math.min(visible, detail.labels.length)}/{detail.labels.length})</Text>
        </Pressable> : null}
      </View> : null}
    </View>) : null}
    {nextAfter && !error ? <Pressable accessibilityRole="button" disabled={busy} style={styles.button} onPress={() => startRead(nextAfter)}>
      <Text style={styles.buttonText}>Xem thêm nhiệm vụ</Text>
    </Pressable> : null}
  </View>;
}

const styles = StyleSheet.create({
  section: { backgroundColor: courierTheme.colors.surface, borderWidth: 1, borderColor: courierTheme.colors.border, borderRadius: 16, padding: 16, gap: 12 },
  search: { minHeight: 48, borderWidth: 1, borderColor: courierTheme.colors.fieldBorder, borderRadius: 8, padding: 12, fontFamily: 'BeVietnamPro', fontSize: 14, color: courierTheme.colors.ink },
  grow: { flex: 1, gap: 4 },
  title: { fontFamily: 'BeVietnamPro', fontSize: 17, fontWeight: '700', color: courierTheme.colors.ink },
  caption: { fontFamily: 'BeVietnamPro', fontSize: 13, color: courierTheme.colors.muted },
  row: { borderTopWidth: 1, borderColor: courierTheme.colors.border, paddingTop: 8 },
  assignment: { flexDirection: 'row', alignItems: 'center', minHeight: 68, paddingVertical: 12, gap: 12 },
  rowTitle: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.ink },
  button: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center', paddingVertical: 8 },
  buttonText: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.action },
  error: { fontFamily: 'BeVietnamPro', fontSize: 13, color: '#8a1c17' },
  parcel: { paddingVertical: 8, borderBottomWidth: 1, borderColor: courierTheme.colors.border },
  barcode: { fontFamily: 'BeVietnamPro', fontSize: 13, color: courierTheme.colors.ink, flexShrink: 1 },
});
