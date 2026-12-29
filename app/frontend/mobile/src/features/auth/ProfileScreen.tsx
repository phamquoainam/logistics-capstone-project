import React, { useState } from 'react';
import { CourierIcon, type CourierIconName } from '../../components/CourierVisuals';
import { ActivityIndicator, ScrollView, Pressable, StyleSheet, Text, View } from 'react-native';

import type { CourierSubject } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from './courierAuthSession';
import { formatCourierAuthError } from './courierErrorMessages';

interface ProfileScreenProps {
  scans?: () => void; trips?: () => void; handover?: () => void; take?: () => void; fund?: () => void;
  sessionManager: CourierAuthSessionManager;
  subject: CourierSubject | null;
}

export function ProfileScreen({ sessionManager, subject, scans, trips, handover, take, fund }: ProfileScreenProps) {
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

  const links: [CourierIconName, string, (() => void) | undefined][] = [
    ['box', 'Lịch lấy hàng', take], ['money', 'Nộp quỹ và biên nhận', fund],
    ['refresh', 'Đồng bộ và lịch sử quét', scans],
    ['list', 'Bàn giao đường dài', handover], ['truck', 'Chuyến liên trạm', trips],
  ];
  return (
    <ScrollView contentContainerStyle={styles.container}>
      <Text accessibilityRole="header" style={styles.title}>Cá nhân</Text>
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

      {links.some(link => link[2]) && <View style={styles.card}>
        {links.map(([icon, title, open]) => open && <Pressable key={title} accessibilityRole="button"
          style={styles.link} disabled={pending !== null} onPress={open}>
          <CourierIcon name={icon} />
          <Text style={[styles.value, styles.grow]}>{title}</Text>
          <CourierIcon name="next" />
        </Pressable>)}
      </View>}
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
          <ActivityIndicator color="#161616" />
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
          <ActivityIndicator color="#161616" />
        ) : (
          <Text style={styles.logoutText}>Đăng xuất</Text>
        )}
      </Pressable>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  title: { color: '#161616', fontFamily: 'BeVietnamPro', fontSize: 26, fontWeight: '700' },
  link: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 56 },
  grow: { flex: 1 },
  container: {
    padding: 16,
    gap: 16,
  },
  card: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#DCDED5',
    borderRadius: 16,
    padding: 14,
  },
  sectionTitle: {
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '700',
    color: '#161616',
    marginBottom: 10,
  },
  row: {
    paddingVertical: 8,
    borderTopWidth: 1,
    borderTopColor: '#DCDED5',
  },
  label: {
    fontFamily: 'BeVietnamPro', fontSize: 12,
    color: '#5D6258',
  },
  value: {
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '600',
    color: '#161616',
    marginTop: 2,
  },
  logoutButton: {
    backgroundColor: '#FFFFFF',
    borderRadius: 10, minHeight: 48,
    paddingVertical: 13,
    alignItems: 'center',
  },
  refreshButton: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#5D6258',
    borderRadius: 10, minHeight: 48,
    paddingVertical: 13,
    alignItems: 'center',
  },
  refreshText: {
    color: '#161616',
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '600',
  },
  error: {
    color: '#b71c1c',
  },
  buttonDisabled: {
    opacity: 0.65,
  },
  logoutText: {
    color: '#8A1C17',
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '600',
  },
});
