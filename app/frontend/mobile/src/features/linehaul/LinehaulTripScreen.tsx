import React, { useEffect, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import type { CourierSite } from '../../platform/api/courierNativeApi';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import { CourierLinehaulService } from './courierLinehaulService';
import type { LinehaulTrip, LinehaulTripSummary } from './linehaulTransport';

interface LinehaulTripScreenProps {
  service?: CourierLinehaulService;
  sites?: CourierSite[];
}

function failureMessage(error: unknown, message: string): string {
  const reason = error instanceof CourierApiError
    ? error.code
    : error instanceof Error
      ? error.message
      : String(error);
  return `${message} (${reason})`;
}

export function LinehaulTripScreen({ service, sites = [] }: LinehaulTripScreenProps) {
  const [trips, setTrips] = useState<LinehaulTripSummary[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [detailError, setDetailError] = useState<{ id: string; message: string } | null>(null);
  const [detail, setDetail] = useState<{ id: string; trip: LinehaulTrip } | null>(null);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const [loading, setLoading] = useState(Boolean(service));

  useEffect(() => {
    if (!service) return;
    let active = true;
    void service.listTrips()
      .then((page) => {
        if (!active) return;
        setTrips(page.items);
        setNextAfter(page.nextAfter);
        setSelectedId(page.items[0]?.id ?? null);
        setLoadError(null);
      })
      .catch((error: unknown) => {
        if (active) {
          setLoadError(failureMessage(
            error,
            'Không thể tải các chuyến được giao từ dịch vụ Courier.',
          ));
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [service]);

  useEffect(() => {
    if (!service || !selectedId) return;
    let active = true;
    void service.getTrip(selectedId)
      .then((trip) => {
        if (active) {
          setDetail({ id: selectedId, trip });
          setDetailError(null);
        }
      })
      .catch((error: unknown) => {
        if (active) {
          setDetailError({
            id: selectedId,
            message: failureMessage(error, 'Không thể tải chi tiết chuyến được giao.'),
          });
        }
      });
    return () => {
      active = false;
    };
  }, [service, selectedId]);

  const loadNextPage = async () => {
    if (!service || !nextAfter || loadingMore) return;
    setLoadingMore(true);
    setLoadError(null);
    try {
      const page = await service.listTrips(nextAfter);
      setTrips((current) => [...current, ...page.items]);
      setNextAfter(page.nextAfter);
    } catch (error) {
      setLoadError(failureMessage(
        error,
        'Không thể tải thêm các chuyến được giao từ dịch vụ Courier.',
      ));
    } finally {
      setLoadingMore(false);
    }
  };

  if (!service) {
    return (
      <View style={styles.container}>
        <View style={styles.section}>
          <Text style={styles.title}>Chuyến trung chuyển chưa khả dụng</Text>
          <Text style={styles.empty}>
            Chưa có kết nối tới producer Dispatch thật. Không hiển thị hoặc cập nhật chuyến mô phỏng.
          </Text>
        </View>
      </View>
    );
  }

  const trip = trips.find((item) => item.id === selectedId) ?? null;
  const selectedDetail = detail?.id === selectedId ? detail.trip : null;
  const selectedDetailError = detailError?.id === selectedId ? detailError.message : null;
  const selectedDetailLoading =
    selectedId !== null && !selectedDetail && !selectedDetailError;

  return (
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.section}>
        <Text style={styles.title}>Chuyến trung chuyển (chỉ đọc)</Text>
        {loadError ? (
          <Text testID="linehaul-load-error" style={styles.error} accessibilityRole="alert">
            {loadError}
          </Text>
        ) : null}
        {loading ? <Text style={styles.empty}>Đang tải chuyến được giao...</Text> : null}
        {trips.length === 0 && !loading && !loadError ? (
          <Text style={styles.empty}>Chưa có chuyến được giao.</Text>
        ) : null}
        {trips.map((item) => (
          <Pressable
            key={item.id}
            testID={`linehaul-trip-${item.id}`}
            style={[styles.tripRow, selectedId === item.id && styles.tripRowSelected]}
            onPress={() => setSelectedId(item.id)}
            accessibilityRole="button"
          >
            <Text style={styles.tripTitle}>{item.code}</Text>
            <Text style={styles.meta}>
              {sites.find((site) => site.id === item.originSiteId)?.code ?? item.originSiteId}
              {' → '}
              {item.destinationCode}
            </Text>
            <Text style={styles.meta}>
              Manifest: {item.manifestId} · Seal: {item.sealId}
            </Text>
            <Text style={styles.meta}>
              Kiện: {item.itemCount} · Trạng thái: {item.status}
            </Text>
          </Pressable>
        ))}
        {nextAfter ? (
          <Pressable
            testID="linehaul-load-more"
            style={styles.loadMore}
            onPress={() => void loadNextPage()}
            disabled={loadingMore}
            accessibilityRole="button"
          >
            <Text style={styles.loadMoreLabel}>
              {loadingMore ? 'Đang tải...' : 'Tải thêm chuyến'}
            </Text>
          </Pressable>
        ) : null}
      </View>

      {trip ? (
        <View style={styles.section}>
          <Text style={styles.title}>Chi tiết chuyến {trip.code}</Text>
          {selectedDetailLoading ? (
            <Text style={styles.empty}>Đang tải chi tiết chuyến...</Text>
          ) : null}
          {selectedDetailError ? (
            <Text testID="linehaul-detail-error" style={styles.error} accessibilityRole="alert">
              {selectedDetailError}
            </Text>
          ) : null}
          {selectedDetail ? (
            <>
              <Text style={styles.meta}>
                Manifest: {selectedDetail.manifestId} · Seal: {selectedDetail.sealId}
              </Text>
              <Text style={styles.meta}>
                Danh sách kiện ({selectedDetail.items.length})
              </Text>
              {selectedDetail.items.map((item) => (
                <Text key={item.parcelId} style={styles.meta}>
                  {item.barcode}
                </Text>
              ))}
            </>
          ) : null}
          <Text style={styles.meta}>
            Chỉ xem dữ liệu do Dispatch trả về; chưa có API được chấp thuận cho bàn giao,
            khởi hành hoặc đến đích.
          </Text>
        </View>
      ) : null}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, padding: 16, gap: 14 },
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
  error: { color: '#8a1c17', fontSize: 13 },
  tripRow: { borderWidth: 1, borderColor: '#d9e0e6', borderRadius: 6, padding: 10 },
  tripRowSelected: { borderColor: '#0f52ba', backgroundColor: '#eef4ff' },
  tripTitle: { fontSize: 14, fontWeight: '700', color: '#12263a' },
  loadMore: { alignItems: 'center', paddingVertical: 10 },
  loadMoreLabel: { color: '#0f52ba', fontSize: 13, fontWeight: '700' },
  meta: { fontSize: 12, color: '#4a5d70', marginTop: 3 },
});
