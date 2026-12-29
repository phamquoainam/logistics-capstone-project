import type { CourierDeliveryCompletionService } from '../delivery/courierDeliveryCompletionService';
import React, { useRef, useState } from 'react';
import { CourierHandbackPanel } from '../returns/CourierHandbackPanel';
import { CourierRemittanceSelectionPanel } from '../delivery/CourierRemittanceSelectionPanel';
import { CourierDeliveryAssignmentsPanel } from '../delivery/CourierDeliveryAssignmentsPanel';
import { CourierPickupPanel, PickupTeamPanel } from '../pickup/CourierPickupPanel';
import type { CourierPickupService } from '../pickup/courierPickupService';
import type { CourierDeliveryAssignmentService } from '../delivery/courierDeliveryAssignmentService';
import type { CourierDeliveryReleaseService } from '../delivery/courierDeliveryReleaseService';
import {
  ActivityIndicator,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';

import { siteAllows, type CourierSite, type CourierSubject } from '../../platform/api/courierNativeApi';
import { courierTheme } from '../../components/courierTheme';
import type { CourierAuthSessionManager } from '../auth/courierAuthSession';
import { formatCourierAuthError } from '../auth/courierErrorMessages';

interface HomeScreenProps {
  initial?: 'QUEUE' | 'HOME' | 'PICKUP' | 'TASKS' | 'FUND' | 'RETURN';
  sessionManager: CourierAuthSessionManager;
  subject: CourierSubject | null;
  sites: CourierSite[];
  deliveryAssignments?: CourierDeliveryAssignmentService;
  pickup?: CourierPickupService;
  deliveryRelease?: CourierDeliveryReleaseService;
  deliveryCompletion?: CourierDeliveryCompletionService;
}

export function HomeScreen({ initial, sessionManager, subject, sites, deliveryAssignments, pickup, deliveryRelease, deliveryCompletion }: HomeScreenProps) {
  const legacy = sites.length > 0 && sites.every(site => site.permissions === undefined);
  const stations = (permission: string) => sites.filter(site => site.type === 'STATION' && siteAllows(site, permission));
  const pickupSites = stations('PICKUP_TASK_READ');
  const fundSites = stations('COD_REMITTANCE_READ');
  const handbackSites = stations('DELIVERY_HANDBACK_CONFIRM');
  const delivery = legacy || sites.some(site => siteAllows(site, 'DELIVERY_ASSIGNMENT_READ'));
  const selection = deliveryAssignments?.canSelectRemittance && fundSites.length > 0;
  const handbacks = deliveryAssignments?.routesHandbacks && handbackSites.length > 0;
  const canTake = pickup?.showPersonal && pickupSites.length > 0;
  const scope = subject && (canTake || selection || handbacks || (legacy && pickup?.showTeam))
    ? JSON.stringify([subject.accountId, subject.securityVersion, sites.map(site => [site.id, site.version, site.permissions]).sort()])
    : null;
  const [taskScope, setTaskScope] = useState<string | null>(() =>
    initial === 'FUND' ? 'fund:' + scope : initial === 'RETURN' ? 'handback:' + scope : initial === 'PICKUP' || initial === 'QUEUE' ? scope : null);
  const returning = scope !== null && handbacks && (taskScope === 'handback:' + scope || (!delivery && !canTake && !taskScope));
  const choosing = scope !== null && selection && taskScope === 'fund:' + scope;
  const viewingTeam = legacy && scope !== null && pickup?.showTeam && taskScope === 'team:' + scope;
  const taking = scope !== null && canTake && !returning && !choosing && !viewingTeam && (!delivery || taskScope === scope);
  const [refreshSequence, setRefreshSequence] = useState(0);
  const [refreshing, setRefreshing] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [sitesExpanded, setSitesExpanded] = useState(false);
  const scroll = useRef<ScrollView>(null);
  const content = useRef<View>(null);

  function revealPod(panel: React.RefObject<View | null>) {
    const parcel = panel.current;
    const container = content.current;
    if (!parcel || !container) return;
    // Use content coordinates even when the Courier opened a row far down the list.
    parcel.measureLayout(container, (_x, top) => {
      if (panel.current !== parcel || content.current !== container) return;
      scroll.current?.scrollTo({ y: Math.max(0, top - 8), animated: false });
    });
  }

  async function handleRefresh() {
    if (refreshing) return;
    setRefreshing(true);
    setErrorMessage(null);
    try {
      await sessionManager.reloadContext();
      setRefreshSequence(value => value + 1);
    } catch (error) {
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <ScrollView ref={scroll} keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View ref={content} collapsable={false} style={styles.container}>
        <View style={styles.headerRow}>
          <View style={styles.identity}>
            <Text accessibilityRole="header" style={styles.greeting}>
              {initial === 'FUND' ? 'Thu hộ của tôi' : legacy ? subject?.displayName ?? 'Courier' : 'Nhiệm vụ'}
            </Text>
          </View>
          <Pressable
            testID="home-refresh-button"
            style={[styles.refreshButton, refreshing && styles.buttonDisabled]}
            disabled={refreshing}
            onPress={() => void handleRefresh()}
            accessibilityRole="button"
            accessibilityLabel="Làm mới địa điểm và nhiệm vụ"
            accessibilityState={{ busy: refreshing, disabled: refreshing }}
          >
            {refreshing ? (
              <ActivityIndicator size="small" color={courierTheme.colors.action} />
            ) : (
              <Text style={styles.refreshText}>Làm mới</Text>
            )}
          </Pressable>
        </View>

        {errorMessage ? (
          <View style={styles.errorBox} accessibilityRole="alert">
            <Text style={styles.errorText}>{errorMessage}</Text>
          </View>
        ) : null}

        {scope && initial !== 'FUND' && <View style={[styles.tasks, (selection || handbacks) && styles.wrapTasks]}>
          {[...(delivery ? [{ label: 'Giao hàng', value: null }] : []),
            ...(canTake ? [{ label: 'Lấy hàng', value: scope }] : []),
            ...(handbacks ? [{ label: 'Trả về trạm', value: 'handback:' + scope }] : []),
            ...(legacy && selection ? [{ label: 'Nộp quỹ', value: 'fund:' + scope }] : []),
            ...(legacy && pickup?.showTeam ? [{ label: 'Đội lấy hàng', value: 'team:' + scope }] : []),
          ].map(({ label, value }) => {
            const selected = value === (taking ? scope : returning ? 'handback:' + scope : viewingTeam || choosing ? taskScope : null);
            return <Pressable key={label} accessibilityRole="tab" accessibilityState={{ selected }}
              onPress={() => { setTaskScope(value); scroll.current?.scrollTo({ y: 0 }); }}
              style={[styles.task, (selection || handbacks) && styles.fundTask, selected && styles.selectedTask]}>
              <Text style={[styles.refreshText, selected && styles.selectedText]}>{label}</Text>
            </Pressable>;
          })}
        </View>}
        {returning && subject && deliveryAssignments && scope ? (
          !refreshing && !errorMessage && <CourierHandbackPanel key={scope} sites={handbackSites} service={deliveryAssignments} />
        ) : choosing && subject && deliveryAssignments ? (
          !refreshing && !errorMessage && <CourierRemittanceSelectionPanel key={scope} sites={fundSites}
            service={deliveryAssignments} courierId={subject.accountId} />
        ) : viewingTeam && pickup ? (
          !refreshing && !errorMessage && <PickupTeamPanel key={scope} service={pickup} sites={sites} />
        ) : taking && pickup ? (
          !refreshing && !errorMessage && <CourierPickupPanel key={scope} openQueue={initial === 'QUEUE'} service={pickup} sites={pickupSites} />
        ) : (
          delivery && !refreshing && !errorMessage && <CourierDeliveryAssignmentsPanel service={deliveryAssignments} releaseService={deliveryRelease} completionService={deliveryCompletion} accountId={subject?.accountId ?? null}
            securityVersion={subject?.securityVersion ?? null} sites={sites} refreshSequence={refreshSequence} revealPod={revealPod} />
        )}

        <View style={styles.section}>
          <Pressable style={styles.sitesButton} accessibilityRole="button"
            accessibilityState={{ expanded: sitesExpanded }} onPress={() => setSitesExpanded(value => !value)}>
            <Text style={styles.sectionTitle}>Địa điểm được cấp quyền ({sites.length})</Text>
            <Text style={styles.refreshText}>{sitesExpanded ? 'Thu gọn' : 'Xem'}</Text>
          </Pressable>
          {sitesExpanded && (sites.length === 0 ? (
            <Text style={styles.emptyText}>
              Chưa có địa điểm nào được cấp quyền đọc.
            </Text>
          ) : (
            sites.map((site) => (
              <View key={site.id} style={styles.siteRow}>
                <Text style={styles.siteName}>{site.name}</Text>
                <Text style={styles.siteMeta}>
                  {site.code} · {site.type}
                </Text>
              </View>
            ))
          ))}
        </View>
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  tasks: { flexDirection: 'row', backgroundColor: courierTheme.colors.surface, borderRadius: 10 },
  wrapTasks: { flexWrap: 'wrap' },
  fundTask: { flexBasis: '45%', flexGrow: 1 },
  task: { flex: 1, minHeight: courierTheme.minimumTouchSize, justifyContent: 'center', alignItems: 'center',
    padding: 8, borderRadius: 10, borderBottomWidth: 3, borderBottomColor: 'transparent' },
  selectedTask: { backgroundColor: courierTheme.colors.selected, borderBottomColor: courierTheme.colors.track },
  selectedText: { color: courierTheme.colors.ink },
  container: {
    padding: 16,
    gap: 16,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 12,
  },
  identity: {
    flex: 1,
  },
  greeting: {
    fontFamily: 'BeVietnamPro', fontSize: 26,
    fontWeight: '700',
    color: courierTheme.colors.ink,
  },
  refreshButton: {
    borderWidth: 1,
    borderColor: courierTheme.colors.fieldBorder,
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 8,
    minWidth: 78,
    minHeight: courierTheme.minimumTouchSize,
    justifyContent: 'center',
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.6,
  },
  refreshText: {
    color: courierTheme.colors.action,
    fontFamily: 'BeVietnamPro', fontSize: 13,
    fontWeight: '600',
  },
  section: {
    backgroundColor: courierTheme.colors.surface,
    borderWidth: 1,
    borderColor: courierTheme.colors.border,
    borderRadius: 8,
    paddingHorizontal: 14,
  },
  sitesButton: {
    minHeight: courierTheme.minimumTouchSize,
    paddingVertical: 8,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 12,
  },
  sectionTitle: {
    flex: 1,
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '700',
    color: courierTheme.colors.ink,
  },
  emptyText: {
    fontFamily: 'BeVietnamPro', fontSize: 14,
    color: courierTheme.colors.muted,
    paddingBottom: 10,
  },
  siteRow: {
    paddingVertical: 8,
    borderTopWidth: 1,
    borderTopColor: courierTheme.colors.border,
  },
  siteName: {
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '600',
    color: courierTheme.colors.ink,
  },
  siteMeta: {
    fontFamily: 'BeVietnamPro', fontSize: 12,
    color: courierTheme.colors.muted,
    marginTop: 2,
  },
  errorBox: {
    backgroundColor: '#fdecea',
    borderColor: '#f5c2c0',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
  },
  errorText: {
    color: '#8a1c17',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
});
