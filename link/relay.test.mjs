import test from 'node:test'
import assert from 'node:assert/strict'
import {mkdtempSync,readFileSync,rmSync,statSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import https from 'node:https'
import net from 'node:net'
import {once} from 'node:events'
import {spawn} from 'node:child_process'
import {fileURLToPath} from 'node:url'
import {createInterface} from 'node:readline'
const dir=mkdtempSync(join(tmpdir(),'link-'))
process.env.OPENBOT_LINK_HOME=dir
const {setup,serve,request}=await import('./relay.mjs')
const ip='127.0.0.1'
const portServer=net.createServer().listen(0,ip)
await once(portServer,'listening')
const port=portServer.address().port
portServer.close()
const {key}=setup(ip,port)
const ca=readFileSync(join(dir,'cert.pem'))
function exchange(body={},token=key,cert=ca){
  return new Promise((resolve,reject)=>{
    const req=https.request({host:ip,port,ca:cert,method:'POST',path:'/exchange',
      headers:{authorization:'Bearer '+token,'content-type':'application/json'}},res=>{
      let data=''
      res.on('data',p=>{data+=p})
      res.on('end',()=>resolve({code:res.statusCode,...JSON.parse(data)}))
    })
    req.on('error',reject)
    req.end(JSON.stringify(body))
  })
}
test('host setup and authenticated phone relay',{timeout:15000},async t=>{
  assert.equal(setup(ip,port).key,key)
  assert.throws(()=>setup('8.8.8.8',port))
  const stop=await serve()
  t.after(()=>{stop();rmSync(dir,{recursive:true,force:true})})
  assert.equal(statSync(join(dir,'agent.sock')).mode&0o777,0o600)
  assert.equal((await exchange({},'invalid')).code,403)
  await assert.rejects(exchange({},key,[]))
  const proc=spawn(process.execPath,[fileURLToPath(new URL('./relay.mjs',import.meta.url)),'stdio'])
  t.after(()=>proc.kill())
  const lines=createInterface({input:proc.stdout})[Symbol.asyncIterator]()
  const write=req=>proc.stdin.write(JSON.stringify({jsonrpc:'2.0',...req})+'\n')
  write({id:1,method:'initialize',params:{protocolVersion:'2025-06-18'}})
  assert.equal(JSON.parse((await lines.next()).value).result.serverInfo.name,'openbot-link')
  write({method:'notifications/initialized'})
  const phone=exchange()
  write({id:2,method:'tools/list',params:{}})
  const first=await phone
  assert.equal(first.request.method,'tools/list')
  const listing={jsonrpc:'2.0',id:2,result:{tools:[{name:'glasses_status'},{name:'notify_user'}]}}
  const next=exchange({ticket:first.ticket,answer:listing})
  assert.deepEqual(JSON.parse((await lines.next()).value),listing)
  write({id:3,method:'tools/call',params:{name:'notify_user',arguments:{mode:'alert'}}})
  const job=await next
  assert.notEqual(first.ticket,job.ticket)
  assert.equal(job.request.params.name,'notify_user')
  const native=request({jsonrpc:'2.0',id:4,method:'tools/call',params:{name:'glasses_status'}})
  const fresh=await exchange({ticket:first.ticket,answer:listing})
  assert.equal(fresh.request.id,4)
  const reply=id=>({jsonrpc:'2.0',id,result:{content:[{type:'text',text:'accepted'}]}})
  const pending=exchange({ticket:fresh.ticket,answer:reply(4)}).catch(()=>{})
  assert.deepEqual(await native,reply(4))
  const last=exchange({ticket:job.ticket,answer:reply(3)}).catch(()=>{})
  assert.deepEqual(JSON.parse((await lines.next()).value),reply(3))
  assert.equal((await request({id:5,method:'forbidden'})).error.code,-32601)
  proc.stdin.end()
  void pending;void last
})
