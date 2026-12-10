import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { Readable } from 'node:stream';
import { createProxy } from '../lib/vercel-proxy.js';

const secret='test-only-strong-password';
const digest=createHash('sha256').update(secret).digest('hex');
const environment={JREDIS_BACKEND_URL:'https://database.example.com',JREDIS_DASHBOARD_PASSWORD_SHA256:digest};
function request(route='status',extra={}){
  const req=Readable.from(extra.chunks??[]);
  req.method=route==='status'?'GET':'POST';req.url='/api/'+route;
  req.headers={host:'studio.example.com',authorization:'Bearer '+secret,...(route==='command'?{'content-type':'application/octet-stream',origin:'https://studio.example.com'}:{}),...extra.headers};
  for(const [key,value] of Object.entries(extra))if(!['headers','chunks'].includes(key))req[key]=value;
  return req;
}
async function invoke(route,req,options={}){
  const res={headers:{},setHeader(k,v){this.headers[k]=v;},end(body){this.body=JSON.parse(body);}};
  await createProxy(route,{env:environment,...options})(req,res);return res;
}
const json=(value,status=200)=>new Response(JSON.stringify(value),{status,headers:{'Content-Type':'application/json'}});
test('missing deployment configuration returns an actionable setup state',async()=>{
  const result=await invoke('status',request(),{env:{}});assert.equal(result.statusCode,503);assert.equal(result.body.setupRequired,true);
});
test('requires a password before contacting the backend',async()=>{
  let called=false;const result=await invoke('status',request('status',{headers:{authorization:'Bearer wrong'}}),{fetchImpl:async()=>{called=true;}});
  assert.equal(result.statusCode,401);assert.equal(called,false);
});
test('rejects malformed password digests',async()=>{
  const result=await invoke('status',request(),{env:{...environment,JREDIS_DASHBOARD_PASSWORD_SHA256:'bad'}});assert.equal(result.statusCode,503);
});
test('rejects insecure, local and credential-bearing upstream URLs',async()=>{
  for(const url of ['http://database.example.com','https://127.0.0.1','https://localhost','https://user:pass@example.com','https://example.com/api','https://example.com?url=other']){
    const result=await invoke('status',request(),{env:{...environment,JREDIS_BACKEND_URL:url}});assert.equal(result.statusCode,503,url);
  }
});
test('returns live status and a remote connection label',async()=>{
  const result=await invoke('status',request(),{fetchImpl:async(url,options)=>{assert.equal(url.href,'https://database.example.com/api/status');assert.equal(options.headers.Authorization,'Bearer '+secret);assert.equal(options.redirect,'manual');return json({jredis_version:'1.0.0',keys:'7',tcp_port:'6380'});}});
  assert.equal(result.statusCode,200);assert.equal(result.body.keys,'7');assert.match(result.body.connection_label,/Remote JRedis/);assert.equal(result.headers['Cache-Control'],'no-store');
});
test('forwards binary RESP and database index without forwarding browser origin',async()=>{
  const body=Buffer.from([42,0,13,10,255]);
  const result=await invoke('command',request('command',{url:'/api/command?db=15',body}),{fetchImpl:async(url,options)=>{assert.equal(url.href,'https://database.example.com/api/command?db=15');assert.deepEqual(options.body,body);assert.equal(options.headers.Origin,undefined);return json({result:'OK'});}});
  assert.equal(result.statusCode,200);assert.equal(result.body.result,'OK');
});
test('supports a streamed raw request body',async()=>{
  const result=await invoke('command',request('command',{chunks:[Buffer.from('abc'),Buffer.from('def')]}),{fetchImpl:async(url,options)=>{assert.equal(options.body.toString(),'abcdef');return json({result:'OK'});}});assert.equal(result.statusCode,200);
});
test('rejects cross-origin writes',async()=>{
  const result=await invoke('command',request('command',{headers:{origin:'https://evil.example'}}));assert.equal(result.statusCode,403);
});
test('rejects invalid methods, content types, database indexes and oversized bodies',async()=>{
  assert.equal((await invoke('status',request('status',{method:'POST'}))).statusCode,405);
  assert.equal((await invoke('command',request('command',{headers:{'content-type':'text/plain'}}))).statusCode,415);
  assert.equal((await invoke('command',request('command',{url:'/api/command?db=16'}))).statusCode,400);
  assert.equal((await invoke('command',request('command',{url:'/api/command?db=1&db=2'}))).statusCode,400);
  assert.equal((await invoke('command',request('command',{body:Buffer.alloc(1024*1024+1)}))).statusCode,413);
});
test('does not follow upstream redirects or retry uncertain writes',async()=>{
  const redirect=await invoke('status',request(),{fetchImpl:async()=>new Response(null,{status:302,headers:{location:'https://other.example'}})});assert.equal(redirect.statusCode,502);
  let calls=0;const failed=await invoke('command',request('command',{body:Buffer.from('*1\r\n$4\r\nPING\r\n')}),{fetchImpl:async()=>{calls++;throw Error('internal secret detail');}});assert.equal(calls,1);assert.equal(failed.statusCode,502);assert.match(failed.body.error,/may have executed/);assert.doesNotMatch(failed.body.error,/internal secret/);
});
test('rejects invalid or oversized upstream responses',async()=>{
  assert.equal((await invoke('status',request(),{fetchImpl:async()=>new Response('HTML',{headers:{'Content-Type':'text/html'}})})).statusCode,502);
  assert.equal((await invoke('status',request(),{fetchImpl:async()=>json({jredis_version:'not-jredis'})})).statusCode,502);
  assert.equal((await invoke('status',request(),{fetchImpl:async()=>new Response('{}',{headers:{'Content-Type':'application/json','Content-Length':String(4*1024*1024)}})})).statusCode,502);
});
test('preserves backend authentication and command errors',async()=>{
  const result=await invoke('command',request('command',{body:Buffer.from('resp')}),{fetchImpl:async()=>json({error:'Authentication required'},401)});assert.equal(result.statusCode,401);
});
