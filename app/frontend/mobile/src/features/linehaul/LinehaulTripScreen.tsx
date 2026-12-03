import React, { useEffect, useMemo, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';

import { CourierLinehaulService } from './courierLinehaulService';
import type { LinehaulTripFixture } from './linehaulTransport';

interface LinehaulTripScreenProps {
  actorId: string;
  service?: CourierLinehaulService;
}

export function LinehaulTripScreen({
  actorId,
  service,
}: LinehaulTripScreenProps) {
  const resolvedService = useMemo(
    () => service ?? new CourierLinehaulService(),
    [service],
  );
  const [trips, setTrips] = useState<LinehaulTripFixture[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [incidentReason, setIncidentReason] = useState('');

  useEffect(() => {
    void resolvedService.listTrips(actorId).then((items) => {
      setTrips(items);
      setSelectedId(items[0]?.id ?? null);
    });
  }, [actorId, resolvedService]);

  const trip = trips.find((item) => item.id === selectedId) ?? null;

  async function acknowledgeHandover() {
    if (!trip) return;
    const result = await resolvedService.acknowledgeHandover({
      tripId: trip.id,
      driverId: actorId,
      sealId: trip.sealId,
    });
    setNotice(result.accepted
      ? 'Bàn giao hợp lệ. Chỉ có thể khởi hành sau bước này.'
      : result.reason === 'INVALID_SEAL'
        ? 'Seal không hợp lệ.'
        : 'Chuyến không thuộc tài xế hiện tại.');
  }

  async function depart() {
    if (!trip) return;
    const result = await resolvedService.depart({ tripId: trip.id, driverId: actorId });
    setNotice(result.accepted
      ? 'Đã ghi khởi hành.'
      : 'Không thể khởi hành: chưa xác nhận bàn giao.');
  }

  async function arrive() {
    if (!trip) return;
    const result = await resolvedService.arrive({ tripId: trip.id, driverId: actorId });
    setNotice(result.accepted
      ? 'Đã báo đến điểm. Holder Hub vẫn chưa được chuyển bởi thao tác này.'
      : 'Chưa thể báo đến: chuyến chưa đang vận chuyển.');
  }

  async function recordIncident() {
    if (!trip || !incidentReason.trim()) return;
    await resolvedService.recordIncident({
      tripId: trip.id,
      driverId: actorId,
      reason: incidentReason.trim(),
    });
    setNotice('Đã ghi incident và giữ lịch sử chuyến.');
  }

  return (
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.section}>
        <Text style={styles.title}>Chuyến trung chuyển (Fixture CUR-06)</Text>
        {trips.length === 0 ? (
          <Text style={styles.empty}>Chưa có chuyến được giao.</Text>
        ) : (
          trips.map((item) => (
            <Pressable
              key={item.id}
              testID={`linehaul-trip-${item.id}`}
              style={[styles.tripRow, selectedId === item.id && styles.tripRowSelected]}
              onPress={() => setSelectedId(item.id)}
            >
              <Text style={styles.tripTitle}>{item.origin} → {item.destination}</Text>
              <Text style={styles.meta}>Manifest: {item.manifestId} · Seal: {item.sealId}</Text>
              <Text style={styles.meta}>Kiện: {item.expectedParcelCount} · Trạng thái: {item.status}</Text>
            </Pressable>
          ))
        )}
      </View>

      {trip ? (
        <View style={styles.section}>
          <Pressable
            testID="linehaul-handover-button"
            style={styles.primaryButton}
            onPress={() => void acknowledgeHandover()}
          >
            <Text style={styles.primaryText}>Xác nhận bàn giao</Text>
          </Pressable>
          <Pressable
            testID="linehaul-depart-button"
            style={styles.secondaryButton}
            onPress={() => void depart()}
          >
            <Text style={styles.secondaryText}>Khởi hành</Text>
          </Pressable>
          <Pressable
            testID="linehaul-arrive-button"
            style={styles.secondaryButton}
            onPress={() => void arrive()}
          >
            <Text style={styles.secondaryText}>Báo đến điểm</Text>
          </Pressable>

          <Text style={styles.label}>Incident</Text>
          <TextInput
            testID="linehaul-incident-input"
            style={styles.input}
            value={incidentReason}
            onChangeText={setIncidentReason}
            placeholder="Mô tả sự cố"
          />
          <Pressable
            testID="linehaul-incident-button"
            style={styles.secondaryButton}
            onPress={() => void recordIncident()}
          >
            <Text style={styles.secondaryText}>Ghi incident</Text>
          </Pressable>
        </View>
      ) : null}

      {notice ? (
        <View testID="linehaul-notice" style={styles.notice}>
          <Text style={styles.noticeText}>{notice}</Text>
        </View>
      ) : null}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { padding: 16, gap: 14 },
  section: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 8,
    padding: 14,
    gap: 10,
  },
  title: { fontSize: 15, fontWeight: '700', color: '#12263a' },
  empty: { color: '#5c6f82', fontSize: 13 },
  tripRow: { borderWidth: 1, borderColor: '#d9e0e6', borderRadius: 6, padding: 10 },
  tripRowSelected: { borderColor: '#0f52ba', backgroundColor: '#eef4ff' },
  tripTitle: { fontSize: 14, fontWeight: '700', color: '#12263a' },
  meta: { fontSize: 12, color: '#4a5d70', marginTop: 3 },
  primaryButton: {
    backgroundColor: '#0f52ba',
    borderRadius: 6,
    paddingVertical: 12,
    alignItems: 'center',
  },
  primaryText: { color: '#ffffff', fontWeight: '600' },
  secondaryButton: {
    borderWidth: 1,
    borderColor: '#0f52ba',
    borderRadius: 6,
    paddingVertical: 10,
    alignItems: 'center',
  },
  secondaryText: { color: '#0f52ba', fontWeight: '600' },
  label: { fontSize: 13, fontWeight: '600', color: '#223548' },
  input: {
    borderWidth: 1,
    borderColor: '#b9c4cf',
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 10,
  },
  notice: { backgroundColor: '#eef4ff', borderRadius: 6, padding: 10 },
  noticeText: { color: '#173d70', fontSize: 13 },
});
