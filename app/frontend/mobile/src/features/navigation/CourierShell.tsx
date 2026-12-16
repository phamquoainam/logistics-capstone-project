import type { CourierDeliveryCompletionService } from '../delivery/courierDeliveryCompletionService';
import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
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
import { courierTheme } from '../../components/courierTheme';

type CourierTab = 'HOME' | 'SCAN' | 'HANDOVER' | 'TRANSPORT' | 'PROFILE';

interface CourierShellProps {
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
  sessionManager,
  snapshot,
  linehaulHandoverService,
  deliveryAssignments,
  pickup,
  deliveryRelease,
  deliveryCompletion,
  incidents,
}: CourierShellProps) {
  const [activeTab, setActiveTab] = useState<CourierTab>('HOME');
  const [contentTop, setContentTop] = useState(0);

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <Text style={styles.headerTitle}>
          {activeTab === 'HOME'
            ? 'Trang chủ Courier'
            : activeTab === 'SCAN'
              ? 'Quét mã & Bằng chứng'
              : activeTab === 'HANDOVER'
                ? 'Bàn giao đường dài'
                : activeTab === 'TRANSPORT'
                  ? 'Vận chuyển đường dài'
                  : 'Tài khoản'}
        </Text>
      </View>

      <View style={styles.content} onLayout={event => setContentTop(event.nativeEvent.layout.y)}>
        {activeTab === 'HOME' ? (
          <HomeScreen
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
            onOpenDelivery={snapshot.accountId && deliveryAssignments ? () => setActiveTab('HOME') : undefined}
            onOpenHandover={snapshot.accountId ? () => setActiveTab('HANDOVER') : undefined}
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
              incidents={incidents}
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
          <ProfileScreen
            sessionManager={sessionManager}
            subject={snapshot.subject}
          />
        )}
      </View>

      <SafeAreaView edges={['bottom', 'left', 'right']} style={styles.tabBar}>
        <Pressable
          testID="tab-home"
          style={[styles.tabItem, activeTab === 'HOME' && styles.tabItemActive]}
          onPress={() => setActiveTab('HOME')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'HOME' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'HOME' && styles.tabLabelActive,
            ]}
          >
            Trang chủ
          </Text>
        </Pressable>
        <Pressable
          testID="tab-transport"
          style={[styles.tabItem, activeTab === 'TRANSPORT' && styles.tabItemActive]}
          onPress={() => setActiveTab('TRANSPORT')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'TRANSPORT' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'TRANSPORT' && styles.tabLabelActive,
            ]}
          >
            Vận chuyển
          </Text>
        </Pressable>
        <Pressable
          testID="tab-scan"
          style={[styles.tabItem, activeTab === 'SCAN' && styles.tabItemActive]}
          onPress={() => setActiveTab('SCAN')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'SCAN' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'SCAN' && styles.tabLabelActive,
            ]}
          >
            Quét mã
          </Text>
        </Pressable>
        <Pressable
          testID="tab-handover"
          style={[styles.tabItem, activeTab === 'HANDOVER' && styles.tabItemActive]}
          onPress={() => setActiveTab('HANDOVER')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'HANDOVER' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'HANDOVER' && styles.tabLabelActive,
            ]}
          >
            Bàn giao
          </Text>
        </Pressable>
        <Pressable
          testID="tab-profile"
          style={[styles.tabItem, activeTab === 'PROFILE' && styles.tabItemActive]}
          onPress={() => setActiveTab('PROFILE')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'PROFILE' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'PROFILE' && styles.tabLabelActive,
            ]}
          >
            Tài khoản
          </Text>
        </Pressable>
      </SafeAreaView>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: courierTheme.colors.canvas,
  },
  header: {
    backgroundColor: courierTheme.colors.ink,
    paddingTop: 48,
    paddingBottom: 14,
    paddingHorizontal: 16,
  },
  headerTitle: {
    color: courierTheme.colors.surface,
    fontSize: 18,
    fontWeight: '700',
  },
  content: {
    flex: 1,
  },
  tabBar: {
    flexDirection: 'row',
    backgroundColor: courierTheme.colors.surface,
    borderTopWidth: 1,
    borderTopColor: courierTheme.colors.border,
  },
  tabItem: {
    flex: 1,
    paddingVertical: 14,
    minHeight: courierTheme.minimumTouchSize,
    alignItems: 'center',
  },
  tabItemActive: {
    borderTopWidth: 2,
    borderTopColor: courierTheme.colors.brandOrange,
  },
  tabLabel: {
    fontSize: 14,
    fontWeight: '600',
    color: courierTheme.colors.muted,
  },
  tabLabelActive: {
    color: courierTheme.colors.action,
  },
  missingAccount: {
    flex: 1,
    justifyContent: 'center',
    padding: 20,
  },
  missingAccountText: {
    color: '#8a1c17',
    textAlign: 'center',
  },
});
