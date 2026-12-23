import {test} from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {mkdtemp,writeFile,rm,mkdir} from 'node:fs/promises';
import {execFileSync} from 'node:child_process';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createBridge,findGlassesSkill,GLASSES_PREFIX} from './server.mjs';

async function fixture(t,options={}) {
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
  const bridge=createBridge({automationDir:dir,token,allowedAgents:['home'],...options});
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

const skill={id:'local-skill-11111111-2222-3333-4444-555555555555',name:'Glasses'};
test('APK hint becomes the native skill tag, preserving task text and retry identity',async t=>{
  let resolutions=0;
  const {call,received,messages}=await fixture(t,{resolveSkill:async()=>{resolutions++;return skill;}});
  const text='Compare the rooms.\nKeep the measurements in feet.';
  const body={text:GLASSES_PREFIX+text,clientMessageId:'glasses-retry'};
  const first=await(await call('/v1/agents/home/messages',body)).json();
  const again=await(await call('/v1/agents/home/messages',body)).json();
  assert.deepEqual(first,again);assert.equal(messages.size,1);assert.equal(resolutions,1);
  assert.deepEqual(received[0].body,{text:`@[Glasses](skill:${skill.id})\n\n${text}`,clientMessageId:body.clientMessageId});
  assert.deepEqual(received[0].body,received[1].body);
  const health=await(await call('/health')).json();
  assert.deepEqual(health.glassesSkill,{ready:true,agents:[{agentId:"home",agentName:"Home Machine",ready:true,...skill}]});
});
test('plain requests, existing native tags and quoted hints are not rewritten',async t=>{
  const {call,received}=await fixture(t,{resolveSkill:async()=>{throw Error('must not resolve');}});
  const examples=['Use Glasses for this.',`@[Glasses](skill:${skill.id}) Do it.`,`Explain this prefix: ${GLASSES_PREFIX}example`];
  for(const [i,text] of examples.entries()) {
    assert.equal((await call('/v1/agents/home/messages',{text,clientMessageId:`plain-${i}`})).status,202);
    assert.equal(received[i].body.text,text);
  }
});
test('missing skill no longer blocks delivery and later requests can use the native tag',async t=>{
  let available=false;
  const {call,received,messages}=await fixture(t,{resolveSkill:async()=>{if(!available)throw Error('Glasses not found');return skill;}});
  const body={text:GLASSES_PREFIX+'Check the car',clientMessageId:'missing-skill'};
  assert.equal((await call('/v1/agents/home/messages',body)).status,202);
  assert.equal(received[0].body.text,'Use the Glasses skill for this request.\n\nCheck the car');
  const health=await(await call('/health')).json();
  assert.equal(health.ok,true);assert.equal(health.glassesSkill.agents[0].ready,false);
  available=true;
  assert.equal((await call('/v1/agents/home/messages',body)).status,202);
  assert.equal(messages.size,1);
  assert.equal((await call('/v1/agents/home/messages',{...body,clientMessageId:'after-install'})).status,202);
  assert.equal(received.at(-1).body.text,`@[Glasses](skill:${skill.id})\n\nCheck the car`);
});
test('simultaneous dispatches share one skill lookup',async t=>{
  let calls=0;
  const {call}=await fixture(t,{resolveSkill:async()=>{calls++;await new Promise(r=>setTimeout(r,20));return skill;}});
  const results=await Promise.all(['one','two'].map(clientMessageId=>call('/v1/agents/home/messages',{text:GLASSES_PREFIX+'Check',clientMessageId})));
  assert.deepEqual(results.map(r=>r.status),[202,202]);assert.equal(calls,1);
});
async function skillProfile(t) {
  const profile=await mkdtemp(join(tmpdir(),'glasses-skill-'));
  t.after(()=>rm(profile,{recursive:true,force:true}));
  const automationDir=join(profile,'automation');await mkdir(automationDir);
  function publish(id,revision,metadata) {
    execFileSync('python3',['-c',`import pathlib,sys,zipfile
p=pathlib.Path(sys.argv[1])/sys.argv[2]/sys.argv[3];p.mkdir(parents=True,exist_ok=True)
with zipfile.ZipFile(p/'bundle.zip','w',zipfile.ZIP_DEFLATED) as z:z.writestr('SKILL.md',sys.argv[4])`,join(profile,'local-skills'),id,String(revision),metadata]);
  }
  const home=join(profile,'home');
  function register(agentId,provider='opencode') {
    const workspace=join(profile,'workspaces',agentId);
    execFileSync('python3',['-c',`import sqlite3,sys
with sqlite3.connect(sys.argv[1]) as c:
 c.execute('CREATE TABLE IF NOT EXISTS projection_agents (agent_id TEXT PRIMARY KEY, agent_json TEXT)')
 c.execute('INSERT OR REPLACE INTO projection_agents VALUES (?,?)',(sys.argv[2],sys.argv[3]))`,join(profile,'openbot.db'),agentId,JSON.stringify({id:agentId,provider,workspacePath:workspace})]);
    return workspace;
  }
  async function file(root,path,content) {const p=join(root,path);await mkdir(join(p,'..'),{recursive:true});await writeFile(p,content);}
  return {automationDir,publish,home,register,file};
}
test('discovers actual local skill ID from the latest published bundle',async t=>{
  const {automationDir,publish,home}=await skillProfile(t);
  publish(skill.id,1,'---\nname: Old name\ndescription: old\n---\nInstructions');
  publish(skill.id,2,'---\nname: "Glasses" # display name\ndescription: Format glasses answers\n---\nInstructions');
  assert.deepEqual(await findGlassesSkill(automationDir,'',home),skill);
});
test('missing or ambiguous local skills do not invent an ID',async t=>{
  const {automationDir,publish,home}=await skillProfile(t);
  await assert.rejects(findGlassesSkill(automationDir,'',home),/not found/);
  const metadata="---\nname: 'Glasses'\ndescription: Format glasses answers\n---\nInstructions";
  publish(skill.id,1,metadata);
  publish('local-skill-66666666-2222-3333-4444-555555555555',1,metadata);
  await assert.rejects(findGlassesSkill(automationDir,'',home),/More than one/);
});

const skillMarkdown='---\nname: glasses\ndescription: Display glasses responses\n---\nInstructions';
test('finds unmanaged workspace skill without any published local library',async t=>{
  const {automationDir,home,register,file}=await skillProfile(t);
  const workspace=register('home');
  await file(workspace,'.agents/skills/glasses/SKILL.md',skillMarkdown);
  assert.deepEqual(await findGlassesSkill(automationDir,'home',home),{id:'workspace:glasses',name:'glasses'});
});
test('uses real installed skill ID from agent lock, not a guessed workspace ID',async t=>{
  const {automationDir,home,register,file}=await skillProfile(t);
  const workspace=register('home');
  await file(workspace,'.agents/skills/glasses/SKILL.md',skillMarkdown);
  await file(workspace,'.openbot/skills-lock.json',JSON.stringify({skills:{published:{skillId:'real-marketplace-id',slug:'glasses',name:'Glasses'}}}));
  assert.deepEqual(await findGlassesSkill(automationDir,'home',home),{id:'real-marketplace-id',name:'Glasses'});
});
test('shared home skills are native references and workspace skill takes precedence',async t=>{
  const {automationDir,home,register,file}=await skillProfile(t);
  const workspace=register('home');
  await file(home,'.agents/skills/glasses/SKILL.md',skillMarkdown);
  assert.deepEqual(await findGlassesSkill(automationDir,'home',home),{id:'home:glasses',name:'glasses'});
  await file(workspace,'.opencode/skills/glasses/SKILL.md',skillMarkdown);
  assert.deepEqual(await findGlassesSkill(automationDir,'home',home),{id:'workspace:glasses',name:'glasses'});
});
test('disabled installed skills cannot sneak back through their workspace or home copy',async t=>{
  const {automationDir,home,register,file}=await skillProfile(t);
  const workspace=register('home');
  await file(workspace,'.agents/skills/glasses/SKILL.md',skillMarkdown);
  await file(home,'.agents/skills/glasses/SKILL.md',skillMarkdown);
  await file(workspace,'.openbot/skills-lock.json',JSON.stringify({skills:{published:{skillId:skill.id,slug:'glasses',name:'Glasses',enabled:false}}}));
  await assert.rejects(findGlassesSkill(automationDir,'home',home),/not found/);
});
test('skill lookup uses target agent workspace and provider folders only',async t=>{
  const {automationDir,home,register,file}=await skillProfile(t);
  const first=register('home');register('other');const claude=register('claude','claude');
  await file(first,'.opencode/skills/glasses/SKILL.md',skillMarkdown);
  await file(claude,'.opencode/skills/glasses/SKILL.md',skillMarkdown);
  assert.equal((await findGlassesSkill(automationDir,'home',home)).id,'workspace:glasses');
  await assert.rejects(findGlassesSkill(automationDir,'other',home),/not found/);
  await assert.rejects(findGlassesSkill(automationDir,'claude',home),/not found/);
});
test('bridge caches skill references separately for each agent',async t=>{
  const calls=[];
  const {call,received}=await fixture(t,{allowedAgents:[],resolveSkill:async agent=>{calls.push(agent);return {...skill,id:`skill-for-${agent}`};}});
  for(const agent of ['home','other','home'])await call(`/v1/agents/${agent}/messages`,{text:GLASSES_PREFIX+'Check',clientMessageId:`cache-${agent}`});
  assert.deepEqual(calls,['home','other']);
  assert.match(received[1].body.text,/skill:skill-for-other/);
  assert.match(received[2].body.text,/skill:skill-for-home/);
});

// Exercise the outbound phone relay from the existing host transport CI job.
await import('../link/relay.test.mjs')
