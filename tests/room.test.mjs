import test from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import {once} from 'node:events';
import {setTimeout as sleep} from 'node:timers/promises';
import {WebSocket} from 'ws';
import {launch, peer, ready, until, wav} from './common.mjs';

test('authenticated room, upload, playback barrier, seek, controls, reconnect, cleanup',async t=>{
  const host=await launch('build/test-jars/syncwave.jar');
  t.after(()=>host.close());
  const base=host.url.origin;
  const auto=await fetch(base);
  assert.equal(auto.status,200);
  assert.match(auto.headers.get('Content-Security-Policy'),/frame-ancestors 'none'/);
  assert(!(await auto.text()).includes(host.url.hash));
  const pair=pin=>fetch(base+'/pair',{method:'POST',body:pin,headers:{'Content-Type':'application/json'}});
  assert.equal((await pair('bad')).status,403);
  assert.equal((await fetch(base+'/api/upload',{method:'POST',body:'oops'})).status,403);
  assert.equal((await fetch(base+'/upnp/device.xml')).status,404);
  assert.equal((await fetch(base+'/%2e%2e%2fprivate.txt')).status,404);
  assert.equal((await fetch(base+'/app.mjs',{headers:{Origin:'https://example.org'}})).status,403);
  const a=await peer(host.url,'Android');
  t.after(()=>a.close());
  assert(a.info.owner);
  assert.equal(a.info.urls.length,0);
  const key=(await (await pair(a.info.pin)).json()).key;
  assert.equal(key,a.info.key);
  assert.notEqual(key,host.url.hash.slice(1));
  const music=(secret,body)=>fetch(base+'/api/music',{method:'POST',headers:{Authorization:'Bearer '+secret},body:JSON.stringify(body)});
  const owner=host.url.hash.slice(1);
  assert.equal((await music(key,{source:'cloud',op:'lists'})).status,403);
  assert.equal((await music(key,{source:'cloud',op:'session'})).status,403);
  assert.equal((await music(key,{source:'cloud',op:'enqueue',id:'1'})).status,403);
  assert.deepEqual(await (await music(owner,{source:'cloud',op:'session'})).json(),{connected:false});
  assert.equal((await music(owner,{source:'cloud',op:'enqueue',id:'bad'})).status,400);
  assert.equal((await music(owner,{source:'cloud',op:'play',id:'1&url=bad'})).status,400);
  assert.equal((await music(owner,{source:'soda',op:'lists'})).status,400);
  assert.equal((await music(owner,{op:'resolve',text:'https://music.163.com.evil.example/song?id=1'})).status,400);
  for (const [text,source,op,id] of [
    ['分享 https://music.163.com/#/playlist?id=3778678','cloud','tracks','3778678'],
    ['https://music.163.com/song?id=242','cloud','play','242'],
    ['https://music.163.com/user/home?id=123','cloud','lists','123'],
    ['https://music.douyin.com/qishui/share/track?track_id=7079108541549643812','soda','play','7079108541549643812']
  ]) {
    const result=await (await music(owner,{op:'resolve',text})).json();
    assert.deepEqual([result.source,result.op,result.id],[source,op,id]);
  }
  const url=new URL(base+'/#'+key);
  const b=await peer(url,'iPhone');
  t.after(()=>b.close());
  assert(!b.info.owner);
  b.send('cast',{enabled:true});
  await until(()=>b.notes.some(x=>x.includes('建房设备')),'guest cannot enable cast');
  await ready(a);
  a.send('play');
  await a.where(s=>s.mode==='loading','waiting for second device');
  await ready(b);
  await b.where(s=>s.mode==='playing','start');
  assert.equal(a.state.at,b.state.at);
  assert.equal(a.state.rev,b.state.rev);
  b.send('volume',{value:31});
  await a.where(s=>s.level===31,'volume');
  assert(a.state.levelAt>0);
  b.send('seek',{ms:9300});
  await a.where(s=>s.pos===9300,'seek');
  a.send('pause');
  await b.where(s=>s.mode==='paused' && s.pos>=9300,'pause');
  b.close();
  await a.where(s=>s.devices.length===1,'disconnected');
  const c=await peer(url,'returning');
  t.after(()=>c.close());
  assert.equal(c.state.level,31);
  assert.equal(c.state.pos,a.state.pos);
  for(const text of ['网易云 https://163cn.tv/demo/','QQ https://y.qq.com/a/','汽水 https://qishui.douyin.com/s/demo/']) {
    c.send('share',{text});
    await a.where(s=>s.suggestion?.label===text.split(' ')[0],'share');
  }
  c.send('dismiss');
  await a.where(s=>!s.suggestion,'dismiss');
  c.send('share',{text:'https://not-a-music-site.invalid/'});
  await until(()=>c.notes.some(x=>x.includes('分享链接')),'invalid request');
  await assert.rejects(c.upload(Buffer.alloc(64)),/415/);
  const song=wav(.8);
  const track=await c.upload(song,'试音 <safe> 🎵.wav');
  await a.where(s=>s.track.id===track.id,'uploaded track');
  assert.equal(track.name,'试音 <safe> 🎵.wav');
  const path='/api/track/'+track.id;
  assert.equal((await fetch(base+path)).status,403);
  const res=await a.request(path);
  assert.equal(res.headers.get('Content-Disposition'),null);
  assert.deepEqual(Buffer.from(await res.arrayBuffer()),song);
  await assert.rejects(c.request('/api/direct',{method:'POST',body:base+'/'}),/422/);
  await assert.rejects(c.request('/api/direct',{method:'POST',body:'http://127.0.0.1/example.mp3'}),/422/);
  const next=await a.upload(wav(3,600),'下一首.wav');
  for (const p of [a,c]) p.ready(track.id,800);
  c.send('play');
  await a.where(s=>s.mode==='playing' && s.track.id===track.id,'short song');
  await c.where(s=>s.mode==='loading' && s.track.id===next.id,'auto next');
  for(const p of [a,c]) p.ready(next.id,3000);
  await a.where(s=>s.mode==='playing' && s.track.id===next.id,'next started');
  a.send('remove',{id:track.id});
  await c.where(s=>s.queue.length===1,'delete');
  await assert.rejects(c.request(path),/404/);
  a.send('remove',{id:next.id});
  await c.where(s=>s.queue.length===0 && s.track.id==='demo' && s.mode==='paused','back to demo');
  for(let i=0;i<9;i++) assert.equal((await pair('wrong')).status,403);
  assert.equal((await pair(a.info.pin)).status,200);
  for(let i=0;i<9;i++) assert.equal((await pair('wrong')).status,403);
  assert.equal((await pair(a.info.pin)).status,200);
  for(let i=0;i<10;i++) await pair('wrong');
  assert.equal((await pair(a.info.pin)).status,429);
});

test('WebSocket rejects a wrong token and cross-site origin',async t=>{
  const host=await launch('build/test-jars/syncwave.jar');
  t.after(()=>host.close());
  for (const [key,origin] of [['abc',host.url.origin],[host.url.hash.slice(1),'https://example.org']]) {
    const socket=new WebSocket('ws://'+host.url.host+'/socket',['sw1','key.'+key],{origin});
    const [error]=await once(socket,'error');
    assert.match(error.message,/403/);
  }
});

test('HTTP line reader rejects bare CR with 400 and closes cleanly on CR+EOF',async t=>{
  const host=await launch('build/test-jars/syncwave.jar');
  t.after(()=>host.close());
  const raw=(payload,halfClose=false)=>new Promise((resolve,reject)=>{
    const s=net.connect(Number(host.url.port),host.url.hostname);
    let data='';
    s.setEncoding('utf8');
    s.on('data',c=>{data+=c;});
    s.on('error',reject);
    s.on('end',()=>resolve(data));
    s.on('connect',()=>{ if (halfClose) s.end(payload); else s.write(payload); });
  });
  assert.match(await raw('GET / HTTP/1.1\rHost: localhost\r\n\r\n'),/^HTTP\/1\.1 400 /);
  assert.equal(await raw('GET / HTTP/1.1\r',true),'');
});

test('host can disable local playback while guest devices play in sync',async t=>{
  const host=await launch('build/test-jars/syncwave.jar');
  t.after(()=>host.close());
  const pc=await peer(host.url,'Windows 电脑');
  t.after(()=>pc.close());
  const url=new URL(host.url.origin+'/#'+pc.info.key);
  const phone1=await peer(url,'iPhone 1');
  const phone2=await peer(url,'iPhone 2');
  t.after(()=>{phone1.close(); phone2.close();});
  pc.send('playback',{id:pc.info.id,enabled:false});
  await phone1.where(s=>s.devices.find(d=>d.id===pc.info.id)?.playback===false,'host playback disabled');
  await ready(phone1);
  await ready(phone2);
  pc.send('play');
  await phone1.where(s=>s.mode==='playing','phones play without host ready');
  assert.equal(phone1.state.at,phone2.state.at);
  pc.send('playback',{id:pc.info.id,enabled:true});
  await pc.where(s=>s.devices.find(d=>d.id===pc.info.id)?.playback===true,'host playback re-enabled');
});
