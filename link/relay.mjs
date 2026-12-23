#!/usr/bin/env node
// Node 20+. HTTPS is phone-initiated. Echo uses a user-only Unix socket via stdio.
import {createServer as httpsServer} from 'node:https'
import {createServer, createConnection, isIPv4} from 'node:net'
import {mkdirSync,readFileSync,writeFileSync,chmodSync,existsSync,unlinkSync,copyFileSync,realpathSync} from 'node:fs'
import {homedir} from 'node:os'
import {join,resolve} from 'node:path'
import {fileURLToPath} from 'node:url'
import {execFileSync} from 'node:child_process'
import {randomUUID,randomBytes,timingSafeEqual,X509Certificate} from 'node:crypto'
import {createInterface} from 'node:readline'
process.umask(0o077)
const root=process.env.OPENBOT_LINK_HOME || join(homedir(),'.config','openbot-link')
const here=fileURLToPath(import.meta.url)
const path=n=>join(root,n)
const read=n=>readFileSync(path(n),'utf8').trim()
const socket=path('agent.sock')
const max=16*1024*1024
const rpcError=(id,message,code=-32000)=>({jsonrpc:'2.0',id,error:{code,message}})
function requireLocal(ip,port){
  if(!isIPv4(ip)||! /^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.|100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\.|127\.)/.test(ip))
    throw Error('Use the private LAN or VPN IPv4 address of this host.')
  if(!Number.isInteger(port)||port<1024||port>65535)throw Error('Choose a port from 1024 to 65535.')
}
export function setup(ip,port=8789) {
  mkdirSync(root,{recursive:true,mode:0o700})
  chmodSync(root,0o700)
  const prior=existsSync(path('config.json'))?JSON.parse(read('config.json')):null
  ip=ip||prior?.ip
  port=Number(port??prior?.port??8789)
  requireLocal(ip,port)
  if(!prior || prior.ip!==ip || !existsSync(path('cert.pem')) || !existsSync(path('key.pem'))){
    execFileSync('openssl',['req','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1',
      '-nodes','-days','730','-sha256','-subj','/CN=OpenBot Link','-addext','subjectAltName=IP:'+ip,
      '-addext','basicConstraints=critical,CA:TRUE','-keyout',path('key.pem'),'-out',path('cert.pem')],{stdio:'pipe'})
  }
  const cfg={ip,port,key:prior?.key||randomBytes(32).toString('base64url')}
  writeFileSync(path('config.json'),JSON.stringify(cfg),{mode:0o600})
  return cfg
}
function pairing(){
  const {ip,port,key}=JSON.parse(read('config.json'))
  const cert=new X509Certificate(read('cert.pem')).raw.toString('base64')
  console.log('Copy this private pairing code to OpenBot Link on your phone only:')
  console.log(['https://'+ip+':'+port,key,cert].join('|'))
  console.log('\nEcho stdio MCP configuration (no secret):')
  console.log(JSON.stringify({mcpServers:{'openbot-link':{command:process.execPath,args:[existsSync(path('relay.mjs'))?path('relay.mjs'):here,'stdio']}}},null,2))
}
function install(ip,port){
  const prior=existsSync(path('config.json'))?JSON.parse(read('config.json')):null
  setup(ip,port??prior?.port??8789)
  if(resolve(here)!==resolve(path('relay.mjs')))copyFileSync(here,path('relay.mjs'))
  const folder=join(homedir(),'.config','systemd','user')
  mkdirSync(folder,{recursive:true})
  const quote=s=>'"'+s.replace(/[%]/g,'%%').replace(/["\\]/g,'\\$&')+'"'
  writeFileSync(join(folder,'openbot-link.service'),[
    '[Unit]','Description=OpenBot Link phone relay','After=network-online.target','StartLimitIntervalSec=0','',
    '[Service]','ExecStart='+quote(process.execPath)+' '+quote(path('relay.mjs'))+' serve',
    'Restart=on-failure','RestartSec=5','UMask=0077','NoNewPrivileges=yes','',
    '[Install]','WantedBy=default.target',''].join('\n'))
  for(const args of [['daemon-reload'],['enable','openbot-link.service'],['restart','openbot-link.service']]){
    execFileSync('systemctl',['--user',...args],{stdio:'inherit'})
  }
  pairing()
}
function same(a,b){
  const x=Buffer.from(a||''),y=Buffer.from(b)
  return x.length===y.length && timingSafeEqual(x,y)
}
function send(res,code,obj){
  if(res.destroyed||res.writableEnded)return
  res.writeHead(code,{'Content-Type':'application/json','Cache-Control':'no-store'})
  res.end(JSON.stringify(obj))
}
function listen(server,...params){
  return new Promise((ok,fail)=>{
    server.once('error',fail)
    server.listen(...params,()=>{server.off('error',fail);ok()})
  })
}
export async function serve(){
  const {ip,port,key}=JSON.parse(read('config.json'))
  requireLocal(ip,port)
  const waiting=new Map()
  let poll=null, timer
  function flush(){
    if(!poll || poll.destroyed)return
    const item=[...waiting.values()].find(x=>!x.sent)
    if(!item)return
    const res=poll; poll=null; clearTimeout(timer)
    item.sent=true
    send(res,200,{ticket:item.ticket,request:item.request})
  }
  const tls=httpsServer({key:read('key.pem'),cert:read('cert.pem'),minVersion:'TLSv1.2',requestTimeout:20000},async(req,res)=>{
    if(req.method!=='POST'||req.url!=='/exchange'||req.headers.origin||!same(req.headers.authorization,'Bearer '+key)){
      return send(res,403,{})
    }
    try {
      let size=0;const chunks=[]
      for await(const chunk of req){size+=chunk.length;if(size>max)return send(res,413,{});chunks.push(chunk)}
      const {ticket,answer}=JSON.parse(Buffer.concat(chunks).toString())
      const job=waiting.get(ticket)
      if(job?.sent && answer && answer.id===job.request.id)job.finish(answer)
      if(poll)send(poll,200,{})
      clearTimeout(timer);poll=res
      res.on('close',()=>{if(poll===res){poll=null;clearTimeout(timer)}})
      timer=setTimeout(()=>{if(poll===res){poll=null;send(res,200,{})}},20000)
      flush()
    }catch{send(res,400,{})}
  })
  tls.keepAliveTimeout=30000
  await listen(tls,port,ip)
  // Only the holder of the installed user account may submit requests.
  if(existsSync(socket))unlinkSync(socket)
  const local=createServer(conn=>{
    conn.on('error',()=>conn.destroy())
    conn.setTimeout(30000,()=>conn.destroy())
    conn.setEncoding('utf8')
    let data='',accepted=false
    conn.on('data',part=>{
      if(accepted)return
      data+=part
      if(data.length>max)return conn.destroy()
      if(!data.includes('\n'))return
      accepted=true
      let req
      try{req=JSON.parse(data)}catch{return conn.destroy()}
      const reply=obj=>{if(!conn.destroyed)conn.end(JSON.stringify(obj)+'\n')}
      if(!req||!['tools/call','tools/list'].includes(req.method))return reply(rpcError(req?.id,'Unknown method',-32601))
      if(waiting.size>=12)return reply(rpcError(req.id,'Phone busy'))
      const ticket=randomUUID()
      const item={ticket,request:req,sent:false}
      let deadline
      item.finish=obj=>{clearTimeout(deadline);waiting.delete(ticket);reply(obj)}
      deadline=setTimeout(()=>item.finish(rpcError(req.id,item.sent?'Delivery uncertain. Do not repeat automatically.':'Phone offline. Open OpenBot Link.')),23000)
      const offline=setTimeout(()=>{
        if(!item.sent && waiting.has(ticket))item.finish(rpcError(req.id,'Phone offline. Open OpenBot Link.'))
      },3500)
      conn.once('close',()=>{clearTimeout(deadline);clearTimeout(offline);waiting.delete(ticket)})
      waiting.set(ticket,item)
      flush()
    })
  })
  try{await listen(local,socket)}catch(e){tls.close();throw e}
  chmodSync(socket,0o600)
  return ()=>{clearTimeout(timer);local.close();tls.close();tls.closeAllConnections()}
}
export function request(req){
  return new Promise(resolve=>{
    const c=createConnection(socket)
    c.setTimeout(26000,()=>c.destroy())
    c.setEncoding('utf8')
    let answer=''
    c.on('connect',()=>c.write(JSON.stringify(req)+'\n'))
    c.on('data',part=>{answer+=part;if(answer.length>max)c.destroy()})
    c.on('error',()=>{})
    c.on('close',()=>{
      try{resolve(JSON.parse(answer))}
      catch{resolve(rpcError(req.id,'Relay unavailable or reply lost. Check the service before retrying.'))}
    })
  })
}
async function stdio(){
  for await(const line of createInterface({input:process.stdin,crlfDelay:Infinity})){
    let req
    try{req=JSON.parse(line)}catch{console.log(JSON.stringify(rpcError(null,'Invalid JSON',-32700)));continue}
    if(!req||req.id===undefined)continue
    let response
    if(['initialize','ping'].includes(req.method)){
      const supported=['2024-11-05','2025-03-26','2025-06-18','2025-11-25']
      response={jsonrpc:'2.0',id:req.id,result:req.method==='ping'?{}:{
        protocolVersion:supported.includes(req.params?.protocolVersion)?req.params.protocolVersion:'2025-06-18',
        capabilities:{tools:{}},serverInfo:{name:'openbot-link',version:'0.4.0'}}}
    }else response=await request(req)
    console.log(JSON.stringify(response))
  }
}
if(process.argv[1] && realpathSync(process.argv[1])===here){
  const [action,ip,port]=process.argv.slice(2)
  switch(action){
    case 'install':install(ip,port);break
    case 'pair':pairing();break
    case 'serve':await serve();break
    case 'stdio':await stdio();break
    case 'check':{
      const result=await request({jsonrpc:'2.0',id:1,method:'tools/list',params:{}})
      if(!result.result?.tools){console.error(result.error?.message||'Failed to list tools');process.exitCode=1}
      else console.log(result.result.tools.map(t=>t.name).join('\n'))
      break
    }
    default:console.error('node link/relay.mjs install PRIVATE_IP [PORT] | pair | check | serve | stdio');process.exitCode=1
  }
}
