import React from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { courierTheme } from '../../components/courierTheme';

interface ScannerEvidenceScreenProps {
  onOpenPickup?: () => void;
  onOpenDelivery?: () => void;
  onOpenHandover?: () => void;
}

// Only the owning task may authorize a scan or attach evidence to a parcel.
export function ScannerEvidenceScreen({ onOpenPickup, onOpenDelivery, onOpenHandover }: ScannerEvidenceScreenProps) {
  const destinations = [
    {
      title: 'Mở lịch lấy hàng',
      description: 'Chọn nhiệm vụ và quét từng kiện tại điểm lấy hàng.',
      open: onOpenPickup,
    },
    {
      title: 'Mở phân công giao hàng',
      description: 'Quét kiện khi nhận tải hoặc chụp ảnh khi giao hàng.',
      open: onOpenDelivery,
    },
    {
      title: 'Mở chuyến bàn giao',
      description: 'Quét mã niêm phong (Seal), sau đó quét từng kiện trong chuyến.',
      open: onOpenHandover,
    },
  ];

  return (
    <ScrollView testID="scan-unavailable" contentContainerStyle={styles.container}>
      <Text accessibilityRole="header" style={styles.title}>
        {onOpenPickup || onOpenDelivery || onOpenHandover ? 'Chọn nhiệm vụ để quét' : 'Quét mã chưa khả dụng'}
      </Text>
      <Text style={styles.message}>
        Chỉ có thể quét mã trong nhiệm vụ được giao cho bạn.
      </Text>
      {(onOpenPickup || onOpenDelivery || onOpenHandover) && (
        <View style={styles.options}>
          {destinations.map(({ title, description, open }) => open && (
            <Pressable
              key={title}
              accessibilityRole="button"
              accessibilityLabel={title}
              accessibilityHint={description}
              onPress={open}
              style={({ pressed }) => [styles.action, pressed && styles.pressed]}
            >
              <View style={styles.label}>
                <Text style={styles.actionTitle}>{title}</Text>
                <Text style={styles.message}>{description}</Text>
              </View>
              <Text accessible={false} style={styles.arrow}>›</Text>
            </Pressable>
          ))}
        </View>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { padding: 16, gap: 8 },
  title: { fontFamily: 'BeVietnamPro', fontSize: 20, fontWeight: '700', color: courierTheme.colors.ink },
  message: { fontFamily: 'BeVietnamPro', fontSize: 15, lineHeight: 22, color: courierTheme.colors.muted },
  options: {
    marginTop: 8,
    borderRadius: 10,
    overflow: 'hidden',
    backgroundColor: courierTheme.colors.border,
    gap: StyleSheet.hairlineWidth,
  },
  action: {
    flexDirection: 'row',
    alignItems: 'center',
    minHeight: courierTheme.minimumTouchSize,
    padding: 16,
    gap: 12,
    backgroundColor: courierTheme.colors.surface,
  },
  pressed: { backgroundColor: courierTheme.colors.canvas },
  label: { flex: 1, gap: 4 },
  actionTitle: { color: courierTheme.colors.action, fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '700' },
  arrow: { fontFamily: 'BeVietnamPro', fontSize: 28, color: courierTheme.colors.action },
});
