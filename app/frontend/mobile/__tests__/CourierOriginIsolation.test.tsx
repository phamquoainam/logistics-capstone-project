import * as SecureStore from 'expo-secure-store';
import { ExpoSecureTokenStore } from '../src/platform/secure-storage/courierTokenStorage';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { courierOrigin } from '../src/platform/api/courierOrigin';
import React from 'react';
import { render } from '@testing-library/react-native';
import App from '../App';

const mockVault=new Map<string,string>();
jest.mock('expo-secure-store',()=>({isAvailableAsync:jest.fn(async()=>true),getItemAsync:async(key:string)=>mockVault.get(key)??null,setItemAsync:async(key:string,value:string)=>{mockVault.set(key,value);},deleteItemAsync:async(key:string)=>{mockVault.delete(key);},WHEN_UNLOCKED_THIS_DEVICE_ONLY:'DEVICE_ONLY'}));
const A='https://localhost:5743',B='https://localhost:19443',OLD='A'.repeat(43),NEXT='B'.repeat(43),OTHER='C'.repeat(43);
const account='11111111-1111-4111-8111-111111111111';
const session=(token=NEXT)=>({accountId:account,accessToken:'synthetic-access',refreshToken:token,expiresAt:'2026-12-07T12:00:00Z',absoluteExpiresAt:'2026-12-07T16:00:00Z'});
const response=(body:unknown,status=200)=>({status,headers:{get:()=>null},json:async()=>body}) as unknown as Response;
function client(origin=A){
 const fetcher=jest.fn(async(url:string)=>url.endsWith('/logout')?response(null,204):url.endsWith('/me')?response({accountId:account,displayName:'Fixture Courier',securityVersion:1}):url.endsWith('/sites')?response({items:[]}):response(session()));
 const api=createCourierNativeApiClient({baseUrl:origin,fetchImpl:fetcher as typeof fetch});return{api,fetcher};
}
beforeEach(()=>{mockVault.clear();});
it('remounts App on endpoint replacement without forwarding credentials or rendering the previous private context',async()=>{
 const a=new ExpoSecureTokenStore(A);await a.setRefreshToken(OLD);const first=client(A),second=client(B);
 const ui=await render(<App baseUrl={A} api={first.api}/>);await ui.findByText('Fixture Courier');
 await ui.rerender(<App baseUrl={B} api={second.api}/>);await ui.findByTestId('courier-email-input');expect(ui.queryByText('Fixture Courier')).toBeNull();expect(second.fetcher).not.toHaveBeenCalled();expect(await a.getRefreshToken()).toBe(NEXT);await ui.unmount();
});
it('does not let an old in-flight logout erase or invalidate either replacement session', async () => {
  const a = new ExpoSecureTokenStore(A), b = new ExpoSecureTokenStore(B);
  await a.setRefreshToken(OLD);
  await b.setRefreshToken(OTHER);
  let started!: () => void;
  let finish!: (value: Response) => void;
  const entered = new Promise<void>(resolve => { started = resolve; });
  const reply = new Promise<Response>(resolve => { finish = resolve; });
  const first = client(A), second = client(B);
  first.fetcher.mockImplementationOnce(async () => { started(); return reply; });
  const old = new CourierAuthSessionManager({ api: first.api, tokenStore: a });
  const pending = old.logout().catch(error => error);
  await entered;
  // The explicit logout already removed the original credential before the network wait.
  expect(await a.getRefreshToken()).toBeNull();
  expect(await b.getRefreshToken()).toBe(OTHER);
  old.dispose();
  const replacement = new CourierAuthSessionManager({ api: second.api, tokenStore: b });
  expect(await replacement.restoreSession()).toBe(true);
  const newer = 'D'.repeat(43);
  await new ExpoSecureTokenStore(A).setRefreshToken(newer);
  finish(response(null, 204));
  expect(await pending).toMatchObject({ code: 'SESSION_CHANGED' });
  expect(await b.getRefreshToken()).toBe(NEXT);
  expect(replacement.getSnapshot().status).toBe('AUTHENTICATED');
  expect(await a.getRefreshToken()).toBe(newer);
  replacement.dispose();
});

it('checks the stored credential inside the origin queue before removing it on logout', async () => {
  const a = new ExpoSecureTokenStore(A), fresh = new ExpoSecureTokenStore(A);
  await a.setRefreshToken(OLD);
  const captured = await a.getRefreshToken();
  await fresh.setRefreshToken(NEXT);
  await expect(a.clearRefreshToken(captured)).rejects.toThrow('SECURE_STORAGE_CHANGED');
  await expect(a.clearRefreshToken(null)).rejects.toThrow('SECURE_STORAGE_CHANGED');
  expect(await fresh.getRefreshToken()).toBe(NEXT);
  await fresh.clearRefreshToken(NEXT);
  expect(await a.getRefreshToken()).toBeNull();
});

it('reports unavailable secure storage instead of confirming a local deletion', async () => {
  const a = new ExpoSecureTokenStore(A);
  await a.setRefreshToken(OLD);
  jest.mocked(SecureStore.isAvailableAsync).mockResolvedValueOnce(false);
  await expect(a.clearRefreshToken(OLD)).rejects.toThrow('SECURE_STORAGE_UNAVAILABLE');
  expect(await a.getRefreshToken()).toBe(OLD);
});
it('does not let an old failed restore clear a newer same-origin login',async()=>{
 const a=new ExpoSecureTokenStore(A);await a.setRefreshToken(OLD);let started!:()=>void,finish!:(value:Response)=>void;
 const entered=new Promise<void>(r=>{started=r;}),reply=new Promise<Response>(r=>{finish=r;});const f=client(A);f.fetcher.mockImplementationOnce(async()=>{started();return reply;});const manager=new CourierAuthSessionManager({api:f.api,tokenStore:a});const pending=manager.restoreSession();await entered;
 await manager.login('fixture@example.invalid','synthetic-password');finish(response({code:'SESSION_INVALID'},401));expect(await pending).toBe(false);expect(await a.getRefreshToken()).toBe(NEXT);expect(manager.getSnapshot().status).toBe('AUTHENTICATED');manager.dispose();
});
it('restores rotates and logs out on the canonical same origin while preserving another origin and unknown legacy material',async()=>{
 mockVault.set('argopost.courier.refresh_token',OTHER);const a=new ExpoSecureTokenStore(A),b=new ExpoSecureTokenStore(B);await a.setRefreshToken(OLD);await b.setRefreshToken(OTHER);
 const f=client(A),manager=new CourierAuthSessionManager({api:f.api,tokenStore:a});expect(await manager.restoreSession()).toBe(true);expect(await a.getRefreshToken()).toBe(NEXT);
 expect(f.fetcher.mock.calls.every(([url])=>url.startsWith(A+'/'))).toBe(true);expect((await manager.logout()).serverRevoked).toBe(true);expect(await a.getRefreshToken()).toBeNull();expect(await b.getRefreshToken()).toBe(OTHER);expect(mockVault.get('argopost.courier.refresh_token')).toBe(OTHER);manager.dispose();
});
it('never forwards or clears mismatched origin credentials for restore refresh or logout',async()=>{
 const a=new ExpoSecureTokenStore(A);await a.setRefreshToken(OLD);
 for(const operation of ['restoreSession','refresh','logout'] as const){const f=client(B),manager=new CourierAuthSessionManager({api:f.api,tokenStore:a});await expect(manager[operation]()).rejects.toMatchObject({code:'SESSION_CHANGED'});expect(f.fetcher).not.toHaveBeenCalled();expect(await a.getRefreshToken()).toBe(OLD);manager.dispose();}
});
it('never guesses the origin of a legacy or malformed persisted value',async()=>{
 mockVault.set('argopost.courier.refresh_token',OLD);const unbound=new ExpoSecureTokenStore();expect(await unbound.getRefreshToken()).toBeNull();await unbound.clearRefreshToken();expect(mockVault.get('argopost.courier.refresh_token')).toBe(OLD);
 const a=new ExpoSecureTokenStore(A);await a.setRefreshToken(OLD);const key=[...mockVault.keys()].find(k=>k.includes('.v2.'))!;
 for(const raw of [OLD,JSON.stringify({version:2,origin:B,audience:'COURIER',refreshToken:OLD}),JSON.stringify({version:2,origin:A,audience:'CUSTOMER',refreshToken:OLD}),'{']){mockVault.set(key,raw);expect(await a.getRefreshToken()).toBeNull();await a.clearRefreshToken();expect(mockVault.get(key)).toBe(raw);}
});
it('normalizes only trusted root HTTPS origins and rejects credentials query fragments or path prefixes',()=>{
 expect(courierOrigin('https://LOCALHOST:443/')).toBe('https://localhost');
 for(const value of ['http://localhost','https://user:secret@localhost','https://localhost/api','https://localhost/?origin=other','https://localhost/#other',' https://localhost'])expect(()=>courierOrigin(value)).toThrow();
});
it('discards an in-flight old-origin restore after disposal without overwriting either origin',async()=>{
 const a=new ExpoSecureTokenStore(A),b=new ExpoSecureTokenStore(B);await a.setRefreshToken(OLD);await b.setRefreshToken(OTHER);let started!:()=>void,finish!:(value:Response)=>void;
 const entered=new Promise<void>(r=>{started=r;}),reply=new Promise<Response>(r=>{finish=r;});const f=client(A);f.fetcher.mockImplementationOnce(async()=>{started();return reply;});const manager=new CourierAuthSessionManager({api:f.api,tokenStore:a});const pending=manager.restoreSession();await entered;manager.dispose();finish(response(session()));expect(await pending).toBe(false);expect(await a.getRefreshToken()).toBe(OLD);expect(await b.getRefreshToken()).toBe(OTHER);expect(manager.getAccessToken()).toBeNull();
});
it('does not resurrect credentials when an old refresh completes after logout',async()=>{
 const a=new ExpoSecureTokenStore(A);await a.setRefreshToken(OLD);let started!:()=>void,finish!:(value:Response)=>void;
 const entered=new Promise<void>(r=>{started=r;}),reply=new Promise<Response>(r=>{finish=r;});const f=client(A);f.fetcher.mockImplementationOnce(async()=>{started();return reply;});const manager=new CourierAuthSessionManager({api:f.api,tokenStore:a});const pending=manager.refresh().catch(error=>error);await entered;await manager.logout();finish(response(session()));expect(await pending).toMatchObject({code:'SESSION_CHANGED'});expect(await a.getRefreshToken()).toBeNull();expect(manager.getAccessToken()).toBeNull();manager.dispose();
});
