import {performance} from 'node:perf_hooks';
import {setTimeout as wait} from 'node:timers/promises';
import {launch,peer,ready,until} from './common.mjs';
import assert from 'node:assert/strict';

const host=await launch();
const all=[];
try{
  const first=await peer(host.url,'owner');
  all.push(first);
  const guest=new URL(host.url.origin+'/#'+first.info.key);
  for(let i=0;i<7;i++) all.push(await peer(guest,'listener '+i));
  for(const p of all) await ready(p);
  first.send('play');
  await Promise.all(all.map(p=>p.where(s=>s.mode==='playing' && s.devices.length===all.length,'playing')));
  assert.equal(new Set(all.map(p=>p.state.at)).size,1);
  const results=[];
  const starts=all.map(()=>new Map());
  for(const [i,p] of all.entries()) {
    p.ws.on('message',(buf,binary)=>{
      if(binary) return;
      const m=JSON.parse(buf);
      if (m.type==='pong') results.push(performance.now()-starts[i].get(m.id));
    });
  }
  for(let i=0;i<120;i++) {
    for (const [j,p] of all.entries()) {
      starts[j].set(i,performance.now());
      p.send('ping',{id:i});
    }
    if (i%4===0) all[i%all.length].send('volume',{value:Math.floor(i/2)});
    if (i%24===0) first.send('seek',{ms:i*100});
    await wait(40);
  }
  await until(()=>results.length===all.length*120,'all ping replies');
  await Promise.all(all.map(p=>p.where(s=>s.level===58 && s.pos===9600,'converged')));
  assert.equal(new Set(all.map(p=>p.state.rev)).size,1);
  results.sort((a,b)=>a-b);
  const q=p=>results[Math.floor(results.length*p)].toFixed(2);
  console.log('PASS',all.length,'clients,',results.length,'loopback pings (ms)',{median:q(.5),p95:q(.95),p99:q(.99)});
}finally{
  for(const p of all) p.close();
  await host.close();
}
