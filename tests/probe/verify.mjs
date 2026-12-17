import {peer,until} from '../common.mjs';
import {execFileSync} from 'node:child_process';
import {setTimeout as wait} from 'node:timers/promises';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';

const emulator=process.env.ANDROID_SERIAL;
if (!/^emulator-\d+$/.test(emulator)) throw new Error('Select an isolated test emulator');
const adb = (...args)=>execFileSync('adb',['-s',emulator,'shell',...args],{encoding:'utf8',windowsHide:true});
const url = new URL('http://127.0.0.1:8765/'+readFileSync('build/invitation','utf8').trim());
const p = await peer(url,'Audio probe');
const launch = block=>adb('am','start','-W','-S','-n','app.syncwave.probe/.Tone','--ez','private',String(block));
const outputLevel=()=>adb('cmd','media_session','volume','--stream','3','--get').match(/volume is (\d+)/)?.[1];
const initial = outputLevel();
try {
  assert(p.state.live && p.info.android && !p.info.owner);
  console.log('Starting permitted 440 Hz source',p.state.liveStatus);
  launch(false);
  await until(()=>p.frames.length >= 250,'2.5 seconds of received audio',10000);
  let crossings=0, n=0, peak=0, last=0, gaps=0;
  const packets=p.frames.slice(20,240);
  const t0 = packets[0].readDoubleLE(8);
  for(let i=0;i<packets.length;i++) {
    const frame=packets[i];
    if (i && frame.readUInt32LE(0)!==packets[i-1].readUInt32LE(0)+1) gaps++;
    assert.equal(frame.readUInt32LE(4),48000);
    for(let j=16;j<frame.length;j+=4) {
      const s=frame.readInt16LE(j);
      peak=Math.max(peak,Math.abs(s));
      if(s>=0 && last<0) crossings++;
      last=s;
      n++;
    }
  }
  // A virtual audio device may occasionally insert silent buffers. Estimate the dominant
  // frequency in 100 ms windows, and report silence separately from transport packet loss.
  const all=packets.flatMap(b=>Array.from({length:(b.length-16)/4},(_,i)=>b.readInt16LE(16+4*i)));
  const silent=all.filter(s=>Math.abs(s)<2).length / all.length;
  function power(hz) {
    const coefficient=2*Math.cos(2*Math.PI*hz/48000);
    let sum=0;
    for(let k=0;k<all.length;k+=4800) {
      let a=0,b=0;
      for(let j=k;j<Math.min(k+4800,all.length);j++) {
        const y=all[j]+coefficient*a-b;
        b=a; a=y;
      }
      sum+=a*a+b*b-coefficient*a*b;
    }
    return sum;
  }
  const spectrum=Array.from({length:81},(_,i)=>[400+i,power(400+i)]).sort((a,b)=>b[1]-a[1]);
  const hz=spectrum[0][0];
  console.log({n,peak,hz,gaps,silent,zeroCrossingHz:48000*crossings/n,
    firstToLastMs:packets.at(-1).readDoubleLE(8)-t0,status:p.state.liveStatus});
  assert(peak>50 && Math.abs(hz-440)<=2 && silent<0.15 && gaps<10);
  if (p.state.linkVolume) {
    p.send('volume',{value:47});
    await wait(500);
    console.log('Requested 47%, Android 15-step media volume =',outputLevel());
    assert.equal(outputLevel(),'7');
    p.send('volume',{value:Math.round(+initial*100/15)});
    await wait(550);
  }
  if (p.state.canControl) {
    const status=()=>adb('logcat','-d','-s','SyncWaveProbe:I').trim().split('\n').at(-1);
    for (const [key,message] of [['toggle','status=2'],['toggle','status=3'],['next','next'],['prev','prev']]) {
      p.send('media',{action:key});
      await wait(680);
      const line=status();
      assert(line?.includes(message),key+': '+line);
    }
    console.log('PASS Android media key delivery via the active session');
  }
  launch(true);
  await wait(4900);
  const count=p.count;
  await wait(800);
  console.log('Blocked app extra packets:',p.count-count,'status:',p.state.liveStatus);
  assert.equal(count,p.count);
  assert.match(p.state.liveStatus,/未检测到声音/);
} finally {
  adb('am','force-stop','app.syncwave.probe');
  if (initial && outputLevel()!==initial) adb('cmd','media_session','volume','--stream','3','--set',initial);
  p.close();
}
