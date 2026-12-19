import {spawn} from 'node:child_process';
import {once} from 'node:events';
import {existsSync} from 'node:fs';
import {join, resolve} from 'node:path';
import {setTimeout as wait} from 'node:timers/promises';
import WebSocket from 'ws';
import assert from 'node:assert/strict';

export async function launch(jar = 'build/jars/syncwave.jar', args = ['--local','--port=0']) {
  const bin = process.env.JAVA_HOME ? join(process.env.JAVA_HOME,'bin',process.platform === 'win32' ? 'java.exe':'java') : 'java';
  if (!existsSync(jar)) throw new Error('Build the server jar first.');
  const child = spawn(bin,['-jar', resolve(jar), '--headless', '--temporary-music', ...args], {windowsHide:true});
  child.stderr.pipe(process.stderr);
  const url = await new Promise((resolve,reject) => {
    let line = '';
    child.on('exit',code=>reject(new Error('Server quit: '+code)));
    child.on('error',reject);
    child.stdout.on('data',d=>{
      line += d;
      const match = line.match(/LISTEN (http:\/\/[^\s]+)\r?\n/);
      if (match) resolve(new URL(match[1]));
    });
  });
  return {url, async close() {
    if (child.exitCode == null) { const gone = once(child,'exit'); child.kill(); await gone; }
  }};
}

export async function until(fn, label = 'condition', timeout = 5000) {
  const start = performance.now();
  while (performance.now() - start < timeout) {
    const value = await fn();
    if (value) return value;
    await wait(24);
  }
  throw new Error('Timed out: '+label);
}

export async function peer(url, name, active = true) {
  const ws = new WebSocket('ws://' + url.host + '/socket', ['sw1','key.' + url.hash.slice(1)], {origin:url.origin});
  const p = {
    ws, frames:[], notes:[], count:0, bytes:0,
    send(type,fields={}) { ws.send(JSON.stringify({type,...fields})); },
    close() { ws.terminate(); },
    ready(id, ms=30000) { p.send('ready',{id,ms}); },
    async where(predicate,label,timeout) { return until(()=>p.state && predicate(p.state) && p.state,label,timeout); },
    async request(path,options={}) {
      const res = await fetch(url.origin + path, {...options,headers:{...options.headers,Authorization:'Bearer '+url.hash.slice(1)}});
      if (!res.ok) throw new Error('HTTP ' + res.status + ' ' + await res.text());
      return res;
    },
    async upload(data,filename='Test.wav') {
      return (await p.request('/api/upload',{method:'POST',body:data,headers:{'X-Track-Name':encodeURIComponent(filename)}})).json();
    }
  };
  ws.on('message',(buf,binary)=>{
    if (binary) {
      p.count++;
      p.bytes+=buf.length;
      if (p.frames.length < 350) p.frames.push(buf);
      return;
    }
    const data = JSON.parse(buf);
    if (data.type === 'welcome') {
      p.info=data;
      p.send('hello',{name,unlocked:active});
    }
    if (data.type === 'pong') p.pong=data;
    if (data.type === 'state') p.state=data;
    if (data.message) p.notes.push(data.message);
  });
  ws.on('error',e=>p.failure=e);
  await once(ws,'open');
  await p.where(s=>s.devices.some(d=>d.name===name),'joined');
  return p;
}

export function wav(seconds=5, freq=440) {
  const rate=24000, n=Math.floor(rate * seconds);
  const b=Buffer.alloc(44+n*2);
  b.write('RIFF'); b.writeUInt32LE(b.length-8,4); b.write('WAVEfmt ',8);
  b.writeUInt32LE(16,16); b.writeUInt16LE(1,20); b.writeUInt16LE(1,22);
  b.writeUInt32LE(rate,24); b.writeUInt32LE(rate*2,28);
  b.writeUInt16LE(2,32); b.writeUInt16LE(16,34); b.write('data',36); b.writeUInt32LE(n*2,40);
  for (let i=0;i<n;i++) b.writeInt16LE(Math.round(Math.sin(Math.PI*2*i*freq/rate)*3000),44+2*i);
  return b;
}

export async function ready(p,id='demo') {
  p.ready(id,32000);
  const state = await p.where(s=>s.devices.find(d=>d.id===p.info.id)?.ready,'ready');
  assert.equal(state.track.id,id);
}
