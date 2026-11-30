import http from 'node:http';
import https from 'node:https';
import {readFile} from 'node:fs/promises';
import {timingSafeEqual} from 'node:crypto';
import {homedir} from 'node:os';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';

// A deliberately narrow transport. No model, prompt rewriting, chat history, or tool translation.
export function createBridge({automationDir, token, allowedAgents = [], tls, fetchImpl = fetch}) {
  if (typeof token !== 'string' || token.length < 32) throw new Error('Bridge token must have at least 32 characters');
  const allowed = new Set(allowedAgents);
  function authorized(value) {
    const got = Buffer.from(value || ''), want = Buffer.from(`Bearer ${token}`);
    return got.length === want.length && timingSafeEqual(got, want);
  }
  async function local(path, method, body) {
    // OpenBot rotates both files at each launch. Never cache them.
    const [base, secret] = await Promise.all(['url', 'token'].map(f => readFile(join(automationDir, f), 'utf8')));
    const url = new URL(base.trim());
    if (url.protocol !== 'http:' || url.hostname !== '127.0.0.1' || url.username || url.password || url.pathname !== '/' || url.search || url.hash)
      throw new Error('Invalid OpenBot loopback address');
    return fetchImpl(`${url.origin}${path}`, {method, redirect: 'error', signal: AbortSignal.timeout(8000),
      headers: {Authorization: `Bearer ${secret.trim()}`, ...(body ? {'Content-Type': 'application/json'} : {})},
      ...(body ? {body: JSON.stringify(body)} : {})});
  }
  const handler = async (req, res) => {
    const reply = (status, data) => {res.writeHead(status, {'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff'}); res.end(JSON.stringify(data));};
    if (req.headers.origin) return reply(403, {error:'Browser-origin requests are not supported'});
    if (!authorized(req.headers.authorization)) return reply(401, {error:'Invalid bridge token'});
    try {
      const url = new URL(req.url, 'http://bridge');
      if (url.search) return reply(400, {error:'Query parameters are not supported'});
      const path = url.pathname;
      if (path === '/health' && req.method === 'GET') {
        const response = await local('/v1/agents','GET');
        return reply(response.ok ? 200 : 502, {ok:response.ok, version:'0.1.0'});
      }
      const match = /^\/v1\/agents(?:\/([A-Za-z0-9_.:-]+)(?:\/(messages|pending)|\/deliveries\/([A-Za-z0-9_.:-]+)|\/prompts\/([A-Za-z0-9_.:-]+)\/answer))?$/.exec(path);
      if (!match) return reply(404, {error:'Route is not exposed'});
      const [,agent, operation, delivery, prompt] = match;
      if (agent && allowed.size && !allowed.has(agent)) return reply(403, {error:'Agent is not allowed by this bridge'});
      const expectedMethod = operation === 'messages' || prompt ? 'POST' : 'GET';
      if (req.method !== expectedMethod) return reply(405, {error:'Method not allowed'});
      let body;
      if (expectedMethod === 'POST') {
        if (!/^application\/json(?:;|$)/i.test(req.headers['content-type'] || '')) return reply(415,{error:'JSON required'});
        let size = 0; const chunks = [];
        for await (const chunk of req) {
          size += chunk.length;
          if (size > 32768) {reply(413, {error:'Request is too large'}); req.resume(); return;}
          chunks.push(chunk);
        }
        try {body = JSON.parse(Buffer.concat(chunks).toString());} catch {return reply(400,{error:'Invalid JSON'});}
        if (!body || typeof body !== 'object' || Array.isArray(body)) return reply(400,{error:'Object required'});
        if (operation === 'messages') {
          if (Object.keys(body).some(k => !['text','clientMessageId'].includes(k)) || typeof body.text !== 'string' || !body.text.trim() || body.text.length > 4000 || typeof body.clientMessageId !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(body.clientMessageId))
            return reply(400, {error:'Provide text (1–4000 characters) and a stable clientMessageId'});
          body = {text:body.text.trim(), clientMessageId:body.clientMessageId};
        } else {
          if (Object.keys(body).length !== 1 || !body.answers || typeof body.answers !== 'object' || Array.isArray(body.answers)) return reply(400,{error:'Provide answers'});
          if (!Object.keys(body.answers).length || Object.values(body.answers).some(a => !Array.isArray(a) || !a.length || a.some(v => typeof v !== 'string' || v.length > 4000))) return reply(400,{error:'Invalid answers'});
          // Check freshness, agent ownership, and whether this request needs OpenBot before forwarding.
          const pending = await local(`/v1/agents/${agent}/pending`, 'GET');
          if (!pending.ok) return reply(pending.status, {error:'Could not refresh the pending request'});
          const request = (await pending.json()).prompts?.find(p => p.requestId === prompt);
          if (!request) return reply(409,{error:'This question has expired. Refresh it.'});
          if (request.requiresOpenBot) return reply(403,{error:'Answer this request in OpenBot'});
          const ids = new Set(request.questions?.map(q=>q.id));
          if (Object.keys(body.answers).some(k=>!ids.has(k)) || [...ids].some(k=>!Object.hasOwn(body.answers,k))) return reply(400,{error:'Answer every question in this request'});
        }
      }
      const upstream = await local(path, expectedMethod, body);
      let data;
      try {data = await upstream.json();} catch {return reply(502,{error:'OpenBot returned an unreadable response'});}
      if (!agent && upstream.ok && allowed.size) data = data.filter(a=>allowed.has(a.id));
      reply(upstream.status, data);
    } catch {reply(503,{error:'OpenBot is unavailable. Check that it is running and Local scripts is enabled.'});}
  };
  const server = tls ? https.createServer(tls, handler) : http.createServer(handler);
  server.requestTimeout = 15000; server.headersTimeout = 10000;
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const tokenFile = process.env.BRIDGE_TOKEN_FILE;
  if (!tokenFile) throw new Error('Set BRIDGE_TOKEN_FILE to your private token file');
  const token = (await readFile(tokenFile,'utf8')).trim();
  const automationDir = process.env.OPENBOT_AUTOMATION_DIR || join(homedir(),'.config','OpenBot','automation');
  const tls = process.env.BRIDGE_TLS_CERT && process.env.BRIDGE_TLS_KEY ? {
    cert: await readFile(process.env.BRIDGE_TLS_CERT), key: await readFile(process.env.BRIDGE_TLS_KEY)
  } : undefined;
  const server = createBridge({automationDir, token, tls, allowedAgents:(process.env.BRIDGE_ALLOWED_AGENTS || '').split(',').map(x=>x.trim()).filter(Boolean)});
  const bind = process.env.BRIDGE_BIND || '127.0.0.1';
  server.listen(Number(process.env.BRIDGE_PORT || 8787),bind,()=>console.log(`OpenBot Glasses listening on ${bind}:${server.address().port} (${tls?'HTTPS':'HTTP'})`));
  for (const signal of ['SIGTERM','SIGINT']) process.on(signal,()=>server.close(()=>process.exit(0)));
}
