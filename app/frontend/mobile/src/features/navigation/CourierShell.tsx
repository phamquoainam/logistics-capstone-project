import type { CourierDeliveryCompletionService } from '../delivery/courierDeliveryCompletionService';
import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { courierScopeKey, type CourierAuthSessionManager, type CourierAuthSnapshot } from '../auth/courierAuthSession';
import { ProfileScreen } from '../auth/ProfileScreen';
import { CourierLinehaulHandoverScreen } from '../handover/CourierLinehaulHandoverScreen';
import type { CourierLinehaulHandoverService } from '../handover/courierLinehaulHandoverService';
import { ScannerEvidenceScreen } from '../scanning/ScannerEvidenceScreen';
import { HomeScreen } from '../tasks/HomeScreen';
import type { CourierDeliveryAssignmentService } from '../delivery/courierDeliveryAssignmentService';
import type { CourierPickupService } from '../pickup/courierPickupService';
import type { CourierDeliveryReleaseService } from '../delivery/courierDeliveryReleaseService';
import { CourierTripsScreen } from '../transport/CourierTripsScreen';
import type { CourierIncidentService } from '../incidents/courierIncidentService';
import { CourierIcon, Wordmark, type CourierIconName } from '../../components/CourierVisuals';
import { siteAllows } from '../../platform/api/courierNativeApi';
import { ShiftOverview } from '../tasks/ShiftOverview';
import { courierTheme } from '../../components/courierTheme';

type CourierTab = 'QUEUE' | 'TASKS' | 'FUND' | 'PICKUP' | 'RETURN' | 'HOME' | 'SCAN' | 'HANDOVER' | 'TRANSPORT' | 'PROFILE';

interface CourierShellProps {
  appFocused: () => boolean;
  sessionManager: CourierAuthSessionManager;
  snapshot: CourierAuthSnapshot;
  linehaulHandoverService: CourierLinehaulHandoverService;
  deliveryAssignments?: CourierDeliveryAssignmentService;
  pickup?: CourierPickupService;
  deliveryRelease?: CourierDeliveryReleaseService;
  deliveryCompletion?: CourierDeliveryCompletionService;
  incidents?: CourierIncidentService;
}

export function CourierShell({
  appFocused,
  sessionManager,
  snapshot,
  linehaulHandoverService,
  deliveryAssignments,
  pickup,
  deliveryRelease,
  deliveryCompletion,
  incidents,
}: CourierShellProps) {
  const [requestedTab, setActiveTab] = useState<CourierTab>('HOME');
  const [contentTop, setContentTop] = useState(0);

  const { sites, subject } = snapshot;
  const legacy = sites.length > 0 && sites.every(site => site.permissions === undefined);
  const allows = (permission: string) => legacy || sites.some(site => siteAllows(site, permission));
  const station = (permission: string) => sites.some(site => site.type === 'STATION' && siteAllows(site, permission));
  const take = pickup?.showPersonal && station('PICKUP_TASK_READ');
  const deliver = !!deliveryAssignments && allows('DELIVERY_ASSIGNMENT_READ');
  const fund = deliveryAssignments?.canSelectRemittance && station('COD_REMITTANCE_READ');
  const returnLoad = deliveryAssignments?.routesHandbacks && station('DELIVERY_HANDBACK_CONFIRM');
  const linehaul = allows('LINEHAUL_TRIP_READ');
  const report = !!incidents && allows('LINEHAUL_INCIDENT_REPORT');
  const scans = take && pickup?.showQueue && sites.some(site => site.type === 'STATION'
    && siteAllows(site, 'PICKUP_TASK_READ') && siteAllows(site, 'PICKUP_CONFIRM'));
  const pickupLink = take ? () => setActiveTab('PICKUP') : undefined;
  const deliveryLink = deliver ? () => setActiveTab(legacy ? 'HOME' : 'TASKS') : undefined;
  const fundLink = fund ? () => setActiveTab('FUND') : undefined;
  const returnLink = returnLoad ? () => setActiveTab('RETURN') : undefined;
  const tripsLink = linehaul || report ? () => setActiveTab('TRANSPORT') : undefined;
  const handoverLink = linehaul ? () => setActiveTab('HANDOVER') : undefined;
  const tabs: { id: CourierTab; label: string; icon: CourierIconName }[] = [
    { id: 'HOME', label: 'Trang chủ', icon: 'menu' },
  ];
  if (!legacy && (take || deliver || returnLoad)) tabs.push({ id: 'TASKS', label: 'Nhiệm vụ', icon: 'list' });
  else if (tripsLink) tabs.push({ id: 'TRANSPORT', label: 'Chuyến xe', icon: 'truck' });
  if (take || deliver || linehaul) tabs.push({ id: 'SCAN', label: 'Quét mã', icon: 'scan' });
  if (fund) tabs.push({ id: 'FUND', label: 'Thu hộ', icon: 'money' });
  else if (linehaul) tabs.push({ id: 'HANDOVER', label: 'Bàn giao', icon: 'box' });
  tabs.push({ id: 'PROFILE', label: 'Cá nhân', icon: 'user' });
  const available: Record<CourierTab, boolean> = {
    HOME: true, PROFILE: true, QUEUE: !!scans, TASKS: !!(take || deliver || returnLoad),
    PICKUP: !!take, RETURN: !!returnLoad, FUND: !!fund, HANDOVER: linehaul,
    SCAN: !!(take || deliver || linehaul), TRANSPORT: linehaul || report,
  };
  const activeTab = available[requestedTab] ? requestedTab : 'HOME';
  const currentTab = activeTab === 'QUEUE' || activeTab === 'PICKUP' || activeTab === 'RETURN' ? 'TASKS' : activeTab;
  return (
    <SafeAreaView edges={['top', 'left', 'right']} style={styles.container}>
      <View style={styles.header}>
        <Wordmark />
        <Pressable accessibilityRole="button" accessibilityLabel="Thông tin cá nhân" style={styles.profile}
          onPress={() => setActiveTab('PROFILE')}>
          <Text style={styles.initials}>{subject?.displayName.trim().split(/\s+/).slice(-2).map(part => part[0]).join('').toUpperCase()}</Text>
        </Pressable>
      </View>
      <View style={styles.content} onLayout={event => setContentTop(event.nativeEvent.layout.y)}>
        {activeTab === 'HOME' && !legacy ? (
          <ShiftOverview key={courierScopeKey(snapshot)} appFocused={appFocused} subject={subject} sites={sites} session={sessionManager}
            pickup={take ? pickup : undefined} assignments={deliver ? deliveryAssignments : undefined}
            take={pickupLink} deliver={deliveryLink} fund={fundLink} handback={returnLink}
            trips={tripsLink} handover={handoverLink} />
        ) : activeTab === 'HOME' || activeTab === 'QUEUE' || activeTab === 'PICKUP' || activeTab === 'TASKS' || activeTab === 'FUND' || activeTab === 'RETURN' ? (
          <HomeScreen key={activeTab} initial={activeTab}
            sessionManager={sessionManager}
            subject={snapshot.subject}
            sites={snapshot.sites}
            deliveryAssignments={deliveryAssignments}
            pickup={pickup}
            deliveryRelease={deliveryRelease}
            deliveryCompletion={deliveryCompletion}
          />
        ) : activeTab === 'SCAN' ? (
          <ScannerEvidenceScreen
            onOpenDelivery={snapshot.accountId ? deliveryLink : undefined}
            onOpenPickup={snapshot.accountId ? pickupLink : undefined}
            onOpenHandover={snapshot.accountId ? handoverLink : undefined}
          />
        ) : activeTab === 'HANDOVER' ? (
          snapshot.accountId ? (
            <CourierLinehaulHandoverScreen
              accountId={snapshot.accountId}
              service={linehaulHandoverService}
              keyboardVerticalOffset={contentTop}
            />
          ) : (
            <View style={styles.missingAccount}>
              <Text style={styles.missingAccountText}>
                Không có định danh phiên Courier để đọc chuyển giao.
              </Text>
            </View>
          )
        ) : activeTab === 'TRANSPORT' ? (
          snapshot.accountId ? (
            <CourierTripsScreen
              key={JSON.stringify([snapshot.accountId, snapshot.subject?.securityVersion, snapshot.sites.map(site => [site.id, site.version]).sort()])}
              accountId={snapshot.accountId}
              service={linehaulHandoverService}
              incidents={report ? incidents : undefined}
              canReadTrips={linehaul}
              sites={snapshot.sites}
            />
          ) : (
            <View style={styles.missingAccount}>
              <Text style={styles.missingAccountText}>
                Không có định danh phiên Courier để đọc vận chuyển.
              </Text>
            </View>
          )
        ) : (
          <ProfileScreen scans={scans ? () => setActiveTab('QUEUE') : undefined} trips={tripsLink} handover={handoverLink} take={pickupLink} fund={fundLink}
            sessionManager={sessionManager}
            subject={snapshot.subject}
          />
        )}
      </View>

      <SafeAreaView edges={['bottom']} style={styles.tabBar}>
        {tabs.map(({ id, label, icon }) => {
          const selected = currentTab === id;
          return <Pressable key={id} testID={'tab-' + id.toLowerCase()} style={styles.tabItem}
            onPress={() => setActiveTab(id)} accessibilityRole="tab" accessibilityState={{ selected }}>
            <View style={[styles.glyph, id === 'SCAN' && styles.scan]}>
              <CourierIcon name={icon} muted={!selected && id !== 'SCAN'} />
            </View>
            <Text style={[styles.tabLabel, selected && styles.tabLabelActive]}>{label}</Text>
          </Pressable>;
        })}
      </SafeAreaView>
    </SafeAreaView>
  );
}

const { colors } = courierTheme;
const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: colors.canvas },
  header: { paddingHorizontal: 16, minHeight: 56, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  profile: { minHeight: 48, minWidth: 48, justifyContent: 'center', alignItems: 'center' },
  initials: { color: colors.ink, backgroundColor: colors.surface, borderRadius: 20, padding: 10, fontFamily: 'BeVietnamPro', fontSize: 13, fontWeight: '600' },
  content: { flex: 1 },
  tabBar: { flexDirection: 'row', backgroundColor: colors.surface, borderTopWidth: 1, borderTopColor: colors.border },
  tabItem: { flex: 1, paddingVertical: 8, minHeight: 64, gap: 4, alignItems: 'center' },
  glyph: { minHeight: 32, minWidth: 48, justifyContent: 'center', alignItems: 'center' },
  scan: { backgroundColor: colors.accent, borderRadius: 12 },
  tabLabel: { color: colors.muted, fontFamily: 'BeVietnamPro', fontSize: 11, textAlign: 'center' },
  tabLabelActive: { color: colors.ink, fontWeight: '600' },
  missingAccount: { flex: 1, justifyContent: 'center', padding: 20 },
  missingAccountText: { color: '#8a1c17', textAlign: 'center' },
});
