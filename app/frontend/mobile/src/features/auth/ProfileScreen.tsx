import React, { useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native';

import type { CourierSubject } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from './courierAuthSession';
import { formatCourierAuthError } from './courierErrorMessages';

interface ProfileScreenProps {
  sessionManager: CourierAuthSessionManager;
  subject: CourierSubject | null;
}

export function ProfileScreen({ sessionManager, subject }: ProfileScreenProps) {
  const [pending, setPending] = useState<'refresh' | 'logout' | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function handleRefresh() {
    if (pending) return;
    setPending('refresh');
    setError(null);
    try {
      await sessionManager.reloadContext();
    } catch (cause) {
      setError(formatCourierAuthError(cause));
    } finally {
      setPending(null);
    }
  }

  async function handleLogout() {
    if (pending) return;
    setPending('logout');
    try {
      await sessionManager.logout();
    } catch (cause) {
      setError(formatCourierAuthError(cause));
    } finally {
      setPending(null);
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

      {error && <Text accessibilityRole="alert" style={styles.error}>{error}</Text>}
      <Pressable
        testID="profile-refresh-button"
        style={[styles.refreshButton, pending !== null && styles.buttonDisabled]}
        disabled={pending !== null}
        onPress={() => void handleRefresh()}
        accessibilityRole="button"
        accessibilityLabel="Làm mới thông tin tài khoản"
        accessibilityState={{ disabled: pending !== null, busy: pending === 'refresh' }}
      >
        {pending === 'refresh' ? (
          <ActivityIndicator color="#12263a" />
        ) : (
          <Text style={styles.refreshText}>Làm mới thông tin tài khoản</Text>
        )}
      </Pressable>

      <Pressable
        testID="profile-logout-button"
        style={[styles.logoutButton, pending !== null && styles.buttonDisabled]}
        disabled={pending !== null}
        onPress={() => void handleLogout()}
        accessibilityRole="button"
      >
        {pending === 'logout' ? (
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
  refreshButton: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#5c6f82',
    borderRadius: 6,
    paddingVertical: 13,
    alignItems: 'center',
  },
  refreshText: {
    color: '#12263a',
    fontSize: 15,
    fontWeight: '600',
  },
  error: {
    color: '#b71c1c',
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
