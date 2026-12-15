import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { type CourierCompletionReference, validCompletionReference } from './courierDeliveryCompletion';

const labels = {
  RECIPIENT_ABSENT: 'Người nhận vắng mặt',
  RECIPIENT_RESCHEDULED: 'Người nhận hẹn giao lại',
  REFUSED: 'Người nhận từ chối nhận hàng',
  UNREACHABLE: 'Chưa liên lạc được với người nhận',
  WRONG_ADDRESS: 'Địa chỉ giao chưa đúng',
} as const;
type Reason = keyof typeof labels;

/** In-memory presentation only. The owner still has to verify contact evidence before a write. */
export interface FailureReview {
  reference: CourierCompletionReference;
  reasons: readonly Reason[];
  onReview: (reference: CourierCompletionReference, reason: Reason) => void;
}

export function hasFailureOptions(review: FailureReview): boolean {
  return validCompletionReference(review.reference) && Array.isArray(review.reasons)
    && review.reasons.length > 0 && new Set(review.reasons).size === review.reasons.length
    && review.reasons.every(reason => typeof reason === 'string' && Object.hasOwn(labels, reason));
}

export function CourierFailureDraft({ review, onCancel }: { review: FailureReview; onCancel(): void }) {
  const [reason, setReason] = useState<Reason | null>(null);
  const [confirmed, setConfirmed] = useState(false);
  const ready = confirmed && reason !== null && review.reasons.includes(reason);
  return <View style={styles.form}>
    <Text accessibilityRole="header" style={styles.heading}>Vì sao chưa giao được kiện?</Text>
    <View accessibilityRole="radiogroup" accessibilityLabel="Lý do giao không thành công">
      {review.reasons.map(option => {
        const selected = reason === option;
        return <Pressable key={option} accessibilityRole="radio" accessibilityLabel={labels[option]}
          accessibilityState={{ checked: selected }} style={[styles.row, selected && styles.selected]}
          onPress={() => {
            if (!selected) { setReason(option); setConfirmed(false); }
          }}>
          <View style={[styles.circle, selected && styles.chosen]} />
          <Text style={styles.label}>{labels[option]}</Text>
        </Pressable>;
      })}
    </View>
    {reason && <>
      <Pressable accessibilityRole="checkbox" accessibilityState={{ checked: confirmed }}
        accessibilityLabel="Tôi đã thử giao kiện này và xác nhận lý do đã chọn"
        style={styles.row} onPress={() => setConfirmed(value => !value)}>
        <View style={[styles.box, confirmed && styles.chosen]}>
          {confirmed && <Text style={styles.tick}>✓</Text>}
        </View>
        <Text style={styles.label}>Tôi đã thử giao kiện này và xác nhận lý do đã chọn.</Text>
      </Pressable>
      <Text style={styles.note}>Bạn vẫn giữ kiện cho đến khi có biên nhận bàn giao.</Text>
    </>}
    <Pressable accessibilityRole="button" accessibilityState={{ disabled: !ready }} disabled={!ready}
      style={[styles.next, !ready && styles.disabled]}
      onPress={() => { if (ready) review.onReview(review.reference, reason); }}>
      <Text style={styles.nextText}>Kiểm tra trước khi gửi</Text>
    </Pressable>
    <Pressable accessibilityRole="button" style={styles.cancel} onPress={onCancel}>
      <Text style={styles.cancelText}>Quay lại chi tiết kiện</Text>
    </Pressable>
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  form: { gap: 8 },
  heading: { fontSize: 17, fontWeight: '700', color: colors.ink },
  row: { flexDirection: 'row', gap: 12, alignItems: 'center', minHeight: minimumTouchSize,
    padding: 10, borderBottomWidth: 1, borderBottomColor: colors.border },
  selected: { backgroundColor: colors.canvas, borderBottomColor: colors.brandOrange },
  circle: { width: 20, height: 20, borderRadius: 10, borderWidth: 2, borderColor: colors.action },
  box: { width: 20, height: 20, borderRadius: 4, borderWidth: 2, borderColor: colors.action,
    alignItems: 'center', justifyContent: 'center' },
  chosen: { backgroundColor: colors.brandOrange },
  tick: { color: colors.action, fontWeight: '800', fontSize: 13, lineHeight: 16 },
  label: { flex: 1, color: colors.ink, fontSize: 15, lineHeight: 22 },
  note: { color: colors.ink, fontSize: 14, lineHeight: 20 },
  next: { minHeight: minimumTouchSize, backgroundColor: colors.action, justifyContent: 'center', padding: 12, borderRadius: 8 },
  nextText: { textAlign: 'center', color: colors.surface, fontSize: 15, fontWeight: '700' },
  disabled: { opacity: 0.55 },
  cancel: { minHeight: minimumTouchSize, justifyContent: 'center' },
  cancelText: { textAlign: 'center', color: colors.action, fontSize: 15, fontWeight: '600' },
});
