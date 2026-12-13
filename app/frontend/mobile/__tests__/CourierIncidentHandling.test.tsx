import React from 'react';
import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import { CourierApiError, createCourierNativeApiClient, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierIncidentService } from '../src/features/incidents/courierIncidentService';
import { CourierIncidentPanel } from '../src/features/incidents/CourierIncidentPanel';
import { incidentTripFromContext, type CourierIncidentContextPage } from '../src/features/incidents/courierIncidentContexts';
import { ExpoCourierIncidentStore, validPendingCourierIncident } from '../src/platform/secure-storage/courierIncidentStorage';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import {
  parseCourierIncidentHistory2, parseCourierIncidentOwnHandling, parseCourierIncidentReport2,
  parseCourierIncidentResult2, type CourierIncidentOwnHandling, type CourierIncidentReport2,
} from '../src/features/incidents/courierIncidentHandling';
import { parseCourierIncidentReport } from '../src/features/incidents/courierLinehaulIncidents';

const mockSecure = new Map<string, string>();
jest.mock('expo-secure-store', () => ({ isAvailableAsync: jest.fn(async () => true),
  getItemAsync: jest.fn(async (key: string) => mockSecure.get(key) ?? null),
  setItemAsync: jest.fn(async (key: string, value: string) => { mockSecure.set(key, value); }),
  deleteItemAsync: jest.fn(async (key: string) => { mockSecure.delete(key); }), WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'DEVICE_ONLY' }));
beforeEach(() => { mockSecure.clear(); jest.clearAllMocks(); });

const id = (n: string) => `${n.repeat(8)}-${n.repeat(4)}-4${n.repeat(3)}-8${n.repeat(3)}-${n.repeat(12)}`;
const ACCOUNT=id('1'), TRIP=id('2'), ASSIGNMENT=id('3'), ORIGIN=id('4'), REPORT=id('5'), CASE=id('6'), KEY=id('7'), OP=id('8');
const WHEN='2026-12-09T04:00:00.123456789Z';
const binding={tripId:TRIP,assignmentId:ASSIGNMENT,assignmentVersion:2,accountId:ACCOUNT};
function report(): CourierIncidentReport2 {
  return {schemaVersion:'LINEHAUL_INCIDENT_REPORT_2',reportId:REPORT,tripId:TRIP,tripVersionAtReport:4,
    assignmentId:ASSIGNMENT,assignmentVersion:2,reportSequence:1,type:'INCIDENT',reason:'Synthetic explicit Driver declaration',
    declarationKind:'DRIVER_REPORTED',reporterAccountId:ACCOUNT,reportedAt:WHEN,
    evidence:{manifestId:id('9'),manifestVersion:1,sealId:id('a'),lifecycleState:'ASSIGNED',handoverId:null,departureEventId:null,arrivalEventId:null},
    handlingPolicyStatus:'CONFIGURED',handlingAtReport:{caseId:CASE,policyVersion:1,policyProfile:'CUR06_LOCAL_V1',
      ackDueAt:'2026-12-09T04:15:00.123456789Z',resolutionDueAt:'2026-12-09T06:00:00.123456789Z',initialQueueSiteId:ORIGIN}};
}
const receipt=()=>({operationId:OP,targetId:REPORT,operation:'LINEHAUL_INCIDENT_REPORT' as const,committedVersion:1 as const,outcome:'COMMITTED' as const,replayed:false});
function status(): CourierIncidentOwnHandling {
  const r=report();if(r.handlingPolicyStatus!=='CONFIGURED')throw Error();
  return {schemaVersion:'LINEHAUL_INCIDENT_OWN_HANDLING_2',reportId:REPORT,caseId:CASE,policyVersion:1,
    state:'NEW',version:1,ackDueAt:r.handlingAtReport.ackDueAt,resolutionDueAt:r.handlingAtReport.resolutionDueAt,firstAcknowledgedAt:null,updatedAt:WHEN};
}
it('keeps the configured immutable report/receipt separate from later minimal handling status',()=>{
  const original=JSON.stringify(report());
  const result=parseCourierIncidentResult2({report:report(),receipt:receipt()},KEY,binding);
  expect(result.report.schemaVersion).toBe('LINEHAUL_INCIDENT_REPORT_2');
  const acknowledged={...status(),state:'ACKNOWLEDGED',version:2,firstAcknowledgedAt:'2026-12-09T04:01:00Z',updatedAt:'2026-12-09T04:01:00Z'};
  const current=parseCourierIncidentOwnHandling(acknowledged,result.report);
  expect(current.state).toBe('ACKNOWLEDGED');expect(JSON.stringify(result.report)).toBe(original);
  expect(result.receipt).toEqual(receipt());expect(()=>parseCourierIncidentReport(report(),binding)).toThrow();
});
it('accepts only an explicit null NOT_CONFIGURED legacy projection without inventing a case',()=>{
  const legacy={...report(),handlingPolicyStatus:'NOT_CONFIGURED',handlingAtReport:null};
  expect(parseCourierIncidentReport2(legacy,binding).handlingAtReport).toBeNull();
  expect(()=>parseCourierIncidentOwnHandling(status(),parseCourierIncidentReport2(legacy,binding))).toThrow();
  for(const value of [{...legacy,handlingAtReport:report().handlingAtReport},{...report(),handlingAtReport:null}])
    expect(()=>parseCourierIncidentReport2(value,binding)).toThrow();
});
it('rejects foreign bindings, mixed v1 records, leaked Ops fields and altered report receipts',()=>{
  for(const value of [{...report(),reporterAccountId:ORIGIN},{...report(),assignmentVersion:3},
    {...report(),reason:' hidden '},{...report(),actorId:ACCOUNT},{...report(),handlingAtReport:{...report().handlingAtReport,reason:'private Ops note'}}])
    expect(()=>parseCourierIncidentReport2(value,binding)).toThrow();
  for(const bad of [{...receipt(),targetId:TRIP},{...receipt(),committedVersion:4},{...receipt(),operationId:KEY}])
    expect(()=>parseCourierIncidentResult2({report:report(),receipt:bad},KEY,binding)).toThrow();
  expect(()=>parseCourierIncidentHistory2({schemaVersion:'LINEHAUL_INCIDENT_HISTORY_2',tripId:TRIP,
    items:[{...report(),schemaVersion:'LINEHAUL_INCIDENT_REPORT_1'}],total:1,nextAfterSequence:null},TRIP,25,undefined,binding)).toThrow();
});
it('requires exact standard deadlines and distinguishes the accepted component-only boundary profile',()=>{
  const at=report().handlingAtReport!;
  for(const change of [{ackDueAt:'2026-12-09T04:00:02.123456789Z'},{policyProfile:'unknown'},{initialQueueSiteId:null},{policyVersion:0}])
    expect(()=>parseCourierIncidentReport2({...report(),handlingAtReport:{...at,...change}},binding)).toThrow();
  const component={...report(),handlingAtReport:{...at,policyProfile:'CUR06_COMPONENT_V1',ackDueAt:'2026-12-09T04:00:02.123456789Z',resolutionDueAt:'2026-12-09T04:00:05.123456789Z'}};
  expect(parseCourierIncidentReport2(component,binding).handlingAtReport?.policyProfile).toBe('CUR06_COMPONENT_V1');
});
it('rejects incomplete/duplicate history instead of converting an unavailable source into an empty page',()=>{
  const page={schemaVersion:'LINEHAUL_INCIDENT_HISTORY_2',tripId:TRIP,items:[report()],total:1,nextAfterSequence:null};
  expect(parseCourierIncidentHistory2(page,TRIP,25,undefined,binding).items).toHaveLength(1);
  for(const value of [{...page,items:[]},{...page,items:[report(),report()],total:2},{...page,nextAfterSequence:1}])
    expect(()=>parseCourierIncidentHistory2(value,TRIP,25,undefined,binding)).toThrow();
});
it('binds minimal current status to original policy/case/deadlines and refuses Ops disclosure',()=>{
  for(const change of [{reportId:TRIP},{caseId:ORIGIN},{policyVersion:2},{ackDueAt:'2026-12-09T05:00:00Z'},
    {reason:'private note'},{actorId:ACCOUNT},{queueSiteId:ORIGIN},{updatedAt:'2026-12-09T03:59:59Z'},
    {state:'ACKNOWLEDGED',version:2},{state:'RESOLVED',version:3}])
    expect(()=>parseCourierIncidentOwnHandling({...status(),...change},report())).toThrow();
});
it('preserves first actual ACK through escalation and rejects stale or terminal status regressions',()=>{
  const first=parseCourierIncidentOwnHandling({...status(),state:'ACKNOWLEDGED',version:2,
    firstAcknowledgedAt:'2026-12-09T04:01:00Z',updatedAt:'2026-12-09T04:01:00Z'},report());
  const escalated=parseCourierIncidentOwnHandling({...first,state:'ESCALATED',version:3,updatedAt:'2026-12-09T04:02:00Z'},report(),first);
  expect(escalated.firstAcknowledgedAt).toBe(first.firstAcknowledgedAt);
  for(const change of [{version:1},{firstAcknowledgedAt:null},{firstAcknowledgedAt:'2026-12-09T04:02:00Z'},
    {version:2,state:'ESCALATED'},{updatedAt:'2026-12-09T04:00:00Z'}])
    expect(()=>parseCourierIncidentOwnHandling({...escalated,...change},report(),first)).toThrow();
  const resolved=parseCourierIncidentOwnHandling({...escalated,state:'RESOLVED',version:5,updatedAt:'2026-12-09T04:03:00Z'},report(),escalated);
  expect(()=>parseCourierIncidentOwnHandling({...resolved,state:'ACKNOWLEDGED',version:6},report(),resolved)).toThrow();
});
const input=()=>({assignmentId:ASSIGNMENT,assignmentVersion:2,type:'INCIDENT' as const,reason:report().reason});
const result=()=>({report:report(),receipt:receipt()});
function legacyResult() {
  const common:Record<string,unknown>={...report(),schemaVersion:'LINEHAUL_INCIDENT_REPORT_1',handlingPolicyStatus:'NOT_CONFIGURED'};delete common.handlingAtReport;
  return {report:parseCourierIncidentReport(common),receipt:receipt()};
}
function fixture(handlingV2=true) {
  const context={schemaVersion:'LINEHAUL_INCIDENT_CONTEXT_1' as const,tripId:TRIP,tripCode:`AP-T-${TRIP.replace(/-/g,'')}`,
    tripVersion:4,lifecycleState:'ASSIGNED' as const,driverId:ACCOUNT,assignmentId:ASSIGNMENT,assignmentVersion:2,
    originSiteId:ORIGIN,destinationSiteId:id('b'),manifestId:id('9'),manifestVersion:1,sealId:id('a')};
  const trip=incidentTripFromContext(context),store=new ExpoCourierIncidentStore();
  let snapshot:CourierAuthSnapshot={status:'AUTHENTICATED',accountId:ACCOUNT,subject:{accountId:ACCOUNT,displayName:'Synthetic Driver',securityVersion:1},
    sites:[ORIGIN,id('b')].map(siteId=>({id:siteId,code:'SITE',name:'Synthetic Site',type:'STATION' as const,version:1})),notice:null};
  const listeners=new Set<(value:CourierAuthSnapshot)=>void>();
  const session={getSnapshot:()=>snapshot,subscribe:(listener:(value:CourierAuthSnapshot)=>void)=>{listeners.add(listener);return()=>{listeners.delete(listener);};},
    runAuthenticated:async<T,>(work:(token:string)=>Promise<T>)=>work('native-fixture')};
  const api={origin:'https://localhost:5443',
    getCourierIncidentTripContexts:jest.fn(async(): Promise<CourierIncidentContextPage> =>({schemaVersion:'LINEHAUL_INCIDENT_CONTEXT_PAGE_1' as const,availability:'AVAILABLE' as const,items:[context],nextAfter:null})),
    getCourierIncidentHistory:jest.fn(async()=>({schemaVersion:'LINEHAUL_INCIDENT_HISTORY_1' as const,tripId:TRIP,items:[],total:0,nextAfterSequence:null})),
    getCourierIncidentHistory2:jest.fn(async()=>({schemaVersion:'LINEHAUL_INCIDENT_HISTORY_2' as const,tripId:TRIP,items:[report()],total:1,nextAfterSequence:null})),
    reportCourierIncident:jest.fn(async()=>legacyResult()),reportCourierIncident2:jest.fn(async()=>result()),
    getCourierIncidentCommand:jest.fn(async()=>legacyResult()),getCourierIncidentCommand2:jest.fn(async()=>result()),
    getCourierIncidentHandling:jest.fn(async()=>status())};
  const key=jest.fn(()=>KEY),build=(v2=handlingV2)=>new CourierIncidentService(api as unknown as CourierNativeApiClient,session,store,api.origin,key,v2);
  return {trip,store,api,key,context,build,service:build(),set:(value:Partial<CourierAuthSnapshot>)=>{snapshot={...snapshot,...value};listeners.forEach(listener=>listener(snapshot));}};
}
it('uses explicit v2 query selection while preserving the four-field POST, original key/iN and native isolation',async()=>{
  const fetcher=jest.fn(async(url:string)=>new Response(JSON.stringify(url.includes('/handling?')?status():url.includes('limit=')
    ?{schemaVersion:'LINEHAUL_INCIDENT_HISTORY_2',tripId:TRIP,items:[report()],total:1,nextAfterSequence:null}:result()),{status:200}));
  const api=createCourierNativeApiClient({baseUrl:'https://localhost:5443',fetchImpl:fetcher as unknown as typeof fetch});
  await api.reportCourierIncident2!('native-fixture',TRIP,KEY,4,input());
  const [url,request]=fetcher.mock.calls[0] as unknown as [string,RequestInit];
  expect(url).toBe(`https://localhost:5443/api/v1/courier/trips/${TRIP}/incidents?view=INCIDENT_HANDLING_2`);
  expect(JSON.parse(String(request.body))).toEqual(input());expect(Object.keys(JSON.parse(String(request.body)))).toHaveLength(4);
  expect(request).toMatchObject({method:'POST',credentials:'omit',headers:{Authorization:'Bearer native-fixture','Idempotency-Key':KEY,'If-Match':'"i4"','Cache-Control':'no-store'}});
  await api.getCourierIncidentCommand2!('native-fixture',KEY);
  await api.getCourierIncidentHistory2!('native-fixture',TRIP,{limit:25});
  await api.getCourierIncidentHandling!('native-fixture',TRIP,report());
  expect(fetcher.mock.calls.slice(1).map(call=>String(call[0]))).toEqual([
    `https://localhost:5443/api/v1/courier/incident-commands/${KEY}?view=INCIDENT_HANDLING_2`,
    `https://localhost:5443/api/v1/courier/trips/${TRIP}/incidents?view=INCIDENT_HANDLING_2&limit=25`,
    `https://localhost:5443/api/v1/courier/trips/${TRIP}/incidents/${REPORT}/handling?view=INCIDENT_HANDLING_2`]);
});
it('records the v2 wire view before dispatch and never falls back to a fresh v1 write on unavailability',async()=>{
  const f=fixture();f.api.reportCourierIncident2.mockImplementation(async()=>{expect(await f.store.getPending()).toMatchObject({schemaVersion:'LINEHAUL_INCIDENT_PENDING_2',view:'INCIDENT_HANDLING_2',originalKey:KEY,input:input()});throw new CourierApiError({status:503,code:'TRANSFER_UNAVAILABLE'});});
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toMatchObject({status:503});
  expect(f.api.reportCourierIncident).not.toHaveBeenCalled();expect(await f.store.getPending()).not.toBeNull();expect(f.key).toHaveBeenCalledTimes(1);
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('INCIDENT_PENDING_MUST_BE_RECOVERED');
});
it('keeps the exact saved v2 key/input/version across restart, unknown404, fresh scope and explicit retry',async()=>{
  const f=fixture();f.api.reportCourierIncident2.mockRejectedValueOnce(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');
  const saved=JSON.stringify(await f.store.getPending());f.service.dispose();const restarted=f.build();
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  f.api.reportCourierIncident2.mockImplementation(async()=>{expect(JSON.stringify(await f.store.getPending())).toBe(saved);return result();});
  await expect(restarted.retry(f.trip, (await f.store.getPending())!)).resolves.toMatchObject({report:{reportId:REPORT}});
  expect(f.api.reportCourierIncident2).toHaveBeenLastCalledWith('native-fixture',TRIP,KEY,4,input());
  expect(f.api.getCourierIncidentTripContexts).toHaveBeenCalledTimes(1);expect(f.api.getCourierIncidentHistory2).toHaveBeenCalledTimes(1);
  expect(f.api.getCourierIncidentCommand).not.toHaveBeenCalled();expect(f.key).toHaveBeenCalledTimes(1);expect(await f.store.getPending()).toBeNull();
});
it('retains an unknown original v1 request during v2 upgrade and refuses protocol migration/new POST',async()=>{
  const f=fixture(false);f.api.reportCourierIncident.mockRejectedValue(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');const saved=JSON.stringify(await f.store.getPending());
  f.api.getCourierIncidentCommand.mockRejectedValue(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  const upgraded=f.build(true);await expect(upgraded.retry(f.trip, (await f.store.getPending())!)).rejects.toThrow('INCIDENT_PENDING_VERSION_MISMATCH');
  expect(JSON.stringify(await f.store.getPending())).toBe(saved);expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1);
  expect(f.api.getCourierIncidentCommand2).not.toHaveBeenCalled();expect(f.key).toHaveBeenCalledTimes(1);
  f.api.getCourierIncidentCommand.mockResolvedValue(legacyResult());await expect(upgraded.reconcile(f.trip, (await f.store.getPending())!)).resolves.toMatchObject({report:{schemaVersion:'LINEHAUL_INCIDENT_REPORT_1'}});
  expect(await f.store.getPending()).toBeNull();
});
it('retains v2 intent when disabling v2 and rejects corrupt/unknown journal protocols without deletion',async()=>{
  const f=fixture();f.api.reportCourierIncident2.mockRejectedValue(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');const original=await f.store.getPending();
  expect(validPendingCourierIncident(original)).toBe(true);
  for(const change of [{view:'INCIDENT_REPORT_1'},{schemaVersion:'LINEHAUL_INCIDENT_PENDING_3'},{policyVersion:1}])expect(validPendingCourierIncident({...original,...change})).toBe(false);
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  await expect(f.build(false).retry(f.trip, (await f.store.getPending())!)).rejects.toThrow('INCIDENT_PENDING_VERSION_MISMATCH');
  expect(await f.store.getPending()).toEqual(original);expect(f.api.reportCourierIncident).not.toHaveBeenCalled();
});
it('keeps mutable-status reads scoped and drops an in-flight result after session authority changes',async()=>{
  const f=fixture();let complete!:(value:CourierIncidentOwnHandling)=>void;
  f.api.getCourierIncidentHandling.mockImplementation(()=>new Promise(resolve=>{complete=resolve;}));
  const read=f.service.handling(f.trip,report());await waitFor(()=>expect(f.api.getCourierIncidentHandling).toHaveBeenCalled());
  f.set({subject:{accountId:ACCOUNT,displayName:'Synthetic Driver',securityVersion:2}});complete(status());
  await expect(read).rejects.toMatchObject({status:401});expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
});
it('shows immutable server deadlines and reads minimal current status only on explicit request',async()=>{
  const f=fixture();f.api.getCourierIncidentHandling.mockResolvedValue({...status(),state:'ACKNOWLEDGED',version:2,firstAcknowledgedAt:'2026-12-09T04:01:00Z',updatedAt:'2026-12-09T04:01:00Z'});
  const ui=await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Xem trạng thái xử lý')).toBeTruthy());expect(f.api.getCourierIncidentHandling).not.toHaveBeenCalled();
  expect(ui.getByText(/Tiếp nhận xử lý \(UTC\):/)).toBeTruthy();await fireEvent.press(ui.getByText('Xem trạng thái xử lý'));
  await waitFor(()=>expect(ui.getByText('Đã tiếp nhận xử lý')).toBeTruthy());expect(ui.getByText(/Tiếp nhận đầu tiên/)).toBeTruthy();
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  f.api.getCourierIncidentHandling.mockRejectedValueOnce(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  await act(async()=>{await fireEvent.press(ui.getByText('Làm mới trạng thái xử lý'));});
  await waitFor(()=>expect(ui.queryByText(report().reason)).toBeNull());expect(ui.queryByText('Đã tiếp nhận xử lý')).toBeNull();
});
it('retains the last verified ACK across unavailability and refuses an older subsequent status',async()=>{
  const f=fixture();f.api.getCourierIncidentHandling.mockResolvedValueOnce({...status(),state:'ACKNOWLEDGED',version:2,firstAcknowledgedAt:'2026-12-09T04:01:00Z',updatedAt:'2026-12-09T04:01:00Z'});
  const ui=await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Xem trạng thái xử lý')).toBeTruthy());await fireEvent.press(ui.getByText('Xem trạng thái xử lý'));
  await waitFor(()=>expect(ui.getByText('Đã tiếp nhận xử lý')).toBeTruthy());
  f.api.getCourierIncidentHandling.mockRejectedValueOnce(new CourierApiError({status:503,code:'TRANSFER_UNAVAILABLE'}));
  await fireEvent.press(ui.getByText('Làm mới trạng thái xử lý'));await waitFor(()=>expect(ui.queryByText('Đã tiếp nhận xử lý')).toBeNull());
  f.api.getCourierIncidentHandling.mockResolvedValueOnce(status());await fireEvent.press(ui.getByText('Xem trạng thái xử lý'));
  await waitFor(()=>expect(f.api.getCourierIncidentHandling).toHaveBeenCalledTimes(3));expect(ui.queryByText('Chờ tiếp nhận')).toBeNull();
  expect(ui.getByText(report().reason)).toBeTruthy();
});
it('refuses private Ops note/actor fields in current-status UI without disclosing their values',async()=>{
  const f=fixture();f.api.getCourierIncidentHandling.mockImplementation(async()=>({...status(),reason:'PRIVATE_OPS_NOTE',actorId:ORIGIN}));
  const ui=await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Xem trạng thái xử lý')).toBeTruthy());await fireEvent.press(ui.getByText('Xem trạng thái xử lý'));
  await waitFor(()=>expect(f.api.getCourierIncidentHandling).toHaveBeenCalledTimes(1));
  expect(ui.queryByText('PRIVATE_OPS_NOTE')).toBeNull();expect(ui.queryByText('Chờ tiếp nhận')).toBeNull();
});
it('exposes original-result lookup but disables resend/new declaration for a pending different wire view',async()=>{
  const f=fixture(false);f.api.reportCourierIncident.mockRejectedValue(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');
  const ui=await render(<CourierIncidentPanel service={f.build(true)} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Kiểm tra kết quả báo cáo đã lưu')).toBeTruthy());
  expect(ui.getByText(/Yêu cầu đã lưu thuộc chế độ báo cáo khác/)).toBeTruthy();
  await fireEvent.press(ui.getByText('Gửi lại đúng báo cáo đã lưu'));
  expect(f.api.getCourierIncidentCommand).not.toHaveBeenCalled();expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  expect(ui.queryByTestId('incident-submit')).toBeNull();expect(await f.store.getPending()).toMatchObject({schemaVersion:'LINEHAUL_INCIDENT_PENDING_1',originalKey:KEY});
});
it('keeps authenticated context and the original intent visible after an unknown original result404',async()=>{
  const f=fixture();f.api.reportCourierIncident2.mockRejectedValue(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');const saved=JSON.stringify(await f.store.getPending());
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  const ui=await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Kiểm tra kết quả báo cáo đã lưu')).toBeTruthy());
  await fireEvent.press(ui.getByText('Kiểm tra kết quả báo cáo đã lưu'));
  await waitFor(()=>expect(ui.getByText(/Chưa tìm thấy kết quả yêu cầu gốc/)).toBeTruthy());
  expect(ui.getByText('Gửi lại đúng báo cáo đã lưu')).toBeTruthy();expect(ui.getByText(report().reason)).toBeTruthy();
  expect(JSON.stringify(await f.store.getPending())).toBe(saved);expect(f.api.reportCourierIncident2).toHaveBeenCalledTimes(1);expect(f.key).toHaveBeenCalledTimes(1);
});
it.each([403,404,503])('hides private context rather than declaring an unknown result when fresh scope is unavailable/denied %i',async code=>{
  const f=fixture();f.api.reportCourierIncident2.mockRejectedValue(new Error('network'));
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toThrow('network');const saved=JSON.stringify(await f.store.getPending());
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({status:404,code:'RESOURCE_NOT_FOUND'}));
  f.api.getCourierIncidentTripContexts.mockRejectedValue(new CourierApiError({status:code,code:'TRANSFER_UNAVAILABLE'}));
  const ui=await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await waitFor(()=>expect(ui.getByText('Kiểm tra kết quả báo cáo đã lưu')).toBeTruthy());await fireEvent.press(ui.getByText('Kiểm tra kết quả báo cáo đã lưu'));
  await waitFor(()=>expect(ui.queryByText(report().reason)).toBeNull());expect(ui.queryByText(/Chưa tìm thấy kết quả yêu cầu gốc/)).toBeNull();
  expect(JSON.stringify(await f.store.getPending())).toBe(saved);expect(f.api.reportCourierIncident2).toHaveBeenCalledTimes(1);expect(f.key).toHaveBeenCalledTimes(1);
});
it('does not accept a fresh v2 response without its required genuine handling case',async()=>{
  const f=fixture();f.api.reportCourierIncident2.mockResolvedValue({...result(),report:{...report(),handlingPolicyStatus:'NOT_CONFIGURED',handlingAtReport:null}});
  await expect(f.service.report(f.trip,'INCIDENT',report().reason)).rejects.toMatchObject({status:502});
  expect(await f.store.getPending()).toMatchObject({schemaVersion:'LINEHAUL_INCIDENT_PENDING_2',originalKey:KEY});
  expect(f.api.reportCourierIncident).not.toHaveBeenCalled();
});

async function unresolvedReport() {
  const f = fixture();
  f.api.reportCourierIncident2.mockRejectedValueOnce(new Error('lost'));
  await expect(f.service.report(f.trip, 'INCIDENT', report().reason)).rejects.toThrow('lost');
  f.api.reportCourierIncident2.mockClear();
  const saved = (await f.store.getPending())!;
  const replacement = { ...saved, originalKey: id('d'), input: { ...saved.input, reason: 'Later report' } };
  const change = (next = replacement) => {
    const [slot] = Array.from(mockSecure.keys());
    mockSecure.set(slot, JSON.stringify(next));
  };
  return { ...f, saved, replacement, change };
}
it.each(['Gửi lại đúng báo cáo đã lưu', 'Kiểm tra kết quả báo cáo đã lưu'])(
  'refuses a different pending report on the same Trip for %s', async action => {
    const f = await unresolvedReport();
    f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
    const ui = await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
    const button = await ui.findByText(action);
    f.change();
    await fireEvent.press(button);
    expect(f.api.getCourierIncidentCommand2).not.toHaveBeenCalled();
    expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
    expect(await f.store.getPending()).toEqual(f.replacement);
    expect(ui.getByText(/Báo cáo đang chờ đã thay đổi/)).toBeTruthy();
    expect(ui.queryByText('Gửi lại đúng báo cáo đã lưu')).toBeNull();
    await fireEvent.press(ui.getByText('Làm mới báo cáo chuyến'));
    expect(await ui.findByText('Gửi lại đúng báo cáo đã lưu')).toBeTruthy();
    expect(f.api.getCourierIncidentCommand2).not.toHaveBeenCalled();
  });
it.each(['key', 'reason', 'version', 'removed'])('rechecks the pending %s after fresh own history before POST', async field => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  const history = await f.api.getCourierIncidentHistory2();
  f.api.getCourierIncidentHistory2.mockImplementationOnce(async () => {
    if (field === 'removed') mockSecure.clear();
    else if (field === 'reason') f.change({ ...f.saved, input: f.replacement.input });
    else if (field === 'version') f.change({ ...f.saved, tripVersion: 5 });
    else f.change({ ...f.saved, originalKey: f.replacement.originalKey });
    return history;
  });
  await expect(f.service.retry(f.trip, f.saved)).rejects.toThrow('INCIDENT_PENDING_CHANGED');
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  expect(f.key).toHaveBeenCalledTimes(1);
  expect(await f.store.getPending()).not.toEqual(f.saved);
});
it('does not erase a subsequent report on arrival of the old authoritative receipt', async () => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentCommand2.mockImplementationOnce(async () => { f.change(); return result(); });
  await expect(f.service.reconcile(f.trip, f.saved)).rejects.toThrow('INCIDENT_PENDING_CHANGED');
  expect(await f.store.getPending()).toEqual(f.replacement);
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
});
it('serializes first writes across two mounts sharing the incident slot, including after a rejected write', async () => {
  const f = await unresolvedReport(), second = new ExpoCourierIncidentStore();
  await expect(second.setPending(f.replacement)).rejects.toThrow('INCIDENT_PENDING_MUST_BE_RECOVERED');
  await second.clearPending(f.saved);
  const writes = await Promise.allSettled([f.store.setPending(f.saved), second.setPending(f.replacement)]);
  expect(writes.map(item => item.status)).toEqual(['fulfilled', 'rejected']);
  await expect(second.clearPending(f.replacement)).rejects.toThrow('INCIDENT_PENDING_CHANGED');
  expect(await f.store.getPending()).toEqual(f.saved);
});
it('hides private history after unavailable fresh context during resend as well as during lookup', async () => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  f.api.getCourierIncidentTripContexts.mockRejectedValue(new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' }));
  const ui = await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await fireEvent.press(await ui.findByText('Gửi lại đúng báo cáo đã lưu'));
  expect(f.api.getCourierIncidentTripContexts).toHaveBeenCalledTimes(1);
  expect(ui.queryByText(report().reason)).toBeNull();
  expect(ui.queryByText('Gửi lại đúng báo cáo đã lưu')).toBeNull();
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toEqual(f.saved);
});
it('keeps only authorized original lookup after RECEIVED, including a trip that closes during recovery', async () => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentCommand2.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  f.api.getCourierIncidentTripContexts.mockImplementationOnce(async () => ({
    schemaVersion: 'LINEHAUL_INCIDENT_CONTEXT_PAGE_1', availability: 'AVAILABLE',
    items: [{ ...f.context, lifecycleState: 'RECEIVED', tripVersion: 8 }], nextAfter: null,
  }));
  await expect(f.service.retry(f.trip, f.saved)).rejects.toMatchObject({ status: 409 });
  expect(await f.store.getPending()).toEqual(f.saved);
  const ui = await render(<CourierIncidentPanel service={f.service} trip={{ ...f.trip, state: 'RECEIVED', version: 8 }}/>);
  expect(await ui.findByRole('button', { name: 'Gửi lại đúng báo cáo đã lưu' })).toBeDisabled();
  await fireEvent.press(ui.getByText('Kiểm tra kết quả báo cáo đã lưu'));
  await waitFor(() => expect(ui.getByText(/Đã ghi nhận báo cáo/)).toBeTruthy());
  expect(f.api.getCourierIncidentCommand2).toHaveBeenLastCalledWith('native-fixture', KEY);
  expect(await f.store.getPending()).toBeNull();
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
});
it('withholds local report metadata and actions until own history is readable', async () => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentHistory2.mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' }));
  const ui = await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await ui.findByRole('alert');
  expect(ui.queryByText(/Có báo cáo cần kiểm tra kết quả/)).toBeNull();
  expect(ui.queryByText('Gửi lại đúng báo cáo đã lưu')).toBeNull();
  await fireEvent.press(ui.getByText('Làm mới báo cáo chuyến'));
  expect(await ui.findByText(/Có báo cáo cần kiểm tra kết quả.*Báo sự cố.*Phiên bản chuyến 4/)).toBeTruthy();
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toEqual(f.saved);
});
it('checks the slot again when the read-only original lookup returns unknown after a changed history read', async () => {
  const f = await unresolvedReport();
  f.api.getCourierIncidentCommand2.mockRejectedValue(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  const history = await f.api.getCourierIncidentHistory2();
  f.api.getCourierIncidentHistory2.mockImplementationOnce(async () => { f.change(); return history; });
  await expect(f.service.reconcile(f.trip, f.saved)).rejects.toThrow('INCIDENT_PENDING_CHANGED');
  expect(f.api.reportCourierIncident2).not.toHaveBeenCalled();
  expect(await f.store.getPending()).toEqual(f.replacement);
});
