import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { ProfileScreen } from '../auth/ProfileScreen';
import type { CourierScanEvidenceService } from '../scanning/courierScanEvidenceService';
import { ScannerEvidenceScreen } from '../scanning/ScannerEvidenceScreen';
import type { CourierLinehaulService } from '../linehaul/courierLinehaulService';
import { LinehaulTripScreen } from '../linehaul/LinehaulTripScreen';
import { HomeScreen } from '../tasks/HomeScreen';

type CourierTab = 'HOME' | 'SCAN' | 'TRIPS' | 'PROFILE';

interface CourierShellProps {
  sessionManager: CourierAuthSessionManager;
  snapshot: CourierAuthSnapshot;
  scanEvidenceService?: CourierScanEvidenceService;
  linehaulService?: CourierLinehaulService;
}

export function CourierShell({
  sessionManager,
  snapshot,
  scanEvidenceService,
  linehaulService,
}: CourierShellProps) {
  const [activeTab, setActiveTab] = useState<CourierTab>('HOME');

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <Text style={styles.headerTitle}>
          {activeTab === 'HOME'
            ? 'Trang chủ Courier'
            : activeTab === 'SCAN'
              ? 'Quét mã & Bằng chứng'
              : activeTab === 'TRIPS'
                ? 'Chuyến trung chuyển'
              : 'Tài khoản'}
        </Text>
      </View>

      <View style={styles.content}>
        {activeTab === 'HOME' ? (
          <HomeScreen
            sessionManager={sessionManager}
            subject={snapshot.subject}
            sites={snapshot.sites}
          />
        ) : activeTab === 'SCAN' ? (
          <ScannerEvidenceScreen
            actorId={snapshot.accountId ?? ''}
            service={scanEvidenceService}
          />
        ) : activeTab === 'TRIPS' ? (
          <LinehaulTripScreen
            service={linehaulService}
            sites={snapshot.sites}
          />
        ) : (
          <ProfileScreen
            sessionManager={sessionManager}
            subject={snapshot.subject}
          />
        )}
      </View>

      <View style={styles.tabBar}>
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
        <Pressable
          testID="tab-trips"
          style={[styles.tabItem, activeTab === 'TRIPS' && styles.tabItemActive]}
          onPress={() => setActiveTab('TRIPS')}
          accessibilityRole="tab"
          accessibilityState={{ selected: activeTab === 'TRIPS' }}
        >
          <Text
            style={[
              styles.tabLabel,
              activeTab === 'TRIPS' && styles.tabLabelActive,
            ]}
          >
            Chuyến
          </Text>
        </Pressable>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#f4f6f8',
  },
  header: {
    backgroundColor: '#12263a',
    paddingTop: 48,
    paddingBottom: 14,
    paddingHorizontal: 16,
  },
  headerTitle: {
    color: '#ffffff',
    fontSize: 18,
    fontWeight: '700',
  },
  content: {
    flex: 1,
  },
  tabBar: {
    flexDirection: 'row',
    backgroundColor: '#ffffff',
    borderTopWidth: 1,
    borderTopColor: '#d9e0e6',
  },
  tabItem: {
    flex: 1,
    paddingVertical: 14,
    alignItems: 'center',
  },
  tabItemActive: {
    borderTopWidth: 2,
    borderTopColor: '#0f52ba',
  },
  tabLabel: {
    fontSize: 14,
    fontWeight: '600',
    color: '#5c6f82',
  },
  tabLabelActive: {
    color: '#0f52ba',
  },
});
