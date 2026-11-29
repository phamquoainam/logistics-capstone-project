import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {fileURLToPath} from 'node:url';
const root=fileURLToPath(new URL('../../',import.meta.url)),file=path.resolve(root,'contracts/openapi/admin-security-events.yaml'),doc=JSON.parse(fs.readFileSync(file,'utf8'));
const require=createRequire(path.join(root,'packages/api-client/package.json')),Ajv=require('ajv/dist/2020.js').default,formats=require('ajv-formats');
assert.equal(require('ajv/package.json').version,'8.20.0');assert.equal(require('ajv-formats/package.json').version,'3.0.1');
const ajv=new Ajv({strict:true,allErrors:true,coerceTypes:false,useDefaults:false,removeAdditional:false});formats(ajv);let checks=0;const check=fn=>{fn();checks++;};
const own='https://proposal.example.invalid/security',identity='https://proposal.example.invalid/identity';
function schema(value,namespace){if(Array.isArray(value))return value.map(v=>schema(v,namespace));if(!value||typeof value!=='object')return value;return Object.fromEntries(Object.entries(value).filter(([k])=>!k.startsWith('x-')&&k!=='example').map(([k,v])=>[k,k==='$ref'?v.startsWith('identity-access.yaml#')?v.replace('identity-access.yaml#/components/schemas/',identity+'#/$defs/'):v.replace('#/components/schemas/',namespace+'#/$defs/'):schema(v,namespace)]));}
const old=JSON.parse(fs.readFileSync(path.join(root,'contracts/openapi/identity-access.yaml'),'utf8'));ajv.addSchema({$id:identity,$defs:schema(old.components.schemas,identity)});ajv.addSchema({$id:own,$defs:schema(doc.components.schemas,own)});
check(()=>assert.equal(doc['x-review-status'],'ACCEPTED_FOR_SOURCE_TEST_D5'));check(()=>assert.deepEqual(Object.keys(doc.paths),['/admin/security-events']));const item=doc.paths['/admin/security-events'];check(()=>assert.deepEqual(Object.keys(item),['get']));check(()=>assert.deepEqual(item.get.security,[{bearerAuth:[]}]));
for(const response of Object.values(item.get.responses)){check(()=>assert(ajv.compile(schema(response.content['application/json'].schema,own))));check(()=>assert.equal(response.headers['Cache-Control'].schema.const,'no-store'));}
const validators=Object.fromEntries(Object.keys(doc.components.schemas).map(name=>[name,ajv.compile({$ref:own+'#/$defs/'+name})]));const event={id:'10000000-0000-4000-8000-000000000001',type:'IDENTITY_LOGIN',occurredAt:'2026-11-26T00:00:00Z'};
const coverage={sessionEvents:'AVAILABLE',failedAuthentication:'SOURCE_NOT_IMPLEMENTED',privilegeChanges:'SOURCE_NOT_IMPLEMENTED',unusualExports:'SOURCE_NOT_IMPLEMENTED',incidents:'SOURCE_NOT_IMPLEMENTED'};
for(const type of ['IDENTITY_LOGIN','IDENTITY_REFRESH','IDENTITY_REFRESH_REPLAY','IDENTITY_LOGOUT'])check(()=>assert(validators.OwnSecurityEvent({...event,type})));
for(const invalid of [{...event,reason:'private@example.invalid'},{...event,ip:'127.0.0.1'},{...event,type:'STAFF_LOGIN'},{...event,id:'00000000-0000-0000-0000-000000000000'},{...event,occurredAt:'2026-11-26T00:00:00+07:00'}])check(()=>assert.equal(validators.OwnSecurityEvent(invalid),false));
check(()=>assert(validators.OwnSecurityEventPage({items:[event],nextCursor:null,scope:'CURRENT_ACCOUNT',coverage})));check(()=>assert.equal(validators.OwnSecurityEventPage({items:[],nextCursor:null,scope:'SYSTEM',coverage}),false));check(()=>assert.equal(validators.OwnSecurityEventCoverage({...coverage,failedAuthentication:'AVAILABLE'}),false));
const mdFile=path.join(root,'docs/implementation/admin-security-events-local-test.proposed.md'),md=fs.readFileSync(mdFile,'utf8');let links=0;for(const match of md.matchAll(/\]\(([^)]+)\)/g)){if(match[1].includes('://')||match[1].startsWith('#'))continue;check(()=>assert(fs.existsSync(path.resolve(path.dirname(mdFile),match[1].split('#')[0]))));links++;}
const report={status:'passed',checks,links,schemas:3,scope:'CONTRACT_ONLY_NOT_RUNTIME'};console.log(JSON.stringify(report));
