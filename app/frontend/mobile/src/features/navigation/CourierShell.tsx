import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { ProfileScreen } from '../auth/ProfileScreen';
import { HomeScreen } from '../tasks/HomeScreen';

type CourierTab = 'HOME' | 'PROFILE';

interface CourierShellProps {
  sessionManager: CourierAuthSessionManager;
  snapshot: CourierAuthSnapshot;
}

export function CourierShell({ sessionManager, snapshot }: CourierShellProps) {
  const [activeTab, setActiveTab] = useState<CourierTab>('HOME');

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <Text style={styles.headerTitle}>
          {activeTab === 'HOME' ? 'Trang chủ Courier' : 'Tài khoản'}
        </Text>
      </View>

      <View style={styles.content}>
        {activeTab === 'HOME' ? (
          <HomeScreen
            sessionManager={sessionManager}
            subject={snapshot.subject}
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
