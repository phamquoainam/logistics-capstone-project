import React from 'react';
import { StyleSheet, Text, View } from 'react-native';

/** Dedicated task workflows own their current assignment, native camera and
 * evidence contracts. No general scan/evidence producer is registered yet. */
export function ScannerEvidenceScreen() {
  return (
    <View testID="scan-unavailable" style={styles.container}>
      <Text accessibilityRole="header" style={styles.title}>Quét mã chưa khả dụng</Text>
      <Text style={styles.message}>
        Chưa có dịch vụ quét mã và nhiệm vụ hợp lệ cho màn hình này.
        Mở nhiệm vụ được giao tại Trang chủ hoặc Bàn giao để quét mã và ghi nhận bằng chứng.
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { margin: 16, padding: 16, gap: 10, backgroundColor: '#ffffff', borderRadius: 8 },
  title: { fontSize: 16, fontWeight: '700', color: '#12263a' },
  message: { fontSize: 14, lineHeight: 22, color: '#4a5d70' },
});
