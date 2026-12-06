import type { CourierDeliveryCompletionService } from '../delivery/courierDeliveryCompletionService';
import React, { useState } from 'react';
import { CourierDeliveryAssignmentsPanel } from '../delivery/CourierDeliveryAssignmentsPanel';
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

import type { CourierSite, CourierSubject } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from '../auth/courierAuthSession';
import { formatCourierAuthError } from '../auth/courierErrorMessages';

interface HomeScreenProps {
  sessionManager: CourierAuthSessionManager;
  subject: CourierSubject | null;
  sites: CourierSite[];
  deliveryAssignments?: CourierDeliveryAssignmentService;
  deliveryRelease?: CourierDeliveryReleaseService;
  deliveryCompletion?: CourierDeliveryCompletionService;
}

export function HomeScreen({ sessionManager, subject, sites, deliveryAssignments, deliveryRelease, deliveryCompletion }: HomeScreenProps) {
  const [refreshSequence, setRefreshSequence] = useState(0);
  const [refreshing, setRefreshing] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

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
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.headerRow}>
        <View>
          <Text style={styles.greeting}>
            {subject ? subject.displayName : 'Courier'}
          </Text>
          <Text style={styles.caption}>Trạng thái phiên: Đang hoạt động</Text>
        </View>
        <Pressable
          testID="home-refresh-button"
          style={[styles.refreshButton, refreshing && styles.buttonDisabled]}
          disabled={refreshing}
          onPress={() => void handleRefresh()}
          accessibilityRole="button"
        >
          {refreshing ? (
            <ActivityIndicator size="small" color="#0f52ba" />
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

      <View style={styles.section}>
        <Text style={styles.sectionTitle}>Địa điểm được cấp quyền</Text>
        {sites.length === 0 ? (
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
        )}
      </View>

      <CourierDeliveryAssignmentsPanel service={deliveryAssignments} releaseService={deliveryRelease} completionService={deliveryCompletion} accountId={subject?.accountId ?? null}
        securityVersion={subject?.securityVersion ?? null} sites={sites} refreshSequence={refreshSequence} />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    padding: 16,
    gap: 14,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 8,
    padding: 14,
  },
  greeting: {
    fontSize: 17,
    fontWeight: '700',
    color: '#12263a',
  },
  caption: {
    fontSize: 13,
    color: '#4a5d70',
    marginTop: 2,
  },
  refreshButton: {
    borderWidth: 1,
    borderColor: '#0f52ba',
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 8,
    minWidth: 78,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.6,
  },
  refreshText: {
    color: '#0f52ba',
    fontSize: 13,
    fontWeight: '600',
  },
  section: {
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
    marginBottom: 8,
  },
  emptyText: {
    fontSize: 14,
    color: '#5c6f82',
  },
  siteRow: {
    paddingVertical: 8,
    borderTopWidth: 1,
    borderTopColor: '#edf1f5',
  },
  siteName: {
    fontSize: 14,
    fontWeight: '600',
    color: '#12263a',
  },
  siteMeta: {
    fontSize: 12,
    color: '#5c6f82',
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
    fontSize: 13,
  },
});
