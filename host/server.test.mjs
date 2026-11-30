import {test} from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {mkdtemp,writeFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createBridge} from './server.mjs';

async function fixture(t) {
  const dir=await mkdtemp(join(tmpdir(),'glasses-test-')); let localToken='local-first';
  const received=[],messages=new Map(); let question=true;
  const local=http.createServer(async(req,res)=>{
    assert.equal(req.headers.authorization,`Bearer ${localToken}`);
    assert.equal(req.headers.origin,undefined);
    const chunks=[];for await(const c of req)chunks.push(c);
    const body=chunks.length ? JSON.parse(Buffer.concat(chunks).toString()) : null;
    received.push({path:req.url,body});res.setHeader('Content-Type','application/json');
    if(req.url==='/v1/agents')return res.end(JSON.stringify([{id:'home',name:'Home Machine'},{id:'other',name:'Other'}]));
    if(req.url.endsWith('/messages')){
      const id=body.clientMessageId;if(!messages.has(id))messages.set(id,{messageId:id,deliveries:[{id:'d1',recipientAgentId:'home',status:'queued'}]});
      res.statusCode=202;return res.end(JSON.stringify(messages.get(id)));
    }
    if(req.url.endsWith('/pending'))return res.end(JSON.stringify({prompts:question?[{requestId:'q1',requiresOpenBot:false,questions:[{id:'car',question:'Which car?',options:[{label:'Toyota'}]}]}]:[],approvals:[],browserTakeovers:[]}));
    if(req.url.endsWith('/answer')){question=false;return res.end('{"ok":true}');}
    if(req.url.includes('/deliveries/'))return res.end('{"id":"d1","status":"completed","answer":"Done"}');
    res.statusCode=404;res.end('{}');
  });
  await new Promise(r=>local.listen(0,'127.0.0.1',r));
  await writeFile(join(dir,'url'),`http://127.0.0.1:${local.address().port}`);
  await writeFile(join(dir,'token'),localToken);
  const token='a-test-token-with-at-least-32-characters';
  const bridge=createBridge({automationDir:dir,token,allowedAgents:['home']});
  await new Promise(r=>bridge.listen(0,'127.0.0.1',r));
  t.after(async()=>{await Promise.all([new Promise(r=>bridge.close(r)),new Promise(r=>local.close(r))]);await rm(dir,{recursive:true,force:true});});
  const call=(path,body,headers={})=>fetch(`http://127.0.0.1:${bridge.address().port}${path}`,{method:body?'POST':'GET',headers:{Authorization:`Bearer ${token}`,...(body?{'Content-Type':'application/json'}:{}),...headers},...(body?{body:JSON.stringify(body)}:{})});
  return {call,received,messages,rotate:async()=>{localToken='local-after-restart';await writeFile(join(dir,'token'),localToken);},dir};
}
test('authentication, browser isolation and route restrictions',async t=>{
  const {call,received}=await fixture(t);
  assert.equal((await call('/v1/agents',null,{Authorization:'Bearer wrong'})).status,401);
  assert.equal((await call('/v1/agents',null,{Origin:'https://unrelated.example'})).status,403);
  assert.equal((await call('/v1/agents/home/context/clear',{})).status,404);
  assert.equal((await call('/v1/agents/home/approvals/x/respond',{decision:'accept'})).status,404);
  assert.equal((await call('/v1/agents/other/pending')).status,403);
  assert.equal(received.length,0);
});
test('agent allowlist and rotating local credentials',async t=>{
  const {call,rotate}=await fixture(t);
  assert.deepEqual(await (await call('/v1/agents')).json(),[{id:'home',name:'Home Machine'}]);
  await rotate();assert.equal((await call('/health')).status,200);
});
test('only clean text and a stable retry key reach OpenBot',async t=>{
  const {call,received,messages}=await fixture(t);
  const body={text:'Turn on the car',clientMessageId:'retry-123'};
  assert.equal((await call('/v1/agents/home/messages',{...body,tools:[]})).status,400);
  const first=await (await call('/v1/agents/home/messages',body)).json();
  const retry=await (await call('/v1/agents/home/messages',body)).json();
  assert.deepEqual(first,retry);assert.equal(messages.size,1);assert.deepEqual(received[0].body,body);
  assert.equal((await call('/v1/agents/home/messages',{...body,text:' '})).status,400);
  assert.equal((await call('/v1/agents/home/messages',{...body,text:'x'.repeat(4001)})).status,400);
  assert.equal((await call('/v1/agents/home/messages',{...body,text:'x'.repeat(33000)})).status,413);
});
test('questions validate the exact pending ID and reject stale answers',async t=>{
  const {call}=await fixture(t);
  assert.equal((await call('/v1/agents/home/prompts/q1/answer',{answers:{wrong:['Toyota']}})).status,400);
  assert.equal((await call('/v1/agents/home/prompts/q1/answer',{answers:{car:['Toyota']}})).status,200);
  assert.equal((await call('/v1/agents/home/prompts/q1/answer',{answers:{car:['Toyota']}})).status,409);
});
test('delivery answers pass through; unsafe credential addresses fail closed',async t=>{
  const {call,dir}=await fixture(t);
  assert.equal((await (await call('/v1/agents/home/deliveries/d1')).json()).answer,'Done');
  await writeFile(join(dir,'url'),'https://example.com');
  assert.equal((await call('/health')).status,503);
});
