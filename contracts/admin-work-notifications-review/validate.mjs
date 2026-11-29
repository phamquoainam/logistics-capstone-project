import fs from 'node:fs';import path from 'node:path';import assert from 'node:assert/strict';
import { createRequire } from 'node:module';import { fileURLToPath } from 'node:url';import { createHash } from 'node:crypto';
// Review only: no network, DB, process execution, writes or runtime feature registration.
const root=fileURLToPath(new URL('../../',import.meta.url)),packet=path.join(root,'docs/implementation/admin-work-notifications.local-test.proposed.md');
const doc=JSON.parse(fs.readFileSync(path.join(root,'docs/implementation/admin-work-notifications.contract.proposed.json'),'utf8'));
const require=createRequire(path.join(root,'packages/api-client/package.json')),Ajv=require('ajv/dist/2020.js').default,formats=require('ajv-formats');
assert.equal(require('ajv/package.json').version,'8.20.0');assert.equal(require('ajv-formats/package.json').version,'3.0.1');
const accepted=JSON.parse(fs.readFileSync(path.join(root,'contracts/openapi/admin-work-notifications.yaml'),'utf8'));
assert.equal(accepted['x-review-status'],'ACCEPTED_FOR_SOURCE_TEST_D9');assert(['IMPLEMENTATION_IN_PROGRESS','IMPLEMENTED_SOURCE_TEST'].includes(accepted['x-runtime-status']));
const acceptedWire=structuredClone(accepted), proposedWire=structuredClone(doc);
for(const key of ['x-review-status','x-runtime-status']){delete acceptedWire[key];delete proposedWire[key];}
assert.deepEqual(acceptedWire,proposedWire,'Approved wire and source policy must not drift from D9 review');
const route='/admin/notifications',codes={400:'VALIDATION_FAILED',401:'SESSION_INVALID',403:'ACCESS_DENIED',409:'SNAPSHOT_EXPIRED',503:'SERVICE_UNAVAILABLE'};
let checks=0,mutationControls=0,links=0;const check=action=>{action();checks++;};
function policy(d){
 assert.equal(d.openapi,'3.1.0');assert.equal(d['x-review-status'],'PROPOSED_NOT_APPROVED');assert.equal(d['x-runtime-status'],'NOT_IMPLEMENTED');
 assert.equal(d['x-default-off-flag'],'notifications.admin-work-feed.enabled');assert.deepEqual(d.servers,[{url:'/api/v1'}]);
 assert.deepEqual(d['x-required-admin-permissions'],['ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ']);assert.deepEqual(d['x-required-policy-permissions'],['task.read','application.read','application.review']);
 assert.equal(d['x-source'],'CURRENT_MERCHANT_REVIEW_ASSIGNMENT_EVENT');assert.equal(d['x-read-model'],'NON_PERSISTENT_CURRENT_PROJECTION');
 assert.equal(d['x-no-new-migration'],true);assert.equal(d['x-no-new-permission-code'],true);assert.equal(d['x-read-audit'],'NO_NEW_PERSISTED_READ_AUDIT');assert.equal(d['x-read-effects'],'NO_DML_NO_IDLE_EXTENSION');
 assert.equal(d['x-source-admission'],'EXISTING_READ_AND_REFERENCED_SUBJECT_BATCH_PROTOCOL');assert.deepEqual(d['x-source-bounds'],{batch:50,candidates:5000,deadlineSeconds:10,statementTimeoutSeconds:3});
 assert.deepEqual(Object.keys(d.paths),[route]);assert.deepEqual(Object.keys(d.paths[route]),['get']);const get=d.paths[route].get;
 assert.deepEqual(get.security,[{bearerAuth:[]}]);assert.equal(get.requestBody,undefined);assert.equal(get['x-reject-unknown-duplicate-query-and-body'],true);
 assert.deepEqual(get.parameters.map(p=>[p.name,p.in,p.required]),[['from','query',true],['to','query',true],['page','query',false]]);assert.equal(get.parameters[2].schema.maximum,100);assert.equal(get.parameters[2].schema.default,0);
 assert.deepEqual(Object.keys(get.responses).sort(),['200','400','401','403','409','503']);
 for(const[status,response]of Object.entries(get.responses)){
  assert.equal(response.content['application/json'].schema.$ref,'#/components/schemas/'+(status==='200'?'AdminNotificationPage':'NotificationError'+status));
  for(const[key,value]of Object.entries({'Cache-Control':'no-store','Referrer-Policy':'no-referrer','X-Content-Type-Options':'nosniff'})){assert.equal(response.headers[key].required,true);assert.equal(response.headers[key].schema.const,value);}
  assert.equal(response.headers['X-Request-Id'].required,true);assert.equal(response.headers['X-Request-Id'].schema.format,'uuid');
 }
 const s=d.components.schemas;for(const schema of Object.values(s)){assert.equal(schema.additionalProperties,false);assert.deepEqual(schema.required,Object.keys(schema.properties));}
 assert.deepEqual(Object.keys(s.AdminAssignmentNotification.properties),['id','kind','applicationId','revision','assignmentVersion','occurredAt','targetPath']);assert.equal(s.AdminAssignmentNotification.properties.kind.const,'MERCHANT_REVIEW_ASSIGNED');
 assert.deepEqual(Object.keys(s.AdminNotificationPage.properties),['scope','observedAt','items','page','size','hasNext','coverage']);assert.equal(s.AdminNotificationPage.properties.scope.const,'CURRENT_ASSIGNEE');assert.equal(s.AdminNotificationPage.properties.items.maxItems,20);assert.equal(s.AdminNotificationPage.properties.size.const,20);assert.equal(s.AdminNotificationPage.properties.page.maximum,100);
 assert.deepEqual(Object.keys(s.AdminNotificationCoverage.properties),['merchantReviewAssignments','decisionAlerts','securityIncidents','serviceNetworkChanges','integrationAlerts','readTracking','historicalInbox']);
 for(const[key,schema]of Object.entries(s.AdminNotificationCoverage.properties))assert.equal(schema.const,key==='merchantReviewAssignments'?'CURRENT_ASSIGNMENTS_ONLY':'SOURCE_NOT_IMPLEMENTED');
 for(const[status,code]of Object.entries(codes)){assert.equal(s['NotificationError'+status].properties.code.const,code);assert.equal(s['NotificationError'+status].properties.message.const,'Request rejected.');}
}
check(()=>policy(doc));
const ajv=new Ajv({strict:true,allErrors:true,coerceTypes:false,useDefaults:false,removeAdditional:false});formats(ajv);
ajv.addSchema({$id:'https://review.example.invalid/d9',$defs:JSON.parse(JSON.stringify(doc.components.schemas).replaceAll('#/components/schemas/','#/$defs/'))});
const validators=Object.fromEntries(Object.keys(doc.components.schemas).map(name=>[name,ajv.compile({$ref:'https://review.example.invalid/d9#/$defs/'+name})]));
const id='10000000-0000-4000-8000-000000000001',app='20000000-0000-4000-8000-000000000001';
const item={id,kind:'MERCHANT_REVIEW_ASSIGNED',applicationId:app,revision:1,assignmentVersion:1,occurredAt:'2026-11-26T00:00:00.123456Z',targetPath:'/admin/merchants/applications?applicationId='+app};
const page={scope:'CURRENT_ASSIGNEE',observedAt:'2026-11-27T00:00:00Z',items:[item],page:0,size:20,hasNext:false,coverage:Object.fromEntries(Object.entries(doc.components.schemas.AdminNotificationCoverage.properties).map(([key,schema])=>[key,schema.const]))};
const valid=validators.AdminNotificationPage;check(()=>assert(valid(page)));check(()=>assert(valid({...page,items:[]})));
for(const key of ['recipientId','actorId','username','email','reason','protectedPayload','token','readAt','unread','deliveredAt','title','html'])check(()=>assert.equal(validators.AdminAssignmentNotification({...item,[key]:'private'}),false));
for(const change of [{kind:'APPROVAL_REQUIRED'},{revision:0},{assignmentVersion:-1},{id:'00000000-0000-0000-0000-000000000000'},{occurredAt:'2026-02-30T00:00:00Z'},{targetPath:'https://outside.invalid/track'}])check(()=>assert.equal(validators.AdminAssignmentNotification({...item,...change}),false));
for(const change of [{scope:'ALL_ADMINS'},{size:50},{page:101},{total:1},{unreadCount:1},{hasNext:true},{coverage:{...page.coverage,readTracking:'AVAILABLE'}},{items:Array.from({length:21},()=>item)}])check(()=>assert.equal(valid({...page,...change}),false));
for(const key of Object.keys(page)){const copy=structuredClone(page);delete copy[key];check(()=>assert.equal(valid(copy),false));}
const micros=stamp=>{const[seconds,fraction='']=stamp.slice(0,-1).split('.');return BigInt(Date.parse(seconds+'Z'))*1000n+BigInt(fraction.padEnd(6,'0'));};
// Semantic review fixtures, not application enforcement or current-authority evidence.
function semantics(candidate,from,to){
 if(!valid(candidate)||micros(from)>=micros(to)||micros(to)>micros(candidate.observedAt)||micros(to)-micros(from)>31n*86400000000n)return false;
 const ids=new Set(),apps=new Set();let previous;
 for(const row of candidate.items){if(ids.has(row.id)||apps.has(row.applicationId)||row.targetPath!=='/admin/merchants/applications?applicationId='+row.applicationId||micros(row.occurredAt)<micros(from)||micros(row.occurredAt)>=micros(to)||micros(row.occurredAt)>micros(candidate.observedAt))return false;if(previous&&(micros(previous.occurredAt)<micros(row.occurredAt)||micros(previous.occurredAt)===micros(row.occurredAt)&&previous.id<=row.id))return false;ids.add(row.id);apps.add(row.applicationId);previous=row;}
 return true;
}
const from='2026-11-20T00:00:00Z',to=page.observedAt;
check(()=>assert(semantics(page,from,to)));
for(const rows of [[{...item,targetPath:'/admin/merchants/applications?applicationId='+id}],[item,{...item,occurredAt:'2026-11-25T00:00:00Z'}],[{...item,occurredAt:to}],[{...item,occurredAt:'2026-11-19T00:00:00Z'}]])check(()=>assert.equal(semantics({...page,items:rows},from,to),false));
check(()=>assert.equal(semantics(page,'2026-10-01T00:00:00Z',to),false));
const generatedId=(prefix,index)=>prefix+'0000000-0000-4000-8000-'+index.toString(16).padStart(12,'0');
const full={...page,hasNext:true,items:Array.from({length:20},(_,index)=>{const applicationId=generatedId('2',20-index);return {...item,id:generatedId('1',20-index),applicationId,targetPath:'/admin/merchants/applications?applicationId='+applicationId};})};
check(()=>assert(valid(full)));check(()=>assert(semantics(full,from,to)));
check(()=>assert.equal(valid({...full,items:full.items.slice(1)}),false));
check(()=>assert.equal(semantics({...full,items:[...full.items].reverse()},from,to),false));
check(()=>assert.equal(semantics({...page,items:[item,{...item,id:generatedId('1',2)}]},from,to),false));
check(()=>assert.equal(semantics({...page,items:[{...item,occurredAt:'2026-11-26T00:00:00.123457Z'},{...full.items[1],occurredAt:'2026-11-26T00:00:00.123458Z'}]},from,to),false));
const stamp=ajv.compile(doc.paths[route].get.parameters[0].schema);
function queryFixture(params,now){
 const keys=['from','to','page'];if([...params.keys()].some(key=>!keys.includes(key))||keys.some(key=>params.getAll(key).length>1)||!stamp(params.get('from'))||!stamp(params.get('to')))return false;
 const page=params.get('page')??'0';if(!/^(0|[1-9][0-9]{0,2})$/.test(page)||Number(page)>100)return false;
 const start=micros(params.get('from')),end=micros(params.get('to'));return start<end&&end<=micros(now)&&end-start<=31n*86400000000n;
}
const baseQuery=new URLSearchParams({from,to});check(()=>assert(queryFixture(baseQuery,page.observedAt)));
for(const change of ['recipientId='+id,'actorId='+id,'size=100','page=101','page=01','page=-1','type=OTHER','page=1&page=2']){const params=new URLSearchParams(baseQuery);for(const[key,value]of new URLSearchParams(change))params.append(key,value);check(()=>assert.equal(queryFixture(params,page.observedAt),false));}
for(const change of [{from:to},{from:'2026-10-01T00:00:00Z'},{to:'2026-11-28T00:00:00Z'},{from:'2026-02-30T00:00:00Z'},{from:'2026-11-20T07:00:00+07:00'}])check(()=>assert.equal(queryFixture(new URLSearchParams({...Object.fromEntries(baseQuery),...change}),page.observedAt),false));
const missing=new URLSearchParams({from});check(()=>assert.equal(queryFixture(missing,page.observedAt),false));
for(const[status,code]of Object.entries(codes)){const validate=validators['NotificationError'+status],error={code,message:'Request rejected.',requestId:id};check(()=>assert(validate(error)));for(const change of [{code:'PRIVATE_SQL_ERROR'},{message:'raw private value'},{token:'private'}])check(()=>assert.equal(validate({...error,...change}),false));}
const mutate=(label,change)=>{const copy=structuredClone(doc);change(copy);check(()=>assert.throws(()=>policy(copy),undefined,label));mutationControls++;};
mutate('premature runtime promotion',d=>d['x-runtime-status']='IMPLEMENTED');mutate('IAM substituted',d=>d['x-required-admin-permissions']=['IDENTITY_MANAGEMENT']);mutate('review authority removed',d=>d['x-required-policy-permissions'].pop());mutate('email outbox substituted',d=>d['x-source']='CUSTOMER_MAIL_OUTBOX');mutate('auth removed',d=>d.paths[route].get.security=[]);mutate('mark-read write added',d=>d.paths[route].post={});mutate('recipient override added',d=>d.paths[route].get.parameters.push({name:'recipientId',in:'query'}));mutate('cache weakened',d=>d.paths[route].get.responses['200'].headers['Cache-Control'].schema.const='public');mutate('409 removed',d=>delete d.paths[route].get.responses['409']);mutate('read tracking promoted',d=>d.components.schemas.AdminNotificationCoverage.properties.readTracking.const='AVAILABLE');mutate('private content added',d=>d.components.schemas.AdminAssignmentNotification.properties.email={type:'string'});mutate('extra fields allowed',d=>d.components.schemas.AdminNotificationPage.additionalProperties=true);mutate('DDL added',d=>d['x-no-new-migration']=false);mutate('read effects changed',d=>d['x-read-effects']='MARK_READ');mutate('unbounded scan',d=>d['x-source-bounds'].deadlineSeconds=600);
for(const match of fs.readFileSync(packet,'utf8').matchAll(/\]\(([^)]+)\)/g)){if(match[1].includes('://')||match[1].startsWith('#'))continue;check(()=>assert(fs.existsSync(path.resolve(path.dirname(packet),match[1].split('#')[0]))));links++;}
for(const[file,digest]of Object.entries({'contracts/openapi/admin-platform-configuration.yaml':'0a07565508e0f7dee5848d2844f42fd49e28125a60425b474b22521ed2ac8225','contracts/openapi/admin-iam-operations.yaml':'d4f403e6e75fc56ef2d33ee8e3ba88e673ab78ada26bc5adead104a78591342b'}))check(()=>assert.equal(createHash('sha256').update(fs.readFileSync(path.join(root,file))).digest('hex'),digest));
check(()=>assert.equal(createHash('sha256').update(fs.readFileSync(path.join(root,'contracts/openapi/identity-access.yaml'))).digest('hex'),'499b9134871b38250e8056096dc9415c8b6b522531484325c9d3922846335171'));
console.log(JSON.stringify({status:'passed',checks,mutationControls,schemas:Object.keys(validators).length,links,scope:'APPROVED_WIRE_PARITY_NOT_RUNTIME_ACCEPTANCE'}));
