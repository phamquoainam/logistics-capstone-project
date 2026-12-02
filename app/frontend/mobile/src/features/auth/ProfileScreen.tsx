import React, { useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native';

import type { CourierSubject } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from './courierAuthSession';

interface ProfileScreenProps {
  sessionManager: CourierAuthSessionManager;
  subject: CourierSubject | null;
}

export function ProfileScreen({ sessionManager, subject }: ProfileScreenProps) {
  const [pending, setPending] = useState(false);

  async function handleLogout() {
    if (pending) return;
    setPending(true);
    try {
      await sessionManager.logout();
    } finally {
      setPending(false);
    }
  }

  return (
    <View style={styles.container}>
      <View style={styles.card}>
        <Text style={styles.sectionTitle}>Thông tin tài khoản Courier</Text>
        <View style={styles.row}>
          <Text style={styles.label}>Tên hiển thị</Text>
          <Text style={styles.value}>{subject?.displayName ?? '—'}</Text>
        </View>
        <View style={styles.row}>
          <Text style={styles.label}>Mã tài khoản</Text>
          <Text style={styles.value}>{subject?.accountId ?? '—'}</Text>
        </View>
        <View style={styles.row}>
          <Text style={styles.label}>Phiên bản bảo mật</Text>
          <Text style={styles.value}>
            {subject ? `v${subject.securityVersion}` : '—'}
          </Text>
        </View>
      </View>

      <Pressable
        testID="profile-logout-button"
        style={[styles.logoutButton, pending && styles.buttonDisabled]}
        disabled={pending}
        onPress={() => void handleLogout()}
        accessibilityRole="button"
      >
        {pending ? (
          <ActivityIndicator color="#ffffff" />
        ) : (
          <Text style={styles.logoutText}>Đăng xuất</Text>
        )}
      </Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    padding: 16,
    gap: 16,
  },
  card: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 8,
    padding: 14,
  },
  sectionTitle: {
    fontSize: 15,
    fontWeight: '700',
    color: '#12263a',
    marginBottom: 10,
  },
  row: {
    paddingVertical: 8,
    borderTopWidth: 1,
    borderTopColor: '#edf1f5',
  },
  label: {
    fontSize: 12,
    color: '#5c6f82',
  },
  value: {
    fontSize: 14,
    fontWeight: '600',
    color: '#12263a',
    marginTop: 2,
  },
  logoutButton: {
    backgroundColor: '#b71c1c',
    borderRadius: 6,
    paddingVertical: 13,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.65,
  },
  logoutText: {
    color: '#ffffff',
    fontSize: 15,
    fontWeight: '600',
  },
});
