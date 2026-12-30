import React from 'react';
import { Image, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from './courierTheme';

const icons = {
  menu: require('../../assets/icons/menu.png'),
  list: require('../../assets/icons/list.png'),
  scan: require('../../assets/icons/scan.png'),
  money: require('../../assets/icons/money.png'),
  user: require('../../assets/icons/user.png'),
  truck: require('../../assets/icons/truck.png'),
  box: require('../../assets/icons/box.png'),
  refresh: require('../../assets/icons/refresh.png'),
  clock: require('../../assets/icons/clock.png'),
  users: require('../../assets/icons/users.png'),
  next: require('../../assets/icons/next.png'),
};
export type CourierIconName = keyof typeof icons;

export function CourierIcon({ name, muted = false }: { name: CourierIconName; muted?: boolean }) {
  return <Image accessible={false} source={icons[name]} style={[styles.icon, muted && styles.muted]} />;
}

export function Wordmark({ large = false }: { large?: boolean }) {
  return <View style={styles.brand}>
    <Image accessible={false} resizeMode="contain" source={require('../../assets/mark.png')}
      style={large ? styles.largeMark : styles.mark} />
    <Text style={[styles.brandName, large && styles.largeName]}>ArgoPost</Text>
  </View>;
}

export function LoadProgress({ done, total }: { done: number; total: number }) {
  return <View accessibilityRole="progressbar" accessibilityValue={{ min: 0, now: done, max: total }} style={styles.track}>
    <View style={[styles.fill, { width: total ? `${Math.min(100, done * 100 / total)}%` : '0%' }]} />
  </View>;
}

const { colors } = courierTheme;
const styles = StyleSheet.create({
  brand: { flexDirection: 'row', alignItems: 'center', gap: 4 },
  brandName: { fontFamily: 'BeVietnamPro', fontWeight: '700', fontSize: 20, color: colors.ink, letterSpacing: -0.8 },
  largeName: { fontSize: 32, letterSpacing: -1.2 },
  mark: { width: 36, height: 24 },
  largeMark: { width: 52, height: 40 },
  icon: { width: 20, height: 20, tintColor: colors.ink },
  muted: { tintColor: colors.muted },
  track: { backgroundColor: '#E8EBE3', height: 8, borderRadius: 4, overflow: 'hidden', marginVertical: 8 },
  fill: { backgroundColor: colors.track, height: 8 },
});
