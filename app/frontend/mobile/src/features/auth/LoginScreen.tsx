import React, { useState } from 'react';
import { CourierIcon, Wordmark } from '../../components/CourierVisuals';
import { SafeAreaView } from 'react-native-safe-area-context';
import {
  ActivityIndicator,
  Keyboard,
  KeyboardAvoidingView,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

import type { CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from './courierAuthSession';
import { formatCourierAuthError } from './courierErrorMessages';
import { courierTheme } from '../../components/courierTheme';

type AuthMode = 'LOGIN' | 'ACTIVATE' | 'RECOVERY_REQUEST' | 'RECOVERY_CONFIRM';

interface LoginScreenProps {
  sessionManager: CourierAuthSessionManager;
  api: CourierNativeApiClient;
  notice: string | null;
}

export function LoginScreen({ sessionManager, api, notice }: LoginScreenProps) {
  const [mode, setMode] = useState<AuthMode>('LOGIN');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [proofToken, setProofToken] = useState('');
  const [pending, setPending] = useState(false);
  const submitting = React.useRef(false);
  const passwordField = React.useRef<TextInput>(null);
  const [typing, setTyping] = useState(false);
  React.useEffect(() => {
    const show = Keyboard.addListener('keyboardDidShow', () => setTyping(true));
    const hide = Keyboard.addListener('keyboardDidHide', () => setTyping(false));
    return () => { show.remove(); hide.remove(); };
  }, []);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [infoMessage, setInfoMessage] = useState<string | null>(null);
  const primaryLabel = {
    LOGIN: 'Đăng nhập',
    ACTIVATE: 'Kích hoạt',
    RECOVERY_REQUEST: 'Gửi mã khôi phục',
    RECOVERY_CONFIRM: 'Đặt lại mật khẩu',
  }[mode];

  function switchMode(nextMode: AuthMode) {
    if (submitting.current || pending) return;
    Keyboard.dismiss();
    setMode(nextMode);
    setPassword('');
    setProofToken('');
    setErrorMessage(null);
    setInfoMessage(null);
  }

  async function handleSubmit() {
    // Android can deliver a second press before React disables the form.
    if (submitting.current || pending) return;
    Keyboard.dismiss();
    const normalizedEmail = email.trim();
    const token = proofToken.trim();
    if (mode === 'LOGIN' && (!normalizedEmail || !password)) {
      setErrorMessage('Vui lòng nhập đầy đủ email và mật khẩu.');
      return;
    }
    if (mode === 'RECOVERY_REQUEST' && !normalizedEmail) {
      setErrorMessage('Vui lòng nhập email.');
      return;
    }
    if ((mode === 'ACTIVATE' || mode === 'RECOVERY_CONFIRM') && (!token || !password)) {
      setErrorMessage(mode === 'ACTIVATE'
        ? 'Vui lòng nhập mã kích hoạt và mật khẩu mới.'
        : 'Vui lòng nhập mã khôi phục và mật khẩu mới.');
      return;
    }

    submitting.current = true;
    setPending(true);
    setErrorMessage(null);
    setInfoMessage(null);
    try {
      if (mode === 'LOGIN') {
        // Never trim password per contract.
        await sessionManager.login(normalizedEmail, password);
      } else if (mode === 'RECOVERY_REQUEST') {
        await api.requestRecovery({ email: normalizedEmail });
        setMode('RECOVERY_CONFIRM');
        setInfoMessage('Nếu email hợp lệ, mã khôi phục có hiệu lực 15 phút đã được gửi.');
      } else {
        if (mode === 'ACTIVATE') await api.activate({ token, password });
        else await api.confirmRecovery({ token, password });
        setPassword('');
        setProofToken('');
        setMode('LOGIN');
        setInfoMessage(mode === 'ACTIVATE'
          ? 'Kích hoạt tài khoản thành công. Vui lòng đăng nhập.'
          : 'Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại.');
      }
    } catch (error) {
      setPassword('');
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      submitting.current = false;
      setPending(false);
    }
  }

  return (
    <SafeAreaView style={styles.flex}>
    <KeyboardAvoidingView
      style={styles.flex}
      behavior="padding"
    >
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        keyboardShouldPersistTaps="handled"
      >
        <View style={typing && styles.collapsed}>
          <View style={styles.header}>
            <Text style={styles.product}>ArgoPost Courier</Text>
            <Text accessibilityRole="header" style={styles.brandTitle}>{primaryLabel}</Text>
            <Text style={styles.subtitle}>
              {mode === 'LOGIN' && 'Ứng dụng dành cho nhân viên giao nhận'}
              {mode === 'ACTIVATE' && 'Kích hoạt tài khoản Courier'}
              {mode === 'RECOVERY_REQUEST' && 'Khôi phục mật khẩu Courier'}
              {mode === 'RECOVERY_CONFIRM' && 'Xác nhận đặt lại mật khẩu'}
            </Text>
          </View>
          <View style={styles.wordmark}><Wordmark large /></View>
        </View>
        <View style={styles.card}>
          {notice ? (
            <View style={styles.noticeBox} accessibilityRole="alert">
              <Text style={styles.noticeText}>{notice}</Text>
            </View>
          ) : null}

          {infoMessage ? (
            <View style={styles.infoBox}>
              <Text style={styles.infoText}>{infoMessage}</Text>
            </View>
          ) : null}

          {errorMessage ? (
            <View style={styles.errorBox} accessibilityRole="alert">
              <Text style={styles.errorText}>{errorMessage}</Text>
            </View>
          ) : null}

          {(mode === 'LOGIN' || mode === 'RECOVERY_REQUEST') && (
            <View style={styles.fieldGroup}>
              <Text style={styles.label}>Email</Text>
              <TextInput
                testID="courier-email-input"
                style={styles.input}
                value={email}
                onChangeText={setEmail}
                placeholder="courier@example.com"
                autoCapitalize="none"
                autoCorrect={false}
                keyboardType="email-address"
                returnKeyType={mode === 'LOGIN' ? 'next' : 'done'}
                submitBehavior={mode === 'LOGIN' ? 'submit' : 'blurAndSubmit'}
                onSubmitEditing={() => mode === 'LOGIN' ? passwordField.current?.focus() : Keyboard.dismiss()}
                editable={!pending}
                accessibilityLabel="Email"
              />
            </View>
          )}

          {(mode === 'ACTIVATE' || mode === 'RECOVERY_CONFIRM') && (
            <View style={styles.fieldGroup}>
              <Text style={styles.label}>Mã xác thực (v1...)</Text>
              <TextInput
                testID="courier-proof-input"
                returnKeyType="next"
                submitBehavior="submit"
                onSubmitEditing={() => passwordField.current?.focus()}
                style={styles.input}
                value={proofToken}
                onChangeText={setProofToken}
                placeholder="v1.<id>.<verifier>"
                autoCapitalize="none"
                autoCorrect={false}
                editable={!pending}
                accessibilityLabel="Mã xác thực"
              />
            </View>
          )}

          {mode !== 'RECOVERY_REQUEST' && (
            <View style={styles.fieldGroup}>
              <Text style={styles.label}>
                {mode === 'LOGIN' ? 'Mật khẩu' : 'Mật khẩu mới (tối thiểu 15 ký tự)'}
              </Text>
              <TextInput
                ref={passwordField}
                testID="courier-password-input"
                returnKeyType="done"
                style={styles.input}
                value={password}
                onChangeText={setPassword}
                placeholder="Nhập mật khẩu"
                secureTextEntry
                autoCapitalize="none"
                autoCorrect={false}
                editable={!pending}
                accessibilityLabel="Mật khẩu"
              />
            </View>
          )}

          <Pressable
            testID="courier-primary-submit"
            style={[styles.primaryButton, pending && styles.buttonDisabled]}
            disabled={pending}
            onPress={() => void handleSubmit()}
            accessibilityRole="button"
            accessibilityLabel={primaryLabel}
            accessibilityState={{ disabled: pending, busy: pending }}
          >
            {pending ? (
              <ActivityIndicator color={courierTheme.colors.ink} />
            ) : (
              <><Text style={styles.primaryButtonText}>{primaryLabel}</Text><CourierIcon name="next" /></>
            )}
          </Pressable>

          <View style={styles.secondaryActions}>
            {mode === 'LOGIN' ? (
              <>
                <Pressable
                  testID="courier-open-recovery"
                  style={({ pressed }) => [styles.secondaryAction, pressed && styles.secondaryActionPressed]}
                  accessibilityRole="button"
                  accessibilityState={{ disabled: pending }}
                  disabled={pending}
                  onPress={() => switchMode('RECOVERY_REQUEST')}
                >
                  <Text style={styles.linkText}>Khôi phục mật khẩu</Text>
                </Pressable>
                <Pressable
                  testID="courier-open-activate"
                  style={({ pressed }) => [styles.secondaryAction, pressed && styles.secondaryActionPressed]}
                  accessibilityRole="button"
                  accessibilityState={{ disabled: pending }}
                  disabled={pending}
                  onPress={() => switchMode('ACTIVATE')}
                >
                  <Text style={styles.linkText}>Kích hoạt tài khoản</Text>
                </Pressable>
              </>
            ) : (
              <Pressable
                testID="courier-back-login"
                style={({ pressed }) => [styles.secondaryAction, pressed && styles.secondaryActionPressed]}
                accessibilityRole="button"
                accessibilityState={{ disabled: pending }}
                disabled={pending}
                onPress={() => switchMode('LOGIN')}
              >
                <Text style={styles.linkText}>Quay lại đăng nhập</Text>
              </Pressable>
            )}
          </View>
        </View>
      </ScrollView>
    </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
    backgroundColor: courierTheme.colors.canvas,
  },
  scrollContent: {
    flexGrow: 1,
    padding: 16,
    maxWidth: 540,
    alignSelf: 'center',
    width: '100%',
  },
  collapsed: { display: 'none' },
  product: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: courierTheme.colors.ink, marginBottom: 12 },
  header: { paddingTop: 8, gap: 4 },
  wordmark: { paddingVertical: 26, alignItems: 'center', justifyContent: 'center', flexGrow: 1, maxHeight: 172 },
  card: {
    backgroundColor: courierTheme.colors.surface,
    borderRadius: 16,
    padding: 16,
    borderWidth: 1,
    borderColor: courierTheme.colors.border,
  },
  brandTitle: {
    fontFamily: 'BeVietnamPro', fontSize: 26,
    fontWeight: '700',
    color: courierTheme.colors.ink,
    marginBottom: 4,
  },
  subtitle: {
    fontFamily: 'BeVietnamPro', fontSize: 14,
    color: courierTheme.colors.muted,
    marginBottom: 16,
  },
  fieldGroup: {
    marginBottom: 16,
  },
  label: {
    fontFamily: 'BeVietnamPro', fontSize: 13,
    fontWeight: '600',
    color: courierTheme.colors.ink,
    marginBottom: 6,
  },
  input: {
    borderWidth: 1,
    borderColor: courierTheme.colors.fieldBorder,
    minHeight: courierTheme.minimumTouchSize,
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontFamily: 'BeVietnamPro', fontSize: 15,
    color: courierTheme.colors.ink,
    backgroundColor: courierTheme.colors.surface,
  },
  primaryButton: {
    flexDirection: 'row', gap: 6,
    backgroundColor: courierTheme.colors.accent,
    minHeight: courierTheme.minimumTouchSize,
    borderRadius: 6,
    paddingVertical: 13,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  buttonDisabled: {
    opacity: 0.65,
  },
  primaryButtonText: {
    flexShrink: 1,
    color: courierTheme.colors.ink,
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '600',
  },
  secondaryActions: {
    marginTop: 8,
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'space-between',
    columnGap: 12,
    rowGap: 4,
  },
  secondaryAction: {
    minHeight: courierTheme.minimumTouchSize,
    minWidth: courierTheme.minimumTouchSize,
    justifyContent: 'center',
    paddingVertical: 12,
    borderRadius: 6,
    flexShrink: 1,
  },
  secondaryActionPressed: {
    backgroundColor: courierTheme.colors.canvas,
  },
  linkText: {
    color: courierTheme.colors.action,
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '600',
  },
  errorBox: {
    backgroundColor: '#fdecea',
    borderColor: '#f5c2c0',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
    marginBottom: 14,
  },
  errorText: {
    color: '#8a1c17',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  noticeBox: {
    backgroundColor: '#fff8e1',
    borderColor: '#ffe082',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
    marginBottom: 14,
  },
  noticeText: {
    color: '#6d4c00',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  infoBox: {
    backgroundColor: '#e8f4fd',
    borderColor: '#b6dcf9',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
    marginBottom: 14,
  },
  infoText: {
    color: '#0b4f8a',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
});
