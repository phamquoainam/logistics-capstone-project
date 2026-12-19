import { CourierApiError, createCourierNativeApiClient, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { parseCourierDestination, parseCourierCompletionDetail, parseCourierPodReservation, parseCourierAcceptedPod, parseCourierCompletedDelivery, type CourierCompletionReference } from '../src/features/delivery/courierDeliveryCompletion';
import { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import type { CourierDeliveryLoad } from '../src/features/delivery/courierDeliveryAssignments';

const ACCOUNT='11111111-1111-4111-8111-111111111111',SITE='22222222-2222-4222-8222-222222222222',ASSIGNMENT='33333333-3333-4333-8333-333333333333';
const PARCEL='44444444-4444-4444-8444-444444444444',SHIPMENT='55555555-5555-4555-8555-555555555555',POD='66666666-6666-4666-8666-666666666666';
const reference: CourierCompletionReference={assignmentId:ASSIGNMENT,assignmentVersion:3,parcelId:PARCEL,shipmentId:SHIPMENT};
const none=()=>({...reference,completionVersion:1,state:'NONE',acceptedPodId:null,deliveredAt:null});
const response=(body:unknown,status=200)=>({status,headers:{get:()=>null},json:async()=>body}) as unknown as Response;
function setup(){
 let snapshot:CourierAuthSnapshot={status:'AUTHENTICATED',accountId:ACCOUNT,subject:{accountId:ACCOUNT,displayName:'Synthetic Courier',securityVersion:1},sites:[{id:SITE,code:'DEST',name:'Destination',type:'STATION',version:1}],notice:null};
 const listeners=new Set<(value:CourierAuthSnapshot)=>void>();
 const session={getSnapshot:()=>snapshot,subscribe:(fn:(value:CourierAuthSnapshot)=>void)=>{listeners.add(fn);return()=>{listeners.delete(fn);};},runAuthenticated:<T,>(fn:(token:string)=>Promise<T>)=>fn('native-token')};
 const api={getCourierDeliveryCompletion:jest.fn(async()=>none())};
 const load:CourierDeliveryLoad={assignment:{id:ASSIGNMENT,version:3,siteId:SITE,courierId:ACCOUNT,state:'ASSIGNED',items:[{binding:{parcelId:PARCEL,shipmentId:SHIPMENT},custodyVersion:5}],createdAt:'2026-12-06T00:00:00Z',updatedAt:'2026-12-06T00:00:00Z'},labels:[{parcelId:PARCEL,shipmentId:SHIPMENT,barcode:'AP-P-'+PARCEL.replace(/-/g,'')}]};
 return{api,load,service:new CourierDeliveryCompletionService(api as unknown as CourierNativeApiClient,session),snapshot:()=>snapshot,set:(value:CourierAuthSnapshot)=>{snapshot=value;listeners.forEach(fn=>fn(value));}};
}
it('decodes exact owning NONE/accepted/DELIVERED facts without inferring delivery from a photo',()=>{
 expect(parseCourierCompletionDetail(none(),reference).state).toBe('NONE');
 expect(parseCourierCompletionDetail({...none(),acceptedPodId:POD},reference).state).toBe('NONE');
 expect(parseCourierCompletionDetail({...none(),state:'DELIVERED',completionVersion:2,acceptedPodId:POD,deliveredAt:'2026-12-06T12:00:00.123456789Z'},reference).state).toBe('DELIVERED');
 for(const invalid of [{...none(),completionVersion:2},{...none(),state:'DELIVERED',completionVersion:2},{...none(),deliveredAt:'2026-12-06T12:00:00Z'},{...none(),serverObjectId:POD},{...none(),acceptedPodId:''},{...none(),state:'DELIVERED',completionVersion:2,acceptedPodId:POD,deliveredAt:'2026-02-30T12:00:00Z'},{...none(),parcelId:POD},{...none(),assignmentVersion:2},null])expect(()=>parseCourierCompletionDetail(invalid,reference)).toThrow();
});
it('uses only the actual native GET path and exact two binding queries over HTTPS Bearer',async()=>{
 const fetcher=jest.fn(async()=>response(none()));const api=createCourierNativeApiClient({baseUrl:'https://localhost:5743',fetchImpl:fetcher as typeof fetch});
 expect(await api.getCourierDeliveryCompletion!('private-token',reference)).toEqual(none());
 expect(fetcher).toHaveBeenCalledWith(`https://localhost:5743/api/v1/courier/delivery-assignments/${ASSIGNMENT}/parcels/${PARCEL}/delivery?shipmentId=${SHIPMENT}&assignmentVersion=3`,expect.objectContaining({method:'GET',credentials:'omit',headers:expect.objectContaining({Authorization:'Bearer private-token','Cache-Control':'no-store'})}));
 const request=fetcher.mock.calls[0] as unknown as [string,RequestInit];expect(request[1].body).toBeUndefined();expect(request[1].headers).not.toHaveProperty('Cookie');
 const count=fetcher.mock.calls.length;
 await expect(api.getCourierDeliveryCompletion!('private-token',{...reference,assignmentVersion:0})).rejects.toMatchObject({status:400});
 await expect(api.getCourierDeliveryCompletion!('private-token',{...reference,actorId:ACCOUNT} as CourierCompletionReference)).rejects.toMatchObject({status:400});expect(fetcher).toHaveBeenCalledTimes(count);
});
it('keeps unavailable and malformed responses distinct from authoritative NONE',async()=>{
 const fetcher=jest.fn(async()=>response({code:'SOURCE_UNAVAILABLE'},503));const api=createCourierNativeApiClient({baseUrl:'https://localhost:5743',fetchImpl:fetcher as typeof fetch});
 await expect(api.getCourierDeliveryCompletion!('token',reference)).rejects.toMatchObject({status:503});
 fetcher.mockImplementationOnce(async()=>response({}));await expect(api.getCourierDeliveryCompletion!('token',reference)).rejects.toMatchObject({status:502,code:'INVALID_RESPONSE'});
});
it('rejects foreign assignment Courier Site or Shipment before disclosing a native completion',async()=>{
 for(const change of ['COURIER','SITE','SHIPMENT'] as const){const f=setup();if(change==='COURIER')f.load.assignment.courierId=POD;if(change==='SITE')f.load.assignment.siteId=POD;
 await expect(f.service.detail(f.load,{parcelId:PARCEL,shipmentId:change==='SHIPMENT'?POD:SHIPMENT})).rejects.toMatchObject({status:403});expect(f.api.getCourierDeliveryCompletion).not.toHaveBeenCalled();f.service.dispose();}
});
it('rejects late reads across logout/login of the same account and after disposal',async()=>{
 for(const end of ['RELOGIN','DISPOSE'] as const){const f=setup();let finish!:(value:ReturnType<typeof none>)=>void;
 f.api.getCourierDeliveryCompletion.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;}));const pending=f.service.detail(f.load,{parcelId:PARCEL,shipmentId:SHIPMENT});
 if(end==='DISPOSE')f.service.dispose();else{const previous=f.snapshot();f.set({...previous,status:'UNAUTHENTICATED'});f.set(previous);}finish(none());await expect(pending).rejects.toMatchObject({code:'SESSION_CHANGED'});f.service.dispose();}
});
it('keeps a denied Delivery feature local and validates port responses without a source fallback',async()=>{
 const f=setup();f.api.getCourierDeliveryCompletion.mockRejectedValueOnce(new CourierApiError({status:403,code:'AUTHORITY_REQUIRED'}));
 await expect(f.service.detail(f.load,{parcelId:PARCEL,shipmentId:SHIPMENT})).rejects.toMatchObject({status:403,code:'DELIVERY_COMPLETION_FORBIDDEN'});expect(f.snapshot().status).toBe('AUTHENTICATED');
 f.api.getCourierDeliveryCompletion.mockResolvedValueOnce({...none(),completionVersion:0});await expect(f.service.detail(f.load,{parcelId:PARCEL,shipmentId:SHIPMENT})).rejects.toMatchObject({status:502});f.service.dispose();
});

const KEY='77777777-7777-4777-8777-777777777777',OP='88888888-8888-4888-8888-888888888888';
const receipt=(targetId=POD,committedVersion=1)=>({operationId:OP,targetId,committedVersion,replayed:false,recordedAt:'2026-12-06T12:00:00Z'});
const reservation=()=>({podId:POD,expiresAt:'2026-12-06T12:15:00Z',receipt:receipt()});
const accepted=()=>({podId:POD,completionVersion:1,acceptedAt:'2026-12-06T12:01:00Z',receipt:receipt()});
const completed=()=>({detail:{...none(),state:'DELIVERED',completionVersion:2,acceptedPodId:POD,deliveredAt:'2026-12-06T12:02:00Z'},receipt:receipt(PARCEL,2)});
const deliveryAddress = { addressLine: 'A'.repeat(499) + '𠀀', locality: 'Phường mẫu', administrativeArea: 'Tỉnh mẫu' };
it('isolates the destination projection from normal reads, completion and replay', async () => {
  const body = { detail: none(), deliveryAddress };
  const fetcher = jest.fn(async () => response(body));
  const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5743', fetchImpl: fetcher as typeof fetch });
  expect(await api.getCourierDestination!('token', reference)).toEqual(body);
  expect(fetcher).toHaveBeenCalledWith(
    `https://localhost:5743/api/v1/courier/delivery-assignments/${ASSIGNMENT}/parcels/${PARCEL}/delivery?shipmentId=${SHIPMENT}&assignmentVersion=3&view=destination`,
    expect.objectContaining({ method: 'GET', credentials: 'omit', headers: expect.objectContaining({
      Authorization: 'Bearer token', 'Cache-Control': 'no-store',
    }) }),
  );
  await expect(api.getCourierDeliveryCompletion!('token', reference)).rejects.toMatchObject({ status: 502 });
  const delivered = completed().detail;
  expect(parseCourierDestination({ detail: delivered, deliveryAddress: null }, reference).deliveryAddress).toBeNull();
  for (const invalid of [
    { detail: delivered, deliveryAddress }, { ...body, detail: { ...none(), shipmentId: POD } },
    { ...body, detail: { ...none(), assignmentVersion: 4 } }, { ...body, name: 'x' },
    ...[null, { ...deliveryAddress, phone: 'x' }, { ...deliveryAddress, instructions: 'x' },
      { ...deliveryAddress, addressLine: deliveryAddress.addressLine + 'B' },
      { ...deliveryAddress, locality: ' ' }, { ...deliveryAddress, administrativeArea: 'x'.repeat(161) },
    ].map(value => ({ detail: none(), deliveryAddress: value })),
  ]) expect(() => parseCourierDestination(invalid, reference)).toThrow('INVALID_COMPLETION_RESPONSE');
  for (const replayed of [false, true]) {
    const reply = { ...completed(), receipt: { ...completed().receipt, replayed } };
    expect(() => parseCourierCompletedDelivery({ ...reply, detail: { ...delivered, deliveryAddress } }, KEY, reference, POD)).toThrow();
    expect(() => parseCourierCompletedDelivery({ ...reply, receipt: { ...reply.receipt, deliveryAddress } }, KEY, reference, POD)).toThrow();
  }
});
it('rejects a late destination after losing the session and never falls back to another binding', async () => {
  const f = setup();
  const read = jest.fn(async () => {
    f.set({ ...f.snapshot(), status: 'UNAUTHENTICATED' });
    return { detail: none(), deliveryAddress };
  });
  Object.assign(f.api, { getCourierDestination: read });
  await expect(f.service.destination(f.load, { parcelId: POD, shipmentId: SHIPMENT })).rejects.toMatchObject({ status: 403 });
  expect(read).not.toHaveBeenCalled();
  await expect(f.service.destination(f.load, f.load.assignment.items[0].binding)).rejects.toMatchObject({ status: 401 });
  expect(read).toHaveBeenCalledTimes(1);
  expect(f.api.getCourierDeliveryCompletion).not.toHaveBeenCalled();
  f.service.dispose();
});
it('requires distinct server receipt identity, stable POD binding and genuine terminal version',()=>{
 expect(parseCourierPodReservation(reservation(),KEY).podId).toBe(POD);
 expect(parseCourierAcceptedPod(accepted(),KEY,POD).completionVersion).toBe(1);
 expect(parseCourierCompletedDelivery(completed(),KEY,reference,POD).detail.state).toBe('DELIVERED');
 for(const value of [{...reservation(),receipt:{...receipt(),operationId:KEY}},{...reservation(),receipt:receipt(PARCEL)},{...reservation(),expiresAt:'2026-12-06T11:00:00Z'},{...reservation(),receipt:{...receipt(),originalKey:KEY}}])expect(()=>parseCourierPodReservation(value,KEY)).toThrow();
 expect(()=>parseCourierAcceptedPod({...accepted(),podId:OP},KEY,POD)).toThrow();
 expect(()=>parseCourierCompletedDelivery({...completed(),detail:{...none(),acceptedPodId:POD}},KEY,reference,POD)).toThrow();
 expect(()=>parseCourierCompletedDelivery({...completed(),receipt:receipt(POD,2)},KEY,reference,POD)).toThrow();
});
it('writes exact owning reserve and explicit delivered bodies with original keys and completion If-Match',async()=>{
 const fetcher=jest.fn(async()=>response(reservation()));const api=createCourierNativeApiClient({baseUrl:'https://localhost:5743',fetchImpl:fetcher as typeof fetch});
 const content={mime:'image/jpeg' as const,bytes:4,sha256:'a'.repeat(64)};
 await api.reserveCourierPod!('native',reference,KEY,1,content);
 let call=fetcher.mock.calls[0] as unknown as [string,RequestInit];
 expect(call[0]).toBe(`https://localhost:5743/api/v1/courier/delivery-assignments/${ASSIGNMENT}/parcels/${PARCEL}/pod-reservations`);
 expect(JSON.parse(call[1].body as string)).toEqual({shipmentId:SHIPMENT,assignmentVersion:3,...content});
 expect(call[1]).toMatchObject({method:'POST',credentials:'omit',headers:{'Idempotency-Key':KEY,'If-Match':'"1"',Authorization:'Bearer native'}});
 fetcher.mockImplementationOnce(async()=>response(completed()));await api.completeCourierDelivery!('native',reference,KEY,1,{podId:POD,delivered:true});
 call=fetcher.mock.calls[1] as unknown as [string,RequestInit];
 expect(call[0]).toBe(`https://localhost:5743/api/v1/courier/delivery-assignments/${ASSIGNMENT}/parcels/${PARCEL}/delivered`);
 expect(JSON.parse(call[1].body as string)).toEqual({shipmentId:SHIPMENT,assignmentVersion:3,podId:POD,delivered:true});
 const count=fetcher.mock.calls.length;
 await expect(api.completeCourierDelivery!('native',reference,KEY,1,{podId:POD,delivered:false} as never)).rejects.toMatchObject({status:400});
 await expect(api.reserveCourierPod!('native',reference,KEY,1,{...content,bytes:5242881})).rejects.toMatchObject({status:400});expect(fetcher).toHaveBeenCalledTimes(count);
});
it('uploads bounded raw bytes with no invented query and erases only the temporary body on success and failure',async()=>{
 const source=new Uint8Array([255,216,255,217]);let sent:Uint8Array|undefined;
 const fetcher=jest.fn(async(_url:string,init?:RequestInit)=>{sent=new Uint8Array(init!.body as ArrayBuffer);expect([...sent]).toEqual([...source]);return response(accepted());});
 const api=createCourierNativeApiClient({baseUrl:'https://localhost:5743',fetchImpl:fetcher as typeof fetch});
 await api.uploadCourierPod!('native',reference,KEY,1,POD,'image/jpeg',source);
 expect(fetcher).toHaveBeenCalledWith(`https://localhost:5743/api/v1/courier/delivery-assignments/${ASSIGNMENT}/parcels/${PARCEL}/pod/${POD}`,expect.objectContaining({method:'PUT',credentials:'omit',headers:expect.objectContaining({'Content-Type':'image/jpeg','If-Match':'"1"','Idempotency-Key':KEY})}));
 expect([...sent!]).toEqual([0,0,0,0]);expect([...source]).toEqual([255,216,255,217]);
 fetcher.mockImplementationOnce(async(_url,init)=>{sent=new Uint8Array(init!.body as ArrayBuffer);throw new Error('connection lost');});
 await expect(api.uploadCourierPod!('native',reference,KEY,1,POD,'image/jpeg',source)).rejects.toThrow('connection lost');expect([...sent!]).toEqual([0,0,0,0]);expect([...source]).toEqual([255,216,255,217]);
});
it('rejects malformed successful write responses while retaining genuine source unavailable failures',async()=>{
 const fetcher=jest.fn(async()=>response({...accepted(),podId:OP}));const api=createCourierNativeApiClient({baseUrl:'https://localhost:5743',fetchImpl:fetcher as typeof fetch});
 await expect(api.uploadCourierPod!('native',reference,KEY,1,POD,'image/jpeg',new Uint8Array([1]))).rejects.toMatchObject({status:502,code:'INVALID_RESPONSE'});
 fetcher.mockImplementationOnce(async()=>response({code:'SOURCE_UNAVAILABLE'},503));await expect(api.reserveCourierPod!('native',reference,KEY,1,{mime:'image/png',bytes:4,sha256:'a'.repeat(64)})).rejects.toMatchObject({status:503});
});
