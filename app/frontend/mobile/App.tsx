import { useCourierFocus } from './src/platform/useCourierFocus';
import { courierOrigin } from './src/platform/api/courierOrigin';
import { courierTheme } from './src/components/courierTheme';
import { StatusBar } from 'expo-status-bar';
import React, { useEffect, useMemo, useState } from 'react';
import { ActivityIndicator, Platform, StyleSheet, Text, View } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import {
  CourierAuthSessionManager,
  type CourierAuthSnapshot,
} from './src/features/auth/courierAuthSession';
import { LoginScreen } from './src/features/auth/LoginScreen';
import { CourierLinehaulHandoverService } from './src/features/handover/courierLinehaulHandoverService';
import { CourierShell } from './src/features/navigation/CourierShell';
import { CourierIncidentService } from './src/features/incidents/courierIncidentService';
import { ExpoCourierIncidentStore, type CourierIncidentStore } from './src/platform/secure-storage/courierIncidentStorage';
import { CourierDeliveryAssignmentService } from './src/features/delivery/courierDeliveryAssignmentService';
import { CourierPickupService } from './src/features/pickup/courierPickupService';
import { PickupScanQueue } from './src/features/pickup/pickupScanQueue';
import { pickupScanJournal } from './src/platform/secure-storage/pickupScanJournal';
import { courierCodJournal } from './src/platform/secure-storage/courierCodJournal';
import { deliveryReceiptJournal } from './src/platform/secure-storage/deliveryReceiptJournal';
import { CourierDeliveryCompletionService } from './src/features/delivery/courierDeliveryCompletionService';
import { ExpoCourierCompletionStore, type CourierCompletionStore } from './src/platform/secure-storage/courierCompletionStorage';
import { ExpoCourierPodUploadFiles, type CourierPodUploadFiles } from './src/platform/evidence/courierPodUploadFiles';
import { CourierDeliveryReleaseService } from './src/features/delivery/courierDeliveryReleaseService';
import { ExpoCourierDeliveryReleaseStore, type CourierDeliveryReleaseStore } from './src/platform/secure-storage/courierDeliveryReleaseStorage';
import {
  createCourierNativeApiClient,
  type CourierNativeApiClient,
} from './src/platform/api/courierNativeApi';
import {
  ExpoSecureTokenStore,
  type CourierRefreshTokenStore,
} from './src/platform/secure-storage/courierTokenStorage';
import {
  ExpoCourierLinehaulOperationStore,
  type CourierLinehaulOperationStore,
} from './src/platform/secure-storage/courierLinehaulOperationStorage';

export interface AppProps {
  api?: CourierNativeApiClient;
  tokenStore?: CourierRefreshTokenStore;
  linehaulOperationStore?: CourierLinehaulOperationStore;
  deliveryReleaseStore?: CourierDeliveryReleaseStore;
  deliveryCompletionStore?: CourierCompletionStore;
  incidentStore?: CourierIncidentStore;
  incidentHandlingV2?: boolean;
  pickupEnabled?: boolean;
  podUploadFiles?: CourierPodUploadFiles;
  baseUrl?: string;
}

const DEFAULT_BASE_URL =
  process.env.EXPO_PUBLIC_API_BASE_URL ?? 'https://localhost:5443';

export default function App(props: AppProps) {
  const origin=courierOrigin(props.baseUrl ?? DEFAULT_BASE_URL);
  if(props.api?.origin !== undefined && props.api.origin !== origin) throw new Error('COURIER_ENDPOINT_MISMATCH');
  return <CourierApplication key={origin} {...props} baseUrl={origin} />;
}

function CourierApplication({
  api,
  tokenStore,
  linehaulOperationStore,
  deliveryReleaseStore,
  deliveryCompletionStore,
  incidentStore,
  incidentHandlingV2,
  pickupEnabled,
  podUploadFiles,
  baseUrl,
}: AppProps) {
  const resolvedApi = useMemo(
    () => api ?? createCourierNativeApiClient({
      baseUrl: baseUrl ?? DEFAULT_BASE_URL,
      collectionRouting: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_COLLECTION_MODE === '1',
      remittanceSelection: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_REMITTANCE_SELECTION === '1',
      remittanceHistory: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_REMITTANCE_SUBMISSION === '1',
      remittanceSubmission: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_REMITTANCE_SUBMISSION === '1',
      handbackRouting: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_HANDBACK === '1',
      failureRouting: __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_FAILURE === '1',
      handoverRoutingV2: process.env.EXPO_PUBLIC_COURIER_HANDOVER_ROUTING_V2 === '1',
      transportRoutingV2: process.env.EXPO_PUBLIC_COURIER_TRANSPORT_ROUTING_V2 === '1',
    }),
    [api, baseUrl],
  );
  const resolvedTokenStore = useMemo(
    () => tokenStore ?? new ExpoSecureTokenStore(courierOrigin(baseUrl ?? DEFAULT_BASE_URL)),
    [tokenStore, baseUrl],
  );
  const resolvedLinehaulOperationStore = useMemo(
    () => linehaulOperationStore ?? new ExpoCourierLinehaulOperationStore(),
    [linehaulOperationStore],
  );
  const sessionManager = useMemo(
    () =>
      new CourierAuthSessionManager({
        api: resolvedApi,
        tokenStore: resolvedTokenStore,
      }),
    [resolvedApi, resolvedTokenStore],
  );
  const linehaulHandoverService = useMemo(
    () =>
      new CourierLinehaulHandoverService({
        api: resolvedApi,
        sessionManager,
        operationStore: resolvedLinehaulOperationStore,
      }),
    [resolvedApi, resolvedLinehaulOperationStore, sessionManager],
  );

  const deliveryAssignments = useMemo(
    () => new CourierDeliveryAssignmentService(resolvedApi, sessionManager,
      __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_COD_RECEIPTS === '1'
        ? courierCodJournal : undefined,
      __DEV__ && Platform.OS === 'android' ? deliveryReceiptJournal : undefined), [resolvedApi, sessionManager],
  );
  useEffect(() => () => deliveryAssignments.dispose(), [deliveryAssignments]);
  const showPickup = pickupEnabled ?? process.env.EXPO_PUBLIC_COURIER_PICKUP_READ === '1';
  const showTeam = __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_PICKUP_TEAM_READ === '1';
  const pickup = useMemo(() => showPickup || showTeam ? new CourierPickupService(resolvedApi, sessionManager,
    showPickup && process.env.EXPO_PUBLIC_COURIER_PICKUP_COMMAND === '1',
    showPickup && __DEV__ && Platform.OS === 'android' && process.env.EXPO_PUBLIC_COURIER_PICKUP_OFFLINE === '1'
      ? new PickupScanQueue(pickupScanJournal) : undefined,
    showPickup && process.env.EXPO_PUBLIC_COURIER_PICKUP_HANDOVER === '1', showTeam, showPickup) : undefined,
    [showPickup, showTeam, resolvedApi, sessionManager]);
  useEffect(() => () => pickup?.dispose(), [pickup]);
  const resolvedReleaseStore = useMemo(() => deliveryReleaseStore ?? new ExpoCourierDeliveryReleaseStore(), [deliveryReleaseStore]);
  const deliveryRelease = useMemo(() => new CourierDeliveryReleaseService(resolvedApi, sessionManager, resolvedReleaseStore, baseUrl ?? DEFAULT_BASE_URL), [resolvedApi, sessionManager, resolvedReleaseStore, baseUrl]);
  useEffect(() => () => deliveryRelease.dispose(), [deliveryRelease]);
  const completionStore = useMemo(() => deliveryCompletionStore ?? new ExpoCourierCompletionStore(), [deliveryCompletionStore]);
  const uploadFiles = useMemo(() => podUploadFiles ?? new ExpoCourierPodUploadFiles(), [podUploadFiles]);
  const deliveryCompletion = useMemo(() => new CourierDeliveryCompletionService(resolvedApi, sessionManager, { store: completionStore, files: uploadFiles, origin: baseUrl ?? DEFAULT_BASE_URL }), [resolvedApi, sessionManager, completionStore, uploadFiles, baseUrl]);
  useEffect(() => () => deliveryCompletion.dispose(), [deliveryCompletion]);
  const resolvedIncidentStore = useMemo(() => incidentStore ?? new ExpoCourierIncidentStore(), [incidentStore]);
  // Explicit opt-in only; this client flag conveys no policy or server authority.
  const handlingV2 = incidentHandlingV2 ?? process.env.EXPO_PUBLIC_COURIER_INCIDENT_HANDLING_V2 === '1';
  const incidents = useMemo(() => new CourierIncidentService(resolvedApi, sessionManager, resolvedIncidentStore, baseUrl ?? DEFAULT_BASE_URL, undefined, handlingV2), [resolvedApi, sessionManager, resolvedIncidentStore, baseUrl, handlingV2]);
  useEffect(() => () => incidents.dispose(), [incidents]);


  // Android can keep AppState active while a new shell mounts behind the notification shade.
  const appFocused = useCourierFocus();
  const [snapshot, setSnapshot] = useState<CourierAuthSnapshot>(() =>
    sessionManager.getSnapshot(),
  );

  useEffect(() => {
    const unsubscribe = sessionManager.subscribe(setSnapshot);
    void sessionManager.restoreSession();
    return () => { unsubscribe(); sessionManager.dispose(); };
  }, [sessionManager]);

  return (
    <SafeAreaProvider style={styles.container}>
      <StatusBar style="dark" />
      {snapshot.status === 'RESTORING' || snapshot.status === 'SIGNING_OUT' ? (
        <View style={styles.restoringContainer}>
          <ActivityIndicator size="large" color={courierTheme.colors.action} />
          <Text style={styles.restoringText} accessibilityLiveRegion="polite">
            {snapshot.status === 'SIGNING_OUT' ? 'Đang đăng xuất…' : 'Đang khôi phục phiên Courier...'}
          </Text>
        </View>
      ) : snapshot.status === 'AUTHENTICATED' ? (
        <CourierShell
          key={JSON.stringify([baseUrl, snapshot.accountId, snapshot.sites.map(s => [s.id, s.permissions]).sort()])}
          appFocused={appFocused}
          sessionManager={sessionManager}
          snapshot={snapshot}
          linehaulHandoverService={linehaulHandoverService}
          deliveryAssignments={deliveryAssignments}
          pickup={pickup}
          deliveryRelease={deliveryRelease}
          deliveryCompletion={deliveryCompletion}
          incidents={incidents}
        />
      ) : (
        <LoginScreen
          sessionManager={sessionManager}
          api={resolvedApi}
          notice={snapshot.notice}
        />
      )}
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: courierTheme.colors.canvas,
  },
  restoringContainer: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 12,
  },
  restoringText: {
    fontFamily: 'BeVietnamPro', fontSize: 14,
    color: courierTheme.colors.ink,
  },
});
