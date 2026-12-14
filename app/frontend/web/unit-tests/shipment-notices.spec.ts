import { test, expect } from '@playwright/test';
import { decodeNoticePage, decodeNoticeUnread, decodeNoticeCapability, decodeNoticeRead } from '../src/customer/shipment-notices';
import type { NoticeScope, ShipmentNotice } from '../src/customer/shipment-notices';
const account='10000000-0000-4000-8000-000000000001',org='10000000-0000-4000-8000-000000000002';
const personal: NoticeScope={ownerKind:'PERSONAL',accountId:account,organizationId:null},business: NoticeScope={ownerKind:'BUSINESS',accountId:account,organizationId:org};
const notice: ShipmentNotice={id:'10000000-0000-4000-8000-000000000003',shipmentId:'10000000-0000-4000-8000-000000000004',type:'HANDOVER',publishedAt:'2026-12-04T01:00:00.000001Z',readAt:null};
const page={items:[notice],page:0,size:20,hasNext:false};
const envelope=(scope:NoticeScope,field:string,value:unknown)=>({schemaVersion:'SHIPMENT_NOTICES_1',scope,[field]:value});
test('Personal and Business inbox decoding is bound to exact current actor and organization',()=>{
  for(const scope of [personal,business])expect(decodeNoticePage(envelope(scope,'notices',page),scope,0).items).toEqual([notice]);
  expect(()=>decodeNoticePage(envelope(business,'notices',page),personal,0)).toThrow();
  expect(()=>decodeNoticePage(envelope({...personal,accountId:org},'notices',page),personal,0)).toThrow();
  expect(()=>decodeNoticePage(envelope({...business,organizationId:account},'notices',page),business,0)).toThrow();
});
test('source readiness is distinct from a successful empty inbox or zero unread count',()=>{
  expect(decodeNoticeCapability(envelope(personal,'state','SOURCE_NOT_READY'),personal)).toBe('SOURCE_NOT_READY');
  expect(()=>decodeNoticeUnread(envelope(personal,'state','SOURCE_NOT_READY'),personal)).toThrow();
  expect(decodeNoticePage(envelope(personal,'notices',{...page,items:[]}),personal,0).items).toEqual([]);
  expect(decodeNoticeUnread(envelope(personal,'unread','0'),personal)).toBe('0');
});
test('private source payload, unknown types and extra envelope fields cannot enter the inbox',()=>{
  for(const item of [{...notice,sourceEventId:org},{...notice,pod:'private'},{...notice,phone:'private'},{...notice,type:'ASSIGNED'},{...notice,type:'ARRIVED'}])expect(()=>decodeNoticePage(envelope(personal,'notices',{...page,items:[item]}),personal,0)).toThrow();
  expect(()=>decodeNoticePage({...envelope(personal,'notices',page),internal:true},personal,0)).toThrow();
});
test('notice types must be scalar strings even when an array converts to an allowed name', () => {
  for (const scope of [personal, business]) {
    for (const type of ['HANDOVER', 'RECEIVING', 'DELIVERY_COMPLETED']) {
      const inbox = (value: unknown) => envelope(scope, 'notices', { ...page, items: [{ ...notice, type: value }] });
      expect(decodeNoticePage(inbox(type), scope, 0).items[0].type).toBe(type);
      for (const malformed of [[type], [[type]], null, { type }, true]) {
        expect(() => decodeNoticePage(inbox(malformed), scope, 0)).toThrow('NOTICE_RESPONSE_INVALID');
      }
    }
  }
});
test('paging, duplicate identity and unsupported response versions fail closed',()=>{
  for(const value of [{...page,size:50},{...page,page:1},{...page,hasNext:true},{...page,items:[notice,notice]}])expect(()=>decodeNoticePage(envelope(personal,'notices',value),personal,0)).toThrow();
  expect(()=>decodeNoticePage({...envelope(personal,'notices',page),schemaVersion:'UNKNOWN'},personal,0)).toThrow();
});
test('invalid calendar and sub-millisecond read timestamp rollback are rejected',()=>{
  for(const item of [{...notice,publishedAt:'2026-02-30T01:00:00Z'},{...notice,readAt:'2026-12-04T01:00:00.000000Z'},{...notice,publishedAt:'not-a-time'}])expect(()=>decodeNoticePage(envelope(personal,'notices',{...page,items:[item]}),personal,0)).toThrow();
});
test('unread count retains integer precision and rejects negative, padded or overflowing values',()=>{
  expect(decodeNoticeUnread(envelope(personal,'unread','9007199254740993'),personal)).toBe('9007199254740993');
  for(const value of ['01','-1','1.1','9223372036854775808',0,null])expect(()=>decodeNoticeUnread(envelope(personal,'unread',value),personal)).toThrow();
});
test('read acknowledgement must retain immutable binding and the first persisted read timestamp',()=>{
  const read={...notice,readAt:'2026-12-04T01:01:00Z'};
  expect(decodeNoticeRead(envelope(personal,'notice',read),personal,notice)).toEqual(read);
  for(const changed of [{...read,id:org},{...read,shipmentId:org},{...read,type:'RECEIVING'},{...read,publishedAt:'2026-12-04T01:00:01Z'},{...read,readAt:null}])expect(()=>decodeNoticeRead(envelope(personal,'notice',changed),personal,notice)).toThrow();
  expect(()=>decodeNoticeRead(envelope(personal,'notice',{...read,readAt:'2026-12-04T01:02:00Z'}),personal,read)).toThrow();
});
test('decoded notice metadata is copied and immutable rather than aliasing a mutable response',()=>{
  const mutable={...notice};const decoded=decodeNoticePage(envelope(personal,'notices',{...page,items:[mutable]}),personal,0);mutable.type='RECEIVING';
  expect(decoded.items[0].type).toBe('HANDOVER');expect(Object.isFrozen(decoded.items)).toBe(true);expect(Object.isFrozen(decoded.items[0])).toBe(true);
});
