import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { type CourierCompletionReference, validCompletionReference } from './courierDeliveryCompletion';
import {
  outcomes, reasons, sites, observationProblem, paymentReason, proposedTime, type ContactOutcome,
  type FailureObservation, type FailureReason, type SiteVerification,
} from './courierFailureObservation';

/** In-memory presentation only. The owner still has to verify contact evidence before a write. */
export interface FailureReview {
  reference: CourierCompletionReference;
  reasons: readonly FailureReason[];
  codCount?: number;
  onReview: (reference: CourierCompletionReference, observation: FailureObservation) => void;
}

export function hasFailureOptions(review: FailureReview): boolean {
  return validCompletionReference(review.reference) && Array.isArray(review.reasons)
    && review.reasons.length > 0 && new Set(review.reasons).size === review.reasons.length
    && review.reasons.every(reason => typeof reason === 'string' && Object.hasOwn(reasons, reason));
}

function Choices<T extends string>({ title, options, labels, value, choose }: {
  title: string; options: readonly T[]; labels: Record<T, string>; value: T | null; choose(option: T | null): void;
}) {
  return <View>
    <Text accessibilityRole="header" style={styles.heading}>{title}</Text>
    {value ? <Pressable accessibilityRole="button" style={[styles.row, styles.selected]}
      accessibilityLabel={`Sửa ${title.toLowerCase()}, ${labels[value]}`} onPress={() => choose(null)}>
      <Text style={styles.label}>{labels[value]}</Text>
      <Text style={styles.cancelText}>Sửa</Text>
    </Pressable> : <View accessibilityRole="radiogroup" accessibilityLabel={title}>
      {options.map(option => (
        <Pressable key={option} accessibilityRole="radio" accessibilityLabel={labels[option]}
          accessibilityState={{ checked: false }} style={styles.row}
          onPress={() => choose(option)}>
          <View style={styles.circle} />
          <Text style={styles.label}>{labels[option]}</Text>
        </Pressable>
      ))}
    </View>}
  </View>;
}

export function CourierFailureDraft({ review, onCancel }: { review: FailureReview; onCancel(): void }) {
  const [reason, setReason] = useState<FailureReason | null>(null);
  const [outcome, setOutcome] = useState<ContactOutcome | null>(null);
  const [site, setSite] = useState<SiteVerification | null>(null);
  const [confirmed, setConfirmed] = useState(false);
  const [note, setNote] = useState('');
  const [appointment, setAppointment] = useState('');
  const [editedAt, setEditedAt] = useState(0);
  const proposedAt = proposedTime(appointment);
  const entry = reason && outcome && site && review.reasons.includes(reason)
    ? { reason, outcome, site, ...(note.trim() && { note: note.trim() }), ...(proposedAt && { proposedAt }) } : null;
  const problem = appointment && !proposedAt ? 'Nhập ngày giờ theo mẫu 31/12/2026 14:30.'
    : proposedAt && (Date.parse(proposedAt) <= editedAt || Date.parse(proposedAt) >= editedAt + 86400000)
      ? 'Chọn thời điểm trong 24 giờ tới.' : entry && observationProblem(entry);
  const contacts = (Object.keys(outcomes) as ContactOutcome[]).filter(value =>
    !!review.codCount || (value !== 'RECIPIENT_REFUSED_COD' && value !== 'RECIPIENT_UNABLE_TO_PAY_COD'));
  const confirm = review.codCount ? `Tôi xác nhận chưa giao cả ${review.codCount} kiện và chưa thu tiền`
    : 'Tôi đã thử giao kiện này và xác nhận thông tin đã chọn';
  const ready = confirmed && entry !== null && !problem;
  return <View style={styles.form}>
    <Text accessibilityRole="header" style={styles.heading}>Không giao được kiện</Text>
    {!!review.codCount && <Text style={styles.note}>Báo thất bại cho cả đơn COD gồm {review.codCount} kiện.</Text>}
    <Choices title="Lý do" options={review.reasons} labels={reasons} value={reason}
      choose={value => {
        if (reason && paymentReason(reason)) setOutcome(null);
        setReason(value); setConfirmed(false); setNote(''); setAppointment('');
      }} />
    {reason && <Choices title="Kết quả liên hệ" options={contacts}
      labels={outcomes} value={outcome} choose={value => { setOutcome(value); setConfirmed(false); }} />}
    {reason && outcome && <Choices title="Kiểm tra tại điểm giao" options={Object.keys(sites) as SiteVerification[]}
      labels={sites} value={site} choose={value => { setSite(value); setConfirmed(false); }} />}
    {reason === 'RECIPIENT_RESCHEDULED' && <>
      <Text style={styles.note}>Giờ hẹn đề xuất tại Việt Nam (nếu có)</Text>
      <TextInput accessibilityLabel="Giờ hẹn đề xuất tại Việt Nam" style={styles.input} value={appointment}
        autoCorrect={false} autoComplete="off" placeholder="Ngày/tháng/năm giờ:phút"
        onChangeText={value => { setEditedAt(Date.now()); setAppointment(value); setConfirmed(false); }} />
    </>}
    {reason && outcome && site && <>
      <Text style={styles.note}>Ghi chú {reason === 'OTHER' ? '(bắt buộc)' : '(nếu có)'} · Không ghi thông tin cá nhân</Text>
      <TextInput accessibilityLabel="Ghi chú giao thất bại" style={styles.input} value={note}
        autoCorrect={false} autoComplete="off" placeholder="Tối đa 250 ký tự"
        onChangeText={value => { setNote(value); setConfirmed(false); }} />
    </>}
    {problem && <Text accessibilityRole="alert" accessibilityLiveRegion="polite" style={styles.error}>{problem}</Text>}
    {entry && !problem && <>
      <Pressable accessibilityRole="checkbox" accessibilityState={{ checked: confirmed }}
        accessibilityLabel={confirm}
        style={styles.row} onPress={() => setConfirmed(value => !value)}>
        <View style={[styles.box, confirmed && styles.chosen]}>
          {confirmed && <Text style={styles.tick}>✓</Text>}
        </View>
        <Text style={styles.label}>{confirm}.</Text>
      </Pressable>
      <Text style={styles.note}>Bạn vẫn giữ kiện cho đến khi có biên nhận bàn giao.</Text>
    </>}
    <Pressable accessibilityRole="button" accessibilityState={{ disabled: !ready }} disabled={!ready}
      style={[styles.next, !ready && styles.disabled]}
      onPress={() => { if (ready) review.onReview(review.reference, entry); }}>
      <Text style={styles.nextText}>Kiểm tra trước khi gửi</Text>
    </Pressable>
    <Pressable accessibilityRole="button" style={styles.cancel} onPress={onCancel}>
      <Text style={styles.cancelText}>Quay lại chi tiết kiện</Text>
    </Pressable>
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  form: { gap: 12 },
  input: { minHeight: minimumTouchSize, padding: 12, borderWidth: 1, borderColor: colors.fieldBorder,
    borderRadius: 8, color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16 },
  error: { color: '#8a1c17', fontFamily: 'BeVietnamPro', fontSize: 14, lineHeight: 21 },
  heading: { fontFamily: 'BeVietnamPro', fontSize: 17, fontWeight: '700', color: colors.ink },
  row: { flexDirection: 'row', gap: 12, alignItems: 'center', minHeight: minimumTouchSize,
    padding: 10, borderBottomWidth: 1, borderBottomColor: colors.border },
  selected: { backgroundColor: colors.canvas, borderBottomColor: colors.accent },
  circle: { width: 20, height: 20, borderRadius: 10, borderWidth: 2, borderColor: colors.action },
  box: { width: 20, height: 20, borderRadius: 4, borderWidth: 2, borderColor: colors.action,
    alignItems: 'center', justifyContent: 'center' },
  chosen: { backgroundColor: colors.accent },
  tick: { color: colors.action, fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 16 },
  label: { flex: 1, color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 15, lineHeight: 22 },
  note: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 14, lineHeight: 20 },
  next: { minHeight: minimumTouchSize, backgroundColor: colors.accent, justifyContent: 'center', padding: 12, borderRadius: 8 },
  nextText: { textAlign: 'center', color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 15, fontWeight: '700' },
  disabled: { backgroundColor: colors.border },
  cancel: { minHeight: minimumTouchSize, justifyContent: 'center' },
  cancelText: { textAlign: 'center', color: colors.action, fontFamily: 'BeVietnamPro', fontSize: 15, fontWeight: '600' },
});
