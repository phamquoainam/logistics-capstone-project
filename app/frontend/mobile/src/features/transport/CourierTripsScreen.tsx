import React, { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import type { CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierLinehaulHandoverService } from '../handover/courierLinehaulHandoverService';
import type { CourierIncidentService } from '../incidents/courierIncidentService';
import { CourierIncidentScreen } from '../incidents/CourierIncidentScreen';
import { CourierLinehaulTransportScreen } from './CourierLinehaulTransportScreen';

/** The report entry is outside every Transport list/detail/permission gate. */
export function CourierTripsScreen({ accountId, service, incidents, sites, canReadTrips = true }: {
  canReadTrips?: boolean;
  accountId: string; service: CourierLinehaulHandoverService; incidents?: CourierIncidentService; sites: CourierSite[];
}) {
  const [mode, setMode] = useState<'TRANSPORT' | 'INCIDENT' | null>(null);
  if (!canReadTrips) return incidents ? <CourierIncidentScreen service={incidents} sites={sites} /> : null;
  return <View style={styles.container}>
    {incidents ? <View style={styles.navigation}>
      <Pressable testID="transport-navigation" accessibilityRole="button" accessibilityState={{ selected: mode === 'TRANSPORT' }}
        style={styles.button} onPress={() => setMode('TRANSPORT')}><Text style={styles.action}>Vận chuyển</Text></Pressable>
      <Pressable testID="incident-navigation" accessibilityRole="button" accessibilityState={{ selected: mode === 'INCIDENT' }}
        style={styles.button} onPress={() => setMode('INCIDENT')}><Text style={styles.action}>Báo trễ và sự cố</Text></Pressable>
    </View> : null}
    {mode === 'INCIDENT' && incidents ? <CourierIncidentScreen service={incidents} sites={sites}/>
      : mode === 'TRANSPORT' || !incidents ? <CourierLinehaulTransportScreen accountId={accountId} service={service} incidents={incidents}/>
        : <Text style={styles.introduction}>Chọn vận chuyển hoặc báo trễ và sự cố cho chuyến được giao.</Text>}
  </View>;
}
const styles = StyleSheet.create({ container: { flex: 1 }, navigation: { flexDirection: 'row', flexWrap: 'wrap', paddingHorizontal: 16, gap: 16 },
  introduction: { padding: 16, color: '#5D6258', fontFamily: 'BeVietnamPro', fontSize: 14, lineHeight: 21 },
  button: { minHeight: 48, justifyContent: 'center', paddingVertical: 10 }, action: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: '#161616' } });
