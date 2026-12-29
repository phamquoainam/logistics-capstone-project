import App from '../App';
import * as Crypto from 'expo-crypto';
import { ExpoSecureTokenStore } from '../src/platform/secure-storage/courierTokenStorage';
import { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import { CourierApiError, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { ExpoCourierCompletionStore, validPendingCompletion, type PendingCourierCompletion } from '../src/platform/secure-storage/courierCompletionStorage';
import type { CourierPodUploadFiles } from '../src/platform/evidence/courierPodUploadFiles';
import type { CapturedPodPhoto, CourierPodPhotoCapture, PodPhotoMetadata } from '../src/features/delivery/courierPodPhoto';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import type { CourierDeliveryLoad } from '../src/features/delivery/courierDeliveryAssignments';
import * as SecureStore from 'expo-secure-store';
import React from 'react';
import { AppState } from 'react-native';
import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import { CourierDeliveryCompletionPanel, CourierDeliveryCompletionRecovery } from '../src/features/delivery/CourierDeliveryCompletionPanel';
import { CourierDeliveryAssignmentsPanel } from '../src/features/delivery/CourierDeliveryAssignmentsPanel';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';

jest.mock('expo-camera',()=>{const native=jest.requireActual('react-native') as typeof import('react-native');return{CameraView:native.View,useCameraPermissions:()=>[{granted:mockCameraAllowed},async()=>({granted:mockCameraAllowed})]};});

let mockCameraAllowed = false;
const initialAppState = AppState.currentState;
afterEach(() => { AppState.currentState = initialAppState; });
const mockSecure = new Map<string,string>();
jest.mock('expo-secure-store',()=>({isAvailableAsync:jest.fn(async()=>true),getItemAsync:jest.fn(async(key:string)=>mockSecure.get(key)??null),setItemAsync:jest.fn(async(key:string,value:string)=>{mockSecure.set(key,value);}),deleteItemAsync:jest.fn(async(key:string)=>{mockSecure.delete(key);}),WHEN_UNLOCKED_THIS_DEVICE_ONLY:'DEVICE_ONLY'}));
const ACCOUNT='11111111-1111-4111-8111-111111111111',SITE='22222222-2222-4222-8222-222222222222',ASSIGNMENT='33333333-3333-4333-8333-333333333333',PARCEL='44444444-4444-4444-8444-444444444444',SHIPMENT='55555555-5555-4555-8555-555555555555',POD='66666666-6666-4666-8666-666666666666',OP='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const reference={assignmentId:ASSIGNMENT,assignmentVersion:3,parcelId:PARCEL,shipmentId:SHIPMENT},binding={parcelId:PARCEL,shipmentId:SHIPMENT};
const content:PodPhotoMetadata={mime:'image/png',bytes:8,sha256:'a'.repeat(64)};
function fixture(){
 let snapshot:CourierAuthSnapshot={status:'AUTHENTICATED',accountId:ACCOUNT,subject:{accountId:ACCOUNT,displayName:'Fixture Courier',securityVersion:1},sites:[{id:SITE,code:'DEST',name:'Destination',type:'STATION',version:1}],notice:null};
 const listeners=new Set<(value:CourierAuthSnapshot)=>void>();const events:string[]=[],bytes=new Uint8Array([137,80,78,71,13,10,26,10]);const fileIds=new Set<string>();let accepted=false,delivered=false,counter=0;
 const session={getSnapshot:()=>snapshot,subscribe:(fn:(value:CourierAuthSnapshot)=>void)=>{listeners.add(fn);return()=>{listeners.delete(fn);};},runAuthenticated:<T,>(fn:(token:string)=>Promise<T>)=>fn('native')};
 const store=new ExpoCourierCompletionStore();
 const files={save:jest.fn(async(id:string)=>{events.push('SAVE');fileIds.add(id);}),withBytes:jest.fn(async<T,>(_id:string,_meta:PodPhotoMetadata,scope:{requireCurrent():void},work:(value:Uint8Array)=>Promise<T>)=>{if(!fileIds.has(_id))throw new Error('POD_LOCAL_FILE_UNAVAILABLE');scope.requireCurrent();const copy=new Uint8Array(bytes);try{return await work(copy);}finally{copy.fill(0);}}),remove:jest.fn((id:string)=>{events.push('REMOVE');fileIds.delete(id);}),cleanupExcept:jest.fn()};
 const receipt=(targetId:string,committedVersion:number,replayed=false)=>({operationId:OP,targetId,committedVersion,replayed,recordedAt:'2026-12-06T12:00:00Z'});
 const detail=()=>({...reference,completionVersion:delivered?2:1,state:delivered?'DELIVERED':'NONE',acceptedPodId:accepted?POD:null,deliveredAt:delivered?'2026-12-06T12:01:00Z':null});
 const api={getCourierDeliveryCompletion:jest.fn(async()=>detail()),reserveCourierPod:jest.fn(async()=>{expect((await store.getPending())?.kind).toBe('RESERVE');events.push('RESERVE');return{podId:POD,expiresAt:'2026-12-06T12:05:00Z',receipt:receipt(POD,1)};}),uploadCourierPod:jest.fn(async()=>{expect((await store.getPending())?.kind).toBe('UPLOAD');events.push('UPLOAD');accepted=true;return{podId:POD,completionVersion:1,acceptedAt:'2026-12-06T12:00:00Z',receipt:receipt(POD,1)};}),completeCourierDelivery:jest.fn(async()=>{expect((await store.getPending())?.kind).toBe('COMPLETE');events.push('COMPLETE');delivered=true;return{detail:detail(),receipt:receipt(PARCEL,2)};})};
 const options={store,files:files as CourierPodUploadFiles,origin:'https://localhost:5743',key:()=>`${String(++counter).padStart(8,'0')}-7777-4777-8777-777777777777`};
 const build=()=>new CourierDeliveryCompletionService(api as unknown as CourierNativeApiClient,session,options);
 const load:CourierDeliveryLoad={assignment:{id:ASSIGNMENT,siteId:SITE,courierId:ACCOUNT,version:3,state:'ASSIGNED',items:[{binding,custodyVersion:5}],createdAt:'2026-12-06T00:00:00Z',updatedAt:'2026-12-06T00:00:00Z'},labels:[{...binding,barcode:'AP-P-'+PARCEL.replace(/-/g,'')}]};
 const photo={metadata:()=>content} as CapturedPodPhoto;
 return{api,store,files,fileIds,events,load,photo,build,service:build(),detail,receipt,options,set:(value:CourierAuthSnapshot)=>{snapshot=value;listeners.forEach(fn=>fn(value));},snapshot:()=>snapshot,accept:()=>{accepted=true;},delivered:()=>{accepted=true;delivered=true;}};
}
beforeEach(()=>{mockCameraAllowed=false;mockSecure.clear();jest.clearAllMocks();});
it('invalidates an open camera on permission loss even if that same station returns before capture', async () => {
  const f = fixture();
  const allowed = { ...f.snapshot().sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM'] };
  const revoked = { ...allowed, permissions: ['DELIVERY_ASSIGNMENT_READ'] };
  const other = { ...allowed, id: OP };
  f.set({ ...f.snapshot(), sites: [allowed, other] });
  const camera = f.service.captureScope(f.load, binding);
  f.set({ ...f.snapshot(), sites: [revoked, other] });
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toMatchObject({ status: 403 });
  expect(await f.store.getPending()).toBeNull();
  expect(f.events).toEqual([]);
  f.set({ ...f.snapshot(), sites: [allowed, other] });
  expect(() => camera.requireCurrent()).toThrow();
  f.service.dispose();
});

it('requires the original live assignment and its own station permission before retrying a saved POD', async () => {
  const f = fixture();
  f.api.reserveCourierPod.mockRejectedValueOnce(new Error('lost'));
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('lost');
  const pending = (await f.store.getPending())!;
  f.service.dispose();
  const station = { ...f.snapshot().sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ'] };
  const allowed = { ...station, permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM'] };
  f.set({ ...f.snapshot(), sites: [station, { ...allowed, id: OP }] });
  const read = jest.fn(async () => f.load);
  Object.assign(f.api, { getCourierDeliveryLoad: read });
  const next = f.build();
  await expect(next.retry(pending)).rejects.toMatchObject({ status: 403 });
  f.set({ ...f.snapshot(), sites: [] });
  await expect(next.retry(pending)).rejects.toMatchObject({ status: 403 });
  f.set({ ...f.snapshot(), sites: [allowed] });
  read.mockResolvedValueOnce(reassign(f.load));
  await expect(next.retry(pending)).rejects.toMatchObject({ status: 403 });
  expect(await f.store.getPending()).toEqual(pending);
  expect(f.api.reserveCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).not.toHaveBeenCalled();
  await next.retry(pending);
  expect(read).toHaveBeenLastCalledWith('native', ASSIGNMENT);
  expect(f.api.reserveCourierPod.mock.calls[1]).toEqual(f.api.reserveCourierPod.mock.calls[0]);
  expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);
  expect(await f.store.getPending()).toBeNull();
  next.dispose();
});

const successor = { ...reference, assignmentId: '99999999-9999-4999-8999-999999999999', assignmentVersion: 1 };
function reassign(load: CourierDeliveryLoad): CourierDeliveryLoad {
  return { ...load, assignment: { ...load.assignment, id: successor.assignmentId, version: successor.assignmentVersion } };
}
it('rejects an old assignment embedded in a same-parcel binding before staging a second delivery photo', async () => {
  const f = fixture();
  const load = reassign(f.load);
  for (const stale of [reference, { ...successor, assignmentVersion: 2 }, { ...reference, assignmentVersion: 1 }]) {
    await expect(f.service.sendPhoto(load, stale, f.photo)).rejects.toMatchObject({ status: 403 });
  }
  expect(f.events).toEqual([]);
  expect(await f.store.getPending()).toBeNull();
  f.service.dispose();
});
it('preserves the original pending reservation when the same parcel appears on a successor assignment', async () => {
  const f = fixture();
  f.api.reserveCourierPod.mockRejectedValueOnce(new Error('lost'));
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('lost');
  const original = (await f.store.getPending())!;
  const load = reassign(f.load);
  await expect(f.service.replacePhoto(load, binding, f.photo, original)).rejects.toThrow('COMPLETION_PENDING_MUST_BE_RECOVERED');
  expect(await f.store.getPending()).toEqual(original);
  expect(f.api.reserveCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).not.toHaveBeenCalled();
  f.service.dispose();
});
it('uses only the new assignment for POD and rejects the first delivery detail on the same parcel', async () => {
  const f = fixture();
  const load = reassign(f.load);
  await expect(f.service.detail(load, binding)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
  f.api.getCourierDeliveryCompletion.mockImplementation(async () => ({ ...f.detail(), ...successor }));
  const accepted = await f.service.sendPhoto(load, binding, f.photo);
  expect(accepted).toMatchObject({ ...successor, acceptedPodId: POD, state: 'NONE' });
  expect(f.api.reserveCourierPod).toHaveBeenCalledWith('native', successor, expect.any(String), 1, content);
  await expect(f.service.complete(load, binding, { ...accepted, ...reference }, true)).rejects.toThrow();
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toBeNull();
  f.service.dispose();
});
it('replaces an evicted unaccepted upload only after a distinct server reservation ACK, keeping delivery nonterminal',async()=>{
 const f=fixture(),nextPod='bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';f.api.uploadCourierPod.mockRejectedValueOnce(new CourierApiError({status:412,code:'PRECONDITION_STALE'}));
 await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();const old=(await f.store.getPending())!;if(old.kind!=='UPLOAD')throw new Error('fixture');f.fileIds.delete(old.input.fileId);
 f.api.reserveCourierPod.mockImplementationOnce(async()=>{expect((await f.store.getPending())?.prior?.idempotencyKey).toBe(old.idempotencyKey);expect(f.files.remove).not.toHaveBeenCalled();return{podId:nextPod,expiresAt:'2026-12-06T12:05:00Z',receipt:f.receipt(nextPod,1)};});
 f.api.uploadCourierPod.mockImplementationOnce(async()=>{const saved=(await f.store.getPending())!;expect(saved.prior).toBeUndefined();f.api.getCourierDeliveryCompletion.mockResolvedValue({...f.detail(),acceptedPodId:nextPod});return{podId:nextPod,completionVersion:1,acceptedAt:'2026-12-06T12:00:00Z',receipt:f.receipt(nextPod,1)};});
 const result=await f.service.replacePhoto(f.load,binding,f.photo,(await f.store.getPending())!);expect(result.state).toBe('NONE');expect(result.acceptedPodId).toBe(nextPod);expect(await f.store.getPending()).toBeNull();expect(f.files.remove).toHaveBeenCalledWith(old.input.fileId);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();f.service.dispose();
});
it('reconciles an old upload accepted during replacement without accepting or completing the replacement',async()=>{
 const f=fixture();f.api.uploadCourierPod.mockRejectedValueOnce(new Error('old reply lost'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();
 f.api.reserveCourierPod.mockImplementationOnce(async()=>{f.accept();throw new CourierApiError({status:409,code:'STATE_CONFLICT'});});await expect(f.service.replacePhoto(f.load,binding,f.photo,(await f.store.getPending())!)).rejects.toMatchObject({status:409});expect((await f.store.getPending())?.prior?.kind).toBe('UPLOAD');
 expect((await f.service.reconcile((await f.store.getPending())!)).acceptedPodId).toBe(POD);expect(await f.store.getPending()).toBeNull();expect(f.fileIds.size).toBe(0);expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();f.service.dispose();
});
it('keeps the ambiguous old request inside the replacement journal across restart until a new reservation is acknowledged',async()=>{
 const f=fixture();f.api.reserveCourierPod.mockRejectedValueOnce(new Error('old reply lost'));
 await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();const old=(await f.store.getPending())!;
 f.api.reserveCourierPod.mockRejectedValueOnce(new Error('new reply lost'));
 await expect(f.service.replacePhoto(f.load,binding,f.photo,(await f.store.getPending())!)).rejects.toThrow('new reply lost');
 const replacement=(await f.store.getPending())!;expect(replacement.kind).toBe('RESERVE');expect(replacement.prior).toEqual({kind:old.kind,idempotencyKey:old.idempotencyKey,input:old.input});expect(replacement.idempotencyKey).not.toBe(old.idempotencyKey);
 expect(f.files.cleanupExcept).toHaveBeenLastCalledWith([expect.any(String),expect.any(String)]);expect(f.files.remove).not.toHaveBeenCalled();f.service.dispose();const restored=f.build();expect(await restored.pending()).toEqual(replacement);restored.dispose();
});
it('restores the exact original request if replacement staging fails and the unsent replacement is discarded',async()=>{
 const f=fixture();f.api.reserveCourierPod.mockRejectedValueOnce(new Error('old reply lost'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();const old=(await f.store.getPending())!;
 f.files.save.mockRejectedValueOnce(new Error('cache failed'));await expect(f.service.replacePhoto(f.load,binding,f.photo,(await f.store.getPending())!)).rejects.toThrow('cache failed');expect((await f.store.getPending())?.kind).toBe('STAGING');
 await f.service.discardStaged((await f.store.getPending())!);expect(await f.store.getPending()).toEqual(old);expect(f.api.reserveCourierPod).toHaveBeenCalledTimes(1);f.service.dispose();
});
it('rejects a late reservation across logout and same-account relogin without uploading or erasing the original request',async()=>{
 const f=fixture();let entered!:()=>void,finish!:(value:{podId:string;expiresAt:string;receipt:ReturnType<typeof f.receipt>})=>void;
 const started=new Promise<void>(resolve=>{entered=resolve;});const reply=new Promise<{podId:string;expiresAt:string;receipt:ReturnType<typeof f.receipt>}>(resolve=>{finish=resolve;});
 f.api.reserveCourierPod.mockImplementationOnce(async()=>{entered();return reply;});const request=f.service.sendPhoto(f.load,binding,f.photo);await started;
 const previous=f.snapshot();f.set({...previous,status:'UNAUTHENTICATED',accountId:null,subject:null});f.set(previous);
 finish({podId:POD,expiresAt:'2026-12-06T12:05:00Z',receipt:f.receipt(POD,1)});await expect(request).rejects.toMatchObject({code:'SESSION_CHANGED'});
 expect((await f.store.getPending())?.kind).toBe('RESERVE');expect(f.api.uploadCourierPod).not.toHaveBeenCalled();expect(f.files.remove).not.toHaveBeenCalled();f.service.dispose();
});
it('journals staging and each original key before writes, keeps accepted photo nonterminal and clears only its owned file',async()=>{
 const f=fixture();expect((await f.service.sendPhoto(f.load,binding,f.photo)).state).toBe('NONE');expect(f.events).toEqual(['SAVE','RESERVE','UPLOAD','REMOVE']);expect(await f.store.getPending()).toBeNull();expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();expect(f.api.uploadCourierPod.mock.calls[0]).toEqual(expect.arrayContaining([POD]));f.service.dispose();
});
it('recovers an ambiguous reservation after service restart with the exact original reserve request',async()=>{
 const f=fixture();f.api.reserveCourierPod.mockRejectedValueOnce(new Error('connection lost'));
 await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow('connection lost');const pending=await f.store.getPending();expect(pending?.kind).toBe('RESERVE');const first=f.api.reserveCourierPod.mock.calls[0];f.service.dispose();
 const restored=f.build();await restored.retry((await f.store.getPending())!);expect(f.api.reserveCourierPod.mock.calls[1]).toEqual(first);expect(await f.store.getPending()).toBeNull();expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();restored.dispose();
});
it('keeps raw-upload original key and private copy on ambiguity, and can reconcile an actually accepted server POD without resending',async()=>{
 const f=fixture();f.api.uploadCourierPod.mockImplementationOnce(async()=>{f.accept();throw new Error('reply lost');});await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow('reply lost');
 const saved=await f.store.getPending();expect(saved?.kind).toBe('UPLOAD');expect(f.files.remove).not.toHaveBeenCalled();f.service.dispose();const restored=f.build();expect((await restored.reconcile((await f.store.getPending())!)).acceptedPodId).toBe(POD);expect(await f.store.getPending()).toBeNull();expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();restored.dispose();
});
it('retries an unconfirmed upload with identical key and metadata after restart',async()=>{
 const f=fixture();f.api.uploadCourierPod.mockRejectedValueOnce(new Error('request lost'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();const first=f.api.uploadCourierPod.mock.calls[0];f.service.dispose();const restored=f.build();await restored.retry((await f.store.getPending())!);expect(f.api.uploadCourierPod.mock.calls[1]).toEqual(first);expect(await f.store.getPending()).toBeNull();restored.dispose();
});
it('requires explicit delivery and keeps completion original key until a genuine server terminal response is recovered',async()=>{
 const f=fixture();await f.service.sendPhoto(f.load,binding,f.photo);const detail=await f.service.detail(f.load,binding);
 await expect(f.service.complete(f.load,binding,detail,false)).rejects.toMatchObject({status:409});expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
 f.api.completeCourierDelivery.mockImplementationOnce(async()=>{f.delivered();throw new Error('reply lost');});await expect(f.service.complete(f.load,binding,detail,true)).rejects.toThrow('reply lost');expect((await f.store.getPending())?.kind).toBe('COMPLETE');const first=f.api.completeCourierDelivery.mock.calls[0];f.service.dispose();const restored=f.build();expect((await restored.retry((await f.store.getPending())!)).state).toBe('DELIVERED');expect(f.api.completeCourierDelivery.mock.calls[1]).toEqual(first);expect(await f.store.getPending()).toBeNull();restored.dispose();
});
it.each([401, 403])('protects a pending delivery when confirmation returns HTTP %i in the signed-in app', async status => {
  AppState.currentState = 'active';
  const f = fixture();
  f.service.dispose();
  f.accept();
  const tokens = new ExpoSecureTokenStore(f.options.origin);
  const { id, siteId, courierId, version, state, updatedAt } = f.load.assignment;
  const row = { id, siteId, courierId, version, state, updatedAt, parcelCount: 1 };
  const refreshToken = 'A'.repeat(43);
  const denied = new CourierApiError({ status, code: status === 401 ? 'SESSION_INVALID' : 'AUTHORITY_REQUIRED' });
  const refresh = jest.fn().mockRejectedValue(denied);
  const complete = jest.fn().mockRejectedValue(denied);
  const api = {
    ...f.api,
    login: async () => ({ accountId: ACCOUNT, accessToken: 'access', refreshToken }),
    refresh,
    getMe: async () => f.snapshot().subject,
    getSites: async () => ({ items: f.snapshot().sites }),
    getCourierDeliveryAssignments: async () => ({ items: [row], nextAfter: null }),
    getCourierDeliveryLoad: async () => f.load,
    completeCourierDelivery: complete,
  } as unknown as CourierNativeApiClient;
  const screen = await render(<App api={api} baseUrl={f.options.origin} tokenStore={tokens}
    deliveryCompletionStore={f.store} podUploadFiles={f.options.files} />);
  await fireEvent.changeText(await screen.findByTestId('courier-email-input'), 'courier@example.invalid');
  await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'synthetic-password');
  await fireEvent.press(screen.getByTestId('courier-primary-submit'));
  await fireEvent.press(await screen.findByTestId(`delivery-assignment-${id}`));
  await fireEvent.press(await screen.findByText('Xem chi tiết kiện 1'));
  await fireEvent.press(await screen.findByRole('checkbox'));
  expect(await tokens.getRefreshToken()).toBe(refreshToken);
  const key = jest.spyOn(Crypto, 'randomUUID').mockReturnValueOnce(OP);
  try {
    await fireEvent.press(screen.getByText('Xác nhận đã giao kiện'));
  } finally {
    key.mockRestore();
  }

  if (status === 401) {
    expect(await screen.findByTestId('courier-email-input')).toBeOnTheScreen();
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(await tokens.getRefreshToken()).toBeNull();
    expect(screen.queryByTestId('delivery-full-load')).toBeNull();
    expect(screen.queryByText(f.load.labels[0].barcode)).toBeNull();
    expect(screen.queryByText('Gửi lại xác nhận đã giao kiện')).toBeNull();
  } else {
    expect(await screen.findByText('Bạn chưa có quyền xác nhận giao kiện này.')).toBeOnTheScreen();
    expect(screen.getByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeEnabled();
    expect(refresh).not.toHaveBeenCalled();
    expect(await tokens.getRefreshToken()).toBe(refreshToken);
  }
  expect(screen.queryByRole('checkbox')).toBeNull();
  expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện lúc/)).toBeNull();
  expect(complete).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).not.toHaveBeenCalled();
  const original = await f.store.getPending();
  expect(original).toEqual({ kind: 'COMPLETE', accountId: ACCOUNT, origin: f.options.origin,
    reference, idempotencyKey: OP, input: { podId: POD, delivered: true } });
  expect(complete).toHaveBeenCalledWith('access', reference, OP, 1, { podId: POD, delivered: true });
});

it('requires current NON_COD before recording an individual completion intent', async () => {
  const f = fixture();
  const accepted = await f.service.sendPhoto(f.load, binding, f.photo);
  const mode = jest.fn(async () => 'COD' as const);
  Object.assign(f.api, { getCourierCollectionMode: mode });
  await expect(f.service.complete(f.load, binding, accepted, true)).rejects.toThrow('COD_CONTEXT_CHANGED');
  expect(mode).toHaveBeenCalledWith('native', reference);
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toBeNull();
  f.service.dispose();
});

it('preserves an existing completion after restart when the current shipment requires COD', async () => {
  const f = await interruptedDelivery();
  Object.assign(f.api, { getCourierCollectionMode: async () => 'COD' });
  await expect(f.service.retry(f.original)).rejects.toThrow('COD_CONTEXT_CHANGED');
  expect(f.api.completeCourierDelivery).toHaveBeenCalledTimes(1);
  expect(await f.store.getPending()).toEqual(f.original);
  f.service.dispose();
});

it('does not upload when mode authorization disappears between reservation and upload', async () => {
  const f = fixture();
  const mode = jest.fn().mockResolvedValueOnce('COD').mockRejectedValueOnce(new Error('revoked'));
  Object.assign(f.api, { getCourierCollectionMode: mode });
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('revoked');
  expect(f.api.reserveCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).not.toHaveBeenCalled();
  expect((await f.store.getPending())?.kind).toBe('UPLOAD');
  f.service.dispose();
});

it.each([null, 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'])(
  'rejects a successor read with POD %s after upload acknowledgement and recovers without replay', async observed => {
    const f = fixture();
    const load = reassign(f.load);
    f.api.getCourierDeliveryCompletion.mockResolvedValueOnce({ ...f.detail(), ...successor, acceptedPodId: observed });
    await expect(f.service.sendPhoto(load, binding, f.photo)).rejects.toMatchObject({ code: 'STATE_CONFLICT' });
    const saved = await f.service.pending();
    expect(saved).toMatchObject({ kind: 'CLEANUP', reference: successor, input: { podId: POD } });
    expect(f.fileIds.size).toBe(0);
    f.api.getCourierDeliveryCompletion.mockResolvedValueOnce({ ...f.detail(), ...successor });
    await expect(f.service.reconcile(saved!)).resolves.toMatchObject({ ...successor, acceptedPodId: POD });
    expect(await f.service.pending()).toBeNull();
    expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);
    expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
    f.service.dispose();
  });

it('offers only a server read after an acknowledged COD photo and a lost readback across restart', async () => {
  const f = fixture();
  Object.assign(f.api, { getCourierCollectionMode: async () => 'COD' });
  f.api.getCourierDeliveryCompletion.mockRejectedValueOnce(new Error('offline'));
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('offline');
  expect(f.fileIds.size).toBe(0);
  f.service.dispose();
  const service = f.build();
  const saved = await service.pending();
  expect(saved).toMatchObject({ kind: 'CLEANUP', reference, input: { podId: POD } });
  const screen = await render(<CourierDeliveryCompletionRecovery service={service} />);
  const check = await screen.findByText('Kiểm tra kết quả giao hàng trên máy chủ');
  expect(screen.queryByText(/Gửi lại/)).toBeNull();
  f.api.getCourierDeliveryCompletion.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }));
  await fireEvent.press(check);
  await screen.findByText('Bạn chưa có quyền xác nhận giao kiện này.');
  expect(await service.pending()).toEqual(saved);
  await fireEvent.press(check);
  await screen.findByText(/Máy chủ đã chấp nhận ảnh POD/);
  expect(await service.pending()).toBeNull();
  expect(f.api.reserveCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  service.dispose();
});

it.each(['upload', 'readback'])('preserves a newer request if the photo %s outlives its journal entry', async stage => {
  const f = fixture();
  const newer: PendingCourierCompletion = { kind: 'COMPLETE', accountId: ACCOUNT, origin: f.options.origin,
    reference, idempotencyKey: OP, input: { podId: POD, delivered: true } };
  if (stage === 'upload') {
    f.api.uploadCourierPod.mockImplementationOnce(async () => {
      await f.store.setPending(newer);
      f.accept();
      return { podId: POD, completionVersion: 1, acceptedAt: '2026-12-06T12:00:00Z', receipt: f.receipt(POD, 1) };
    });
  } else {
    f.api.getCourierDeliveryCompletion.mockImplementationOnce(async () => {
      await f.store.setPending(newer);
      return f.detail();
    });
  }
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('COMPLETION_PENDING_CHANGED');
  expect(await f.service.pending()).toEqual(newer);
  f.service.dispose();
});

async function interruptedDelivery() {
  const f = fixture();
  const accepted = await f.service.sendPhoto(f.load, binding, f.photo);
  f.api.completeCourierDelivery.mockRejectedValueOnce(new Error('reply lost'));
  await expect(f.service.complete(f.load, binding, accepted, true)).rejects.toThrow('reply lost');
  const original = await f.store.getPending();
  if (original?.kind !== 'COMPLETE') throw new Error('expected the original delivery intent');
  f.service.dispose();
  return { ...f, original, service: f.build() };
}

it('releases the saved delivery after a matching terminal read without resubmitting the confirmation', async () => {
  const f = await interruptedDelivery();
  const screen = await render(<CourierDeliveryCompletionPanel service={f.service} load={f.load}
    binding={binding} onClose={() => undefined} />);
  const check = 'Kiểm tra kết quả giao hàng trên máy chủ';
  await fireEvent.press(await screen.findByText(check));
  await waitFor(() => expect(screen.getByText(check)).toBeEnabled());
  expect(await f.store.getPending()).toEqual(f.original);
  expect(screen.queryByRole('checkbox')).toBeNull();

  f.delivered();
  await fireEvent.press(screen.getByText(check));
  expect(await screen.findByText(/Máy chủ đã ghi nhận giao kiện lúc/)).toBeTruthy();
  await waitFor(() => expect(screen.queryByText('Gửi lại xác nhận đã giao kiện')).toBeNull());
  expect(await f.store.getPending()).toBeNull();
  expect(f.api.completeCourierDelivery).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);
  f.service.dispose();
});

it('keeps the original confirmation when the terminal result is for a different proof', async () => {
  const f = await interruptedDelivery();
  f.delivered();
  f.api.getCourierDeliveryCompletion.mockResolvedValueOnce({ ...f.detail(), acceptedPodId: OP });
  await expect(f.service.reconcile(f.original)).rejects.toMatchObject({ status: 409, code: 'STATE_CONFLICT' });
  expect(await f.store.getPending()).toEqual(f.original);
  expect(f.api.completeCourierDelivery).toHaveBeenCalledTimes(1);
  f.service.dispose();
});

it('does not clear a newer request written during the terminal read', async () => {
  const f = await interruptedDelivery();
  const newer = { ...f.original, idempotencyKey: OP };
  f.api.getCourierDeliveryCompletion.mockImplementationOnce(async () => {
    await f.store.setPending(newer);
    f.delivered();
    return f.detail();
  });
  await expect(f.service.reconcile(f.original)).rejects.toThrow('COMPLETION_PENDING_CHANGED');
  expect(await f.store.getPending()).toEqual(newer);
  expect(f.api.completeCourierDelivery).toHaveBeenCalledTimes(1);
  f.service.dispose();
});

it('does no photo or network write if durable staging fails and allows only unsent staging to be discarded',async()=>{
 const f=fixture();jest.spyOn(f.store,'setPending').mockRejectedValueOnce(new Error('secure failure'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow('secure failure');expect(f.files.save).not.toHaveBeenCalled();expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
 f.files.save.mockRejectedValueOnce(new Error('local write failed'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow('local write failed');expect((await f.store.getPending())?.kind).toBe('STAGING');await f.service.discardStaged((await f.store.getPending())!);expect(await f.store.getPending()).toBeNull();expect(f.api.reserveCourierPod).not.toHaveBeenCalled();f.service.dispose();
});
it('rejects foreign origin/account and late auth generation without deleting or mutating an ambiguous original',async()=>{
 const f=fixture();f.api.reserveCourierPod.mockRejectedValueOnce(new CourierApiError({status:403,code:'AUTHORITY_REQUIRED'}));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toMatchObject({code:'DELIVERY_COMPLETION_FORBIDDEN'});expect(f.snapshot().status).toBe('AUTHENTICATED');const original=await f.store.getPending();
 f.set({...f.snapshot(),accountId:OP,subject:{accountId:OP,displayName:'Other Courier',securityVersion:1}});await expect(f.service.pending()).rejects.toThrow('COMPLETION_PENDING_OTHER_CONTEXT');expect(await f.store.getPending()).toEqual(original);
 const foreign=new CourierDeliveryCompletionService(f.api as unknown as CourierNativeApiClient,{getSnapshot:()=>({...f.snapshot(),accountId:ACCOUNT,subject:{accountId:ACCOUNT,displayName:'Original',securityVersion:1}}),subscribe:()=>()=>undefined,runAuthenticated:async<T,>(work:(token:string)=>Promise<T>)=>work('native')},{...f.options,origin:'https://localhost:19443'});await expect(foreign.retry((await f.store.getPending())!)).rejects.toThrow('COMPLETION_PENDING_OTHER_CONTEXT');expect(await f.store.getPending()).toEqual(original);foreign.dispose();f.service.dispose();
});
it('keeps a closed bounded SecureStore journal without image bytes paths credentials or client authority',async()=>{
 const f=fixture();f.api.reserveCourierPod.mockRejectedValueOnce(new Error('lost'));await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow();const pending=(await f.store.getPending())!;
 expect(validPendingCompletion(pending)).toBe(true);for(const value of [{...pending,actorId:ACCOUNT},{...pending,input:{...pending.input,previewUri:'file:///private/photo.jpg'}},{...pending,origin:'http://localhost:5743'},{...pending,reference:{...pending.reference,siteId:SITE}}])expect(validPendingCompletion(value)).toBe(false);
 const raw=[...mockSecure.values()][0];expect(raw.length).toBeLessThan(1800);expect(raw).not.toMatch(/file:|native-token|serverObject|CLEAN/);expect(SecureStore.setItemAsync).toHaveBeenCalledWith(expect.any(String),expect.any(String),{keychainAccessible:'DEVICE_ONLY'});
 await expect(f.store.setPending({...pending,input:{...pending.input,bytes:[1,2]}} as unknown as PendingCourierCompletion)).rejects.toThrow('COMPLETION_PENDING_INVALID');f.service.dispose();
});

/** Combined Home/Parcel composition with the actual completion service and journal.
 * The API/file/camera boundaries are fixtures, not Native or server acceptance. */
async function interruptedUploadPanel() {
 const f=fixture();
 f.api.uploadCourierPod.mockImplementationOnce(async()=>{f.accept();throw new Error('reply lost');});
 await expect(f.service.sendPhoto(f.load,binding,f.photo)).rejects.toThrow('reply lost');
 const original=await f.store.getPending();expect(original?.kind).toBe('UPLOAD');if(original?.kind!=='UPLOAD')throw new Error('fixture');
 const row={...f.load.assignment,parcelCount:1};
 const assignmentApi={getCourierDeliveryAssignments:jest.fn(async()=>({items:[{id:row.id,siteId:row.siteId,courierId:row.courierId,version:row.version,state:row.state,parcelCount:1,updatedAt:row.updatedAt}],nextAfter:null})),getCourierDeliveryLoad:jest.fn(async()=>f.load)};
 const assignments=new CourierDeliveryAssignmentService(assignmentApi as unknown as CourierNativeApiClient,{getSnapshot:f.snapshot,subscribe:()=>()=>undefined,runAuthenticated:async<T,>(work:(token:string)=>Promise<T>)=>work('native')});
 const props={service:assignments,completionService:f.service,accountId:ACCOUNT,securityVersion:1,sites:f.snapshot().sites,refreshSequence:0};
 const screen=await render(<CourierDeliveryAssignmentsPanel {...props}/>);
 await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ASSIGNMENT}`));
 await fireEvent.press(await screen.findByText('Xem chi tiết kiện 1'));
 await screen.findByText('Máy chủ đã chấp nhận ảnh POD. Kiện chưa được xác nhận đã giao.');
 await waitFor(()=>expect(screen.queryByTestId('delivery-completion-loading')).toBeNull());
 return{...f,screen,props,assignments,assignmentApi,original};
}
it.each(['retry', 'reconcile', 'discardStaged', 'replacePhoto'] as const)(
  'blocks %s if a saved photo changed even with the same key and binding',
  async action => {
    const f = fixture();
    const shown: PendingCourierCompletion = {
      accountId: ACCOUNT, origin: f.options.origin, reference, idempotencyKey: OP,
      kind: action === 'discardStaged' ? 'STAGING' : 'RESERVE', input: { fileId: POD, content },
    };
    const newer = { ...shown, input: { ...shown.input, content: { ...content, sha256: 'b'.repeat(64) } } };
    await f.store.setPending(newer);
    const attempt = action === 'replacePhoto'
      ? f.service.replacePhoto(f.load, binding, f.photo, shown)
      : f.service[action](shown);
    await expect(attempt).rejects.toThrow('COMPLETION_PENDING_CHANGED');
    expect(await f.store.getPending()).toEqual(newer);
    expect(f.events).toEqual([]);
    expect(f.files.cleanupExcept).not.toHaveBeenCalled();
    expect(f.api.getCourierDeliveryCompletion).not.toHaveBeenCalled();
    expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
    expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
    f.service.dispose();
  },
);

it('rejects a different completion key before clearing the journal or sending the delivery', async () => {
  const f = fixture();
  const shown: PendingCourierCompletion = {
    accountId: ACCOUNT, origin: f.options.origin, reference, idempotencyKey: OP,
    kind: 'COMPLETE', input: { podId: POD, delivered: true },
  };
  const newer = { ...shown, idempotencyKey: f.options.key() };
  await f.store.setPending(newer);
  await expect(f.service.retry(shown)).rejects.toThrow('COMPLETION_PENDING_CHANGED');
  expect(await f.store.getPending()).toEqual(newer);
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(f.files.cleanupExcept).not.toHaveBeenCalled();
  f.service.dispose();
});

async function draftPanel() {
  mockCameraAllowed = true;
  AppState.currentState = 'active';
  const f = fixture();
  const preview = { ...f.photo, previewUri: () => 'file:///private/cache/pod.jpg' };
  const capture = { clear: jest.fn(), capture: jest.fn(async () => preview) };
  const ui = await render(<CourierDeliveryCompletionPanel service={f.service} load={f.load}
    binding={binding} onClose={() => undefined}
    captureFactory={() => capture as unknown as CourierPodPhotoCapture} />);
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByTestId('delivery-pod-preview');
  capture.clear.mockClear();
  return { ...f, ui, capture };
}

it.each(['journal', 'file'])('retains an unsent POD after a local %s failure until explicit retry', async stage => {
  const f = await draftPanel();
  if (stage === 'journal') jest.spyOn(f.store, 'setPending').mockRejectedValueOnce(new Error('unavailable'));
  else f.files.save.mockRejectedValueOnce(new Error('out of space'));
  await fireEvent.press(f.ui.getByText('Gửi ảnh POD này'));
  await f.ui.findByText(/Chưa lưu được ảnh/);
  expect(f.ui.getByTestId('delivery-pod-preview')).toBeOnTheScreen();
  expect(f.capture.clear).not.toHaveBeenCalled();
  expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
  expect(f.ui.queryByRole('checkbox')).toBeNull();
  const original = await f.store.getPending();
  if (stage === 'file') expect(original?.kind).toBe('STAGING');
  else expect(original).toBeNull();
  await fireEvent.press(f.ui.getByText(stage === 'file' ? 'Thử lưu và gửi ảnh' : 'Gửi ảnh POD này'));
  expect(await f.ui.findByRole('checkbox')).not.toBeChecked();
  if (original) expect(f.api.reserveCourierPod).toHaveBeenCalledWith('native', reference, original.idempotencyKey, 1, content);
  expect(f.capture.capture).toHaveBeenCalledTimes(1);
  expect(f.capture.clear).toHaveBeenCalledTimes(1);
  expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toBeNull();
  f.service.dispose();
});

it('keeps a newer request intact when the journal changes during a draft retry', async () => {
  const f = await draftPanel();
  f.files.save.mockRejectedValueOnce(new Error('out of space'));
  await fireEvent.press(f.ui.getByText('Gửi ảnh POD này'));
  const retry = await f.ui.findByText('Thử lưu và gửi ảnh');
  const newer: PendingCourierCompletion = {
    kind: 'COMPLETE', idempotencyKey: OP, input: { podId: POD, delivered: true },
    accountId: ACCOUNT, origin: f.options.origin, reference,
  };
  f.files.cleanupExcept.mockClear();
  f.files.save.mockImplementationOnce(async id => {
    f.fileIds.add(id);
    await f.store.setPending(newer);
  });
  await fireEvent.press(retry);
  await f.ui.findByText(/Yêu cầu đã lưu đã thay đổi/);
  expect(await f.store.getPending()).toEqual(newer);
  expect(f.ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(f.files.cleanupExcept).not.toHaveBeenCalled();
  expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  f.service.dispose();
});

it('discards only the failed local draft and releases the camera without uploading', async () => {
  const f = await draftPanel();
  f.files.save.mockRejectedValueOnce(new Error('out of space'));
  await fireEvent.press(f.ui.getByText('Gửi ảnh POD này'));
  const saved = await f.store.getPending();
  if (saved?.kind !== 'STAGING') throw new Error('expected unsent draft');
  await fireEvent.press(await f.ui.findByText('Bỏ ảnh chưa gửi'));
  expect(await f.ui.findByText('Mở camera chụp ảnh POD')).toBeOnTheScreen();
  expect(f.ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(f.files.remove).toHaveBeenCalledWith(saved.input.fileId);
  expect(await f.store.getPending()).toBeNull();
  expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
  f.service.dispose();
});

it('releases the selected parcel for another photo only after discarding the shown unsent staging', async () => {
  const f = fixture();
  f.files.save.mockRejectedValueOnce(new Error('local write failed'));
  await expect(f.service.sendPhoto(f.load, binding, f.photo)).rejects.toThrow('local write failed');
  const screen = await render(<CourierDeliveryCompletionPanel service={f.service} load={f.load}
    binding={binding} onClose={() => undefined} />);
  const discard = await screen.findByText('Bỏ ảnh chưa gửi');
  expect(screen.queryByText('Mở camera chụp ảnh POD')).toBeNull();
  await fireEvent.press(discard);
  expect(await screen.findByText('Mở camera chụp ảnh POD')).toBeTruthy();
  expect(screen.queryByText('Bỏ ảnh chưa gửi')).toBeNull();
  expect(f.api.reserveCourierPod).not.toHaveBeenCalled();
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toBeNull();
  f.service.dispose();
});

it('does not replay a different operation when the journal changes after the recovery button is rendered', async () => {
  const f = await interruptedUploadPanel();
  const button = await f.screen.findByText('Gửi lại đúng yêu cầu giao hàng đã lưu');
  const newer: PendingCourierCompletion = {
    kind: 'COMPLETE', idempotencyKey: OP, input: { podId: POD, delivered: true },
    accountId: f.original.accountId, origin: f.original.origin, reference: f.original.reference,
  };
  await f.store.setPending(newer);
  await fireEvent.press(button);
  await waitFor(() => expect(f.screen.queryByTestId('delivery-completion-loading')).toBeNull());
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toEqual(newer);
  expect(await f.screen.findByText(/Yêu cầu đã lưu đã thay đổi/)).toBeTruthy();
  expect(f.screen.queryByText('Gửi lại đúng yêu cầu giao hàng đã lưu')).toBeNull();
  expect(await f.screen.findByText('Gửi lại xác nhận đã giao kiện')).toBeTruthy();
  expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
  f.service.dispose();
  f.assignments.dispose();
});

it('mounts one recovery owner for an interrupted upload in the selected Parcel',async()=>{
 const f=await interruptedUploadPanel();
 expect(f.screen.getAllByText('Kiểm tra kết quả giao hàng trên máy chủ')).toHaveLength(1);
 expect(f.screen.getAllByText('Gửi lại đúng yêu cầu giao hàng đã lưu')).toHaveLength(1);
 expect(await f.store.getPending()).toEqual(f.original);
 expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
 f.service.dispose();f.assignments.dispose();
});
it('reconciles the accepted original upload once and unlocks only explicit Delivered across return to list',async()=>{
 AppState.currentState = 'active';
 const f=await interruptedUploadPanel();
 await fireEvent.press(f.screen.getAllByText('Kiểm tra kết quả giao hàng trên máy chủ')[0]);
 const confirm=await f.screen.findByRole('button',{name:'Xác nhận đã giao kiện'});
 expect(confirm).toBeDisabled();expect(await f.store.getPending()).toBeNull();
 expect(f.screen.queryByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeNull();
 expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
 expect(f.files.remove).toHaveBeenCalledWith(f.original.input.fileId);
 await fireEvent.press(f.screen.getByText('Quay lại danh sách kiện'));
 expect(f.screen.queryByTestId('courier-delivery-completion')).toBeNull();
 expect(f.screen.queryByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeNull();
 await fireEvent.press(f.screen.getByText('Xem chi tiết kiện 1'));
 expect(await f.screen.findByRole('button',{name:'Xác nhận đã giao kiện'})).toBeDisabled();
 await fireEvent.press(f.screen.getByRole('checkbox'));
 await fireEvent.press(f.screen.getByRole('button',{name:'Xác nhận đã giao kiện'}));
 await waitFor(()=>expect(f.api.completeCourierDelivery).toHaveBeenCalledTimes(1));
 await waitFor(()=>expect(f.screen.queryByRole('checkbox')).toBeNull());
 expect((await f.service.detail(f.load,binding)).state).toBe('DELIVERED');
 expect(f.api.uploadCourierPod).toHaveBeenCalledTimes(1);expect(await f.store.getPending()).toBeNull();
 await fireEvent.press(f.screen.getByText('Quay lại danh sách kiện'));
 expect(f.screen.queryByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeNull();
 f.service.dispose();f.assignments.dispose();
});
it('keeps the selected recovery current when an accepted-POD read returns after account scope loss',async()=>{
 const f=await interruptedUploadPanel();let resolve!:(value:ReturnType<typeof f.detail>)=>void;
 f.api.getCourierDeliveryCompletion.mockImplementationOnce(()=>new Promise(done=>{resolve=done;}));
 await fireEvent.press(f.screen.getAllByText('Kiểm tra kết quả giao hàng trên máy chủ')[0]);
 await act(async()=>{f.set({...f.snapshot(),status:'UNAUTHENTICATED',accountId:null,subject:null,sites:[]});await f.screen.rerender(<CourierDeliveryAssignmentsPanel {...f.props} accountId={null} securityVersion={null} sites={[]}/>);resolve(f.detail());});
 await waitFor(()=>expect(f.screen.queryByTestId('courier-delivery-completion')).toBeNull());
 expect(f.screen.queryByText('Xác nhận đã giao kiện')).toBeNull();
 expect(f.screen.queryByText(f.load.labels[0].barcode)).toBeNull();
 expect(await f.store.getPending()).toEqual(f.original);expect(f.api.completeCourierDelivery).not.toHaveBeenCalled();
 f.service.dispose();f.assignments.dispose();
});
