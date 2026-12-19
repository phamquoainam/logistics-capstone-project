import { digest } from 'expo-crypto';
import { ExpoCourierPodUploadFiles } from '../src/platform/evidence/courierPodUploadFiles';
import type { CapturedPodPhoto } from '../src/features/delivery/courierPodPhoto';

type MockCrypto = {createHash(algorithm:string):{update(bytes:Uint8Array):{digest():Uint8Array}}};
const mockRoot='file:///private/cache/courier-pod-upload-v1',mockFiles=new Map<string,Uint8Array>(),mockDeleted:string[]=[];
jest.mock('expo-file-system',()=>{
 class MockFile {
  readonly uri:string;
  constructor(...parts:({uri:string}|string)[]){this.uri=parts.map(part=>typeof part==='string'?part:part.uri).join('/');}
  get name(){return this.uri.split('/').at(-1)!;}get exists(){return mockFiles.has(this.uri);}get size(){return mockFiles.get(this.uri)!.length;}
  create(){if(this.exists)throw new Error('exists');mockFiles.set(this.uri,new Uint8Array());}
  write(bytes:Uint8Array){mockFiles.set(this.uri,new Uint8Array(bytes));}
  async bytes(){return new Uint8Array(mockFiles.get(this.uri)!);}
  delete(){mockFiles.delete(this.uri);mockDeleted.push(this.uri);}
 }
 return{Paths:{cache:{uri:'file:///private/cache'}},File:MockFile,Directory:class{readonly uri:string;constructor(...parts:({uri:string}|string)[]){this.uri=parts.map(part=>typeof part==='string'?part:part.uri).join('/');}get exists(){return true;}create(){}list(){return [...mockFiles.keys()].filter(key=>key.startsWith(this.uri+'/')&&!key.slice(this.uri.length+1).includes('/')).map(key=>new MockFile(key));}}};
});
jest.mock('expo-crypto',()=>({CryptoDigestAlgorithm:{SHA256:'SHA-256'},digest:jest.fn(async(_algorithm:string,bytes:Uint8Array)=>{const crypto=jest.requireActual<MockCrypto>('node:crypto');return new Uint8Array(crypto.createHash('sha256').update(bytes).digest()).buffer;})}));
const ID='11111111-1111-4111-8111-111111111111',OTHER='22222222-2222-4222-8222-222222222222';
const PNG=new Uint8Array([137,80,78,71,13,10,26,10]);
const meta={mime:'image/png' as const,bytes:PNG.length,sha256:'4c4b6a3be1314ab86138bef4314dde022e6009609d8689a2c8f8631802d20dab6'};
const photo=()=>({withBytes:async<T,>(work:(bytes:Uint8Array)=>Promise<T>)=>{const copy=new Uint8Array(PNG);try{return await work(copy);}finally{copy.fill(0);}}}) as CapturedPodPhoto;
beforeEach(()=>{mockFiles.clear();mockDeleted.length=0;jest.clearAllMocks();});
it('retains both old and replacement images while clearing a third owned orphan',async()=>{
 const third='33333333-3333-4333-8333-333333333333';const store=new ExpoCourierPodUploadFiles();
 await store.save(ID,photo());await store.save(OTHER,photo());await store.save(third,photo());
 new ExpoCourierPodUploadFiles().cleanupExcept([ID,OTHER]);
 expect(mockDeleted).toEqual([mockRoot+'/'+third+'.pod']);expect(mockFiles.get(mockRoot+'/'+ID+'.pod')).toEqual(PNG);expect(mockFiles.get(mockRoot+'/'+OTHER+'.pod')).toEqual(PNG);
});
it('rejects invalid duplicate or unbounded protected sets before touching any owned file',async()=>{
 const store=new ExpoCourierPodUploadFiles();await store.save(ID,photo());
 for(const ids of [[ID,OTHER,'33333333-3333-4333-8333-333333333333'],[ID,ID],[ID,'../foreign'],['https://foreign.invalid/photo']])expect(()=>store.cleanupExcept(ids)).toThrow('POD_LOCAL_FILE_INVALID');
 expect(mockDeleted).toEqual([]);expect(mockFiles.get(mockRoot+'/'+ID+'.pod')).toEqual(PNG);
});
it('restores only original own UUID files after restart and wipes read buffers after upload',async()=>{
 const first=new ExpoCourierPodUploadFiles();await first.save(ID,photo());const restored=new ExpoCourierPodUploadFiles();let uploaded:Uint8Array|undefined;
 const hash=new Uint8Array(await digest('SHA-256' as never,PNG));const expected={...meta,sha256:Array.from(hash,p=>p.toString(16).padStart(2,'0')).join('')};
 expect(await restored.withBytes(ID,expected,{requireCurrent:()=>undefined},async bytes=>{uploaded=bytes;expect([...bytes]).toEqual([...PNG]);return 'sent';})).toBe('sent');expect([...uploaded!]).toEqual(Array(8).fill(0));expect(mockFiles.get(mockRoot+'/'+ID+'.pod')).toEqual(PNG);
});
it('rejects modified content or wrong MIME before invoking the network and never overwrites an existing original',async()=>{
 const store=new ExpoCourierPodUploadFiles();await store.save(ID,photo());const send=jest.fn();await expect(store.save(ID,photo())).rejects.toThrow('exists');
 await expect(store.withBytes(ID,{...meta,sha256:'0'.repeat(64)},{requireCurrent:()=>undefined},send)).rejects.toThrow('POD_LOCAL_FILE_UNAVAILABLE');
 await expect(store.withBytes(ID,{...meta,mime:'image/jpeg'},{requireCurrent:()=>undefined},send)).rejects.toThrow('POD_LOCAL_FILE_UNAVAILABLE');expect(send).not.toHaveBeenCalled();expect(mockFiles.get(mockRoot+'/'+ID+'.pod')).toEqual(PNG);
});
it('cleans only unreferenced own UUID files and preserves the journal file, other directories and unknown names',async()=>{
 const store=new ExpoCourierPodUploadFiles();await store.save(ID,photo());await store.save(OTHER,photo());mockFiles.set('file:///private/cache/linehaul/'+OTHER+'.pod',PNG);mockFiles.set(mockRoot+'/unexpected.png',PNG);mockFiles.set(mockRoot+'/nested/'+OTHER+'.pod',PNG);
 store.cleanupExcept(ID);expect(mockDeleted).toEqual([mockRoot+'/'+OTHER+'.pod']);expect(mockFiles.has(mockRoot+'/'+ID+'.pod')).toBe(true);expect(mockFiles.size).toBe(4);
 store.remove(ID);store.remove(ID);expect(mockFiles.has(mockRoot+'/'+ID+'.pod')).toBe(false);expect(()=>store.remove('../linehaul/photo')).toThrow('POD_LOCAL_FILE_INVALID');expect(mockFiles.size).toBe(3);
});
it('requires current scope around asynchronous read and hash and refuses an evicted or oversized cache file',async()=>{
 const store=new ExpoCourierPodUploadFiles();await store.save(ID,photo());let active=true;const scope={requireCurrent:()=>{if(!active)throw new Error('changed');}};const send=jest.fn();
 (digest as jest.Mock).mockImplementationOnce(async()=>{active=false;return new ArrayBuffer(32);});await expect(store.withBytes(ID,meta,scope,send)).rejects.toThrow('changed');expect(send).not.toHaveBeenCalled();
 mockFiles.set(mockRoot+'/'+ID+'.pod',new Uint8Array(5242881));await expect(store.withBytes(ID,{...meta,bytes:5242881},{requireCurrent:()=>undefined},send)).rejects.toThrow('POD_LOCAL_FILE_UNAVAILABLE');store.remove(ID);await expect(store.withBytes(ID,meta,{requireCurrent:()=>undefined},send)).rejects.toThrow('POD_LOCAL_FILE_UNAVAILABLE');
});
