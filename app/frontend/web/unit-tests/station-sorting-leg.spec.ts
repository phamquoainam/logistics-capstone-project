import { test, expect } from '@playwright/test';
import { parseSortingItem, parseSortingLegItem, parseSortingLegPage, parseSortingLegResult, parseSortingLegHistory } from '../src/customer/station-sorting';

// Closed synthetic parser inputs, never actual transport/Receiving acceptance.
const id=(n:number)=>'10000000-0000-4000-8000-'+String(n).padStart(12,'0');
const site=id(1), stamp='2026-12-04T00:00:00Z';
const route={originSiteId:site,originSiteVersion:2,destinationSiteId:id(2),destinationCode:'FINAL-STATION',destinationSiteVersion:1,linkId:id(3),linkVersion:1,datasetVersion:'BOOKED-DATASET',serviceCode:'ROAD_STANDARD',originAreaCode:'AREA-B',destinationAreaCode:'AREA-B',effectiveFrom:stamp,effectiveTo:null};
const item=()=>({parcelId:id(4),shipmentId:id(5),barcode:'AP-P-'+id(4).replaceAll('-',''),siteId:site,stationCode:'CURRENT-HUB',handlingVersion:1,proposedRoute:route,currentDecision:null,readiness:'UNSORTED',canWrite:true});
const decision=()=>({id:id(6),parcelId:id(4),shipmentId:id(5),siteId:site,version:4,handlingVersion:1,bookingDatasetVersion:'BOOKED-DATASET',dropOffCode:'ORIGINAL-STATION',route,actorId:id(7),decidedAt:stamp,reason:'Next physical leg after Receiving',provenance:'LOCAL_TEST'});

test('current Hub leg retains opaque global baseline without a prior-site decision',()=>{
  const v=parseSortingLegItem({item:item(),expectedDecisionVersion:3},site,'CURRENT-HUB');
  expect(v.currentDecision).toBeNull();expect(v.expectedDecisionVersion).toBe(3);expect(v.proposedRoute.originAreaCode).toBe('AREA-B');
  expect(()=>parseSortingItem({item:item(),expectedDecisionVersion:3},site,'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
  expect(()=>parseSortingLegItem(item(),site,'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
});
test('current-site decision separates original drop-off from actual Hub and never resets its counter',()=>{
  const current={...item(),currentDecision:decision(),readiness:'READY'};
  expect(parseSortingLegItem({item:current,expectedDecisionVersion:4},site,'CURRENT-HUB').currentDecision?.dropOffCode).toBe('ORIGINAL-STATION');
  expect(()=>parseSortingItem(current,site,'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
  for(const baseline of [0,3,5,-1,Number.MAX_SAFE_INTEGER,1.5]) expect(()=>parseSortingLegItem({item:current,expectedDecisionVersion:baseline},site,'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
});
test('prior-site actor or reason, foreign parcel and invented custody cannot cross the new view',()=>{
  for(const bad of [
    {item:{...item(),currentDecision:{...decision(),siteId:id(99)},readiness:'STALE'},expectedDecisionVersion:4},
    {item:{...item(),previousActorId:id(99)},expectedDecisionVersion:3},
    {item:item(),expectedDecisionVersion:3,currentHolderId:id(99)},
    {item:{...item(),currentDecision:{...decision(),parcelId:id(99)},readiness:'READY'},expectedDecisionVersion:4},
    {item:{...item(),currentDecision:{...decision(),bookingDatasetVersion:'OTHER'},readiness:'READY'},expectedDecisionVersion:4},
  ])expect(()=>parseSortingLegItem(bad,site,'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
  expect(()=>parseSortingLegItem({item:item(),expectedDecisionVersion:3},id(99),'CURRENT-HUB')).toThrow('RESPONSE_INVALID');
});
test('versioned page retains exact barcode filter cursor and current-site binding',()=>{
  const page={siteId:site,items:[{item:item(),expectedDecisionVersion:3}],total:1,nextAfter:null};
  expect(parseSortingLegPage(page,site,'CURRENT-HUB',25,undefined,item().barcode).items[0].expectedDecisionVersion).toBe(3);
  expect(()=>parseSortingLegPage({...page,items:[...page.items,...page.items]},site,'CURRENT-HUB',25)).toThrow();
  expect(()=>parseSortingLegPage(page,site,'CURRENT-HUB',25,undefined,'AP-P-'+id(99).replaceAll('-',''))).toThrow();
});
test('receipt is bound to original key native actor and global expected version across recovery',()=>{
  const result={decision:decision(),receipt:{operationId:id(8),targetId:id(6),committedVersion:4,outcome:'COMMITTED',replayed:true}};
  expect(parseSortingLegResult(result,site,'CURRENT-HUB',id(8),id(7),id(4),3).receipt.replayed).toBe(true);
  for(const expected of [0,2,4])expect(()=>parseSortingLegResult(result,site,'CURRENT-HUB',id(8),id(7),id(4),expected)).toThrow();
  expect(()=>parseSortingLegResult(result,site,'CURRENT-HUB',id(99),id(7),id(4),3)).toThrow();
  expect(()=>parseSortingLegResult(result,site,'CURRENT-HUB',id(8),id(99),id(4),3)).toThrow();
});
test('history is current-site scoped and keeps descending immutable global versions',()=>{
  expect(parseSortingLegHistory({items:[decision()],nextBeforeVersion:null},site,'CURRENT-HUB',id(4),25).items[0].version).toBe(4);
  expect(()=>parseSortingLegHistory({items:[{...decision(),siteId:id(99)}],nextBeforeVersion:null},site,'CURRENT-HUB',id(4),25)).toThrow();
  expect(()=>parseSortingLegHistory({items:[decision(),decision()],nextBeforeVersion:null},site,'CURRENT-HUB',id(4),25)).toThrow();
});
