import React, { useState } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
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
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [infoMessage, setInfoMessage] = useState<string | null>(null);
  const primaryLabel = {
    LOGIN: 'Đăng nhập',
    ACTIVATE: 'Kích hoạt',
    RECOVERY_REQUEST: 'Gửi mã khôi phục',
    RECOVERY_CONFIRM: 'Đặt lại mật khẩu',
  }[mode];

  function switchMode(nextMode: AuthMode) {
    setMode(nextMode);
    setPassword('');
    setProofToken('');
    setErrorMessage(null);
    setInfoMessage(null);
  }

  async function handleLogin() {
    if (pending) return;
    const normalizedEmail = email.trim();
    if (!normalizedEmail || password.length === 0) {
      setErrorMessage('Vui lòng nhập đầy đủ email và mật khẩu.');
      return;
    }

    setPending(true);
    setErrorMessage(null);
    setInfoMessage(null);
    try {
      // Never trim password per contract.
      await sessionManager.login(normalizedEmail, password);
    } catch (error) {
      // Keep email, clear password on authentication failure.
      setPassword('');
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      setPending(false);
    }
  }

  async function handleActivate() {
    if (pending) return;
    if (!proofToken.trim() || password.length === 0) {
      setErrorMessage('Vui lòng nhập mã kích hoạt và mật khẩu mới.');
      return;
    }

    setPending(true);
    setErrorMessage(null);
    setInfoMessage(null);
    try {
      await api.activate({ token: proofToken.trim(), password });
      setPassword('');
      setProofToken('');
      setMode('LOGIN');
      setInfoMessage('Kích hoạt tài khoản thành công. Vui lòng đăng nhập.');
    } catch (error) {
      setPassword('');
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      setPending(false);
    }
  }

  async function handleRequestRecovery() {
    if (pending) return;
    const normalizedEmail = email.trim();
    if (!normalizedEmail) {
      setErrorMessage('Vui lòng nhập email tài khoản Courier.');
      return;
    }

    setPending(true);
    setErrorMessage(null);
    setInfoMessage(null);
    try {
      await api.requestRecovery({ email: normalizedEmail });
      setMode('RECOVERY_CONFIRM');
      setInfoMessage('Nếu email hợp lệ, mã khôi phục có hiệu lực 15 phút đã được gửi.');
    } catch (error) {
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      setPending(false);
    }
  }

  async function handleConfirmRecovery() {
    if (pending) return;
    if (!proofToken.trim() || password.length === 0) {
      setErrorMessage('Vui lòng nhập mã khôi phục và mật khẩu mới.');
      return;
    }

    setPending(true);
    setErrorMessage(null);
    setInfoMessage(null);
    try {
      await api.confirmRecovery({ token: proofToken.trim(), password });
      setPassword('');
      setProofToken('');
      setMode('LOGIN');
      setInfoMessage('Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại.');
    } catch (error) {
      setPassword('');
      setErrorMessage(formatCourierAuthError(error));
    } finally {
      setPending(false);
    }
  }

  return (
    <KeyboardAvoidingView
      style={styles.flex}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        keyboardShouldPersistTaps="handled"
      >
        <View style={styles.card}>
          <Text style={styles.brandTitle}>ArgoPost Courier</Text>
          <Text style={styles.subtitle}>
            {mode === 'LOGIN' && 'Đăng nhập tài khoản nhân viên giao nhận'}
            {mode === 'ACTIVATE' && 'Kích hoạt tài khoản Courier'}
            {mode === 'RECOVERY_REQUEST' && 'Khôi phục mật khẩu Courier'}
            {mode === 'RECOVERY_CONFIRM' && 'Xác nhận đặt lại mật khẩu'}
          </Text>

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
                testID="courier-password-input"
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
            onPress={() => {
              if (mode === 'LOGIN') void handleLogin();
              else if (mode === 'ACTIVATE') void handleActivate();
              else if (mode === 'RECOVERY_REQUEST') void handleRequestRecovery();
              else void handleConfirmRecovery();
            }}
            accessibilityRole="button"
            accessibilityLabel={primaryLabel}
            accessibilityState={{ disabled: pending, busy: pending }}
          >
            {pending ? (
              <ActivityIndicator color="#ffffff" />
            ) : (
              <Text style={styles.primaryButtonText}>{primaryLabel}</Text>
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
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
    backgroundColor: courierTheme.colors.canvas,
  },
  scrollContent: {
    flexGrow: 1,
    justifyContent: 'center',
    padding: 20,
  },
  card: {
    backgroundColor: courierTheme.colors.surface,
    borderRadius: 10,
    padding: 20,
    borderWidth: 1,
    borderColor: courierTheme.colors.border,
    borderTopWidth: 4,
    borderTopColor: courierTheme.colors.brandOrange,
  },
  brandTitle: {
    fontSize: 22,
    fontWeight: '700',
    color: courierTheme.colors.ink,
    marginBottom: 4,
  },
  subtitle: {
    fontSize: 14,
    color: courierTheme.colors.muted,
    marginBottom: 16,
  },
  fieldGroup: {
    marginBottom: 14,
  },
  label: {
    fontSize: 13,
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
    fontSize: 15,
    color: courierTheme.colors.ink,
    backgroundColor: courierTheme.colors.surface,
  },
  primaryButton: {
    backgroundColor: courierTheme.colors.action,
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
    color: courierTheme.colors.surface,
    fontSize: 15,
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
    fontSize: 14,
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
    fontSize: 13,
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
    fontSize: 13,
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
    fontSize: 13,
  },
});
