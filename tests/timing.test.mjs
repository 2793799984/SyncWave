import test from 'node:test';
import assert from 'node:assert/strict';
import {Clock, median, plan, position, correction, outputDelay, OutputClock, planPacket} from '../web/timing.mjs';
import {Player} from '../web/player.mjs';
import {pcmWave} from '../web/wav.mjs';
import {wav} from './common.mjs';

test('NTP rejects asymmetrical outliers and stale samples',()=>{
  const clock=new Clock();
  const delta=12724.75;
  for (let i=0;i<50;i++) {
    const t=i*130;
    const f=i%3===0 ? 8+i : 2, r=2;
    clock.observe(t,t+delta+f,t+delta+f+1,t+f+1+r);
  }
  assert(clock.locked);
  assert(Math.abs(clock.offset-delta)<0.1);
  clock.observe(1,9000,8000,2);
  clock.observe(1,Infinity,Infinity,2);
  clock.observe(1,1,1,10001);
  assert(Math.abs(clock.offset-delta)<0.1);
  clock.observe(40000,40052,40053,40005);
  assert.equal(clock.offset,50);
  assert.equal(clock.locked,false);
  assert.equal(median([10,1,5,3]),4);
});

test('scheduling compensates output pipeline and late/deferred joins',()=>{
  const state={mode:'playing',track:{ms:32000},pos:5000,at:12000};
  for (const now of [11600,11990,12010,12200,14000]) for (const latency of [2,30,150,450]) {
    for (const trim of [-180,0,85]) {
      const {when,offset}=plan(state,now,1.5,latency,trim);
      assert(when>=1.515);
      const audible=now+(when-1.5)*1000+latency;
      assert(Math.abs(offset*1000-position(state,audible,trim))<0.0001);
    }
  }
  assert.equal(position({...state,mode:'paused'},16000),5000);
  assert.equal(position(state,1e5),32000);
});

test('output timestamp is bounded and stale WebKit timestamps are ignored',()=>{
  const ctx={currentTime:10,baseLatency:.005,outputLatency:.02,getOutputTimestamp:()=>({contextTime:9.955,performanceTime:985})};
  assert(Math.abs(outputDelay(ctx,1000)-30)<1e-6);
  ctx.getOutputTimestamp=()=>({contextTime:0.002,performanceTime:1000});
  assert.equal(outputDelay(ctx,1000),25);
  ctx.getOutputTimestamp=()=>({contextTime:9.997,performanceTime:1810});
  assert.equal(outputDelay(ctx,1000),25);
  assert.equal(outputDelay({},1000),18);
});

test('output mapping tracks speaker time across render blocks, dropped stamps and route changes',()=>{
  const audio=new OutputClock();
  const ctx={baseLatency:.005,outputLatency:.020};
  assert.equal(audio.sample(ctx,1000,1),25);
  for (let i=1;i<=12;i++) {
    const now=1000+i*150;
    const t=(now+(i%2?7:-6))/1000;
    const delay=i>=9?95:42;
    ctx.getOutputTimestamp=()=>i===5 ? {} : {
      performanceTime:now-15,contextTime:(now-15-delay-(i===4?83:0))/1000
    };
    const lag=audio.sample(ctx,now,t);
    if (i===9||i===10) continue;
    const {when}=plan({at:now+200,pos:0},now,t,lag,0);
    assert(Math.abs(when*1000+delay-now-200)<.001);
  }
  ctx.getOutputTimestamp=()=>{ throw Error('device removed'); };
  assert.equal(audio.sample(ctx,5000,4),25);
  audio.reset();
  assert.equal(audio.sample(ctx,5001,4),25);
});

test('player ignores a single clock spike and realigns a sustained audible offset',t=>{
  const player=new Player({locked:true},()=>{},null,()=>{},()=>{});
  t.after(()=>player.dispose());
  let now=1000;
  const ctx={state:'running',currentTime:1};
  let starts=0;
  ctx.createGain=()=>({connect(){},disconnect(){},gain:{
    setValueAtTime(){},linearRampToValueAtTime(){},cancelScheduledValues(){},setTargetAtTime(){}}});
  ctx.createBufferSource=()=>({connect(){},disconnect(){},start(){starts++;},stop(){},playbackRate:{setValueAtTime(){}}});
  Object.assign(player,{ctx,online:true,allowed:true,bufferId:'demo',buffer:{duration:32},latency:35,delay:-12,
    state:{rev:1,mode:'playing',track:{id:'demo'},pos:0,at:1200},
    measure:()=>({t:ctx.currentTime,now})});
  player.apply();
  for (const skew of [0,0,0,72,0,0,0,34,34,34]) {
    ctx.currentTime+=.15;
    now=ctx.currentTime*1000+skew;
    assert.equal(starts,1);
    player.check();
  }
  assert.equal(starts,2);
  const v=player.voice;
  const audible=now+(v.when-ctx.currentTime)*1000+player.latency;
  assert(Math.abs(v.offset*1000-(audible-player.state.at-player.delay))<.001);
});

test('automatic timing can be suspended and resumed independently of manual trim',t=>{
  const player=new Player({locked:true},()=>{},null,()=>{},()=>{});
  t.after(()=>player.dispose());
  const rates=[];
  const voice={when:0,anchor:0,offset:0,speed:1,node:{playbackRate:{setValueAtTime:r=>rates.push(r)}}};
  const ctx={state:'running',currentTime:1};
  Object.assign(player,{ctx,voice,allowed:true,online:true,delay:25,latency:30,
    state:{mode:'playing',pos:0,at:0},measure:()=>({t:ctx.currentTime,now:ctx.currentTime*1000})});
  const step=()=>{ctx.currentTime+=.15;player.check();};
  assert.equal(player.autoSync,true);
  step();step();step();
  assert(voice.speed>1);
  ctx.currentTime+=.1;
  const position=voice.offset+(ctx.currentTime-voice.anchor)*voice.speed;
  player.setLocal('autoSync',false);
  assert.equal(rates.at(-1),1);
  assert.equal(voice.offset,position);
  player.latency=90;
  step();step();step();step();
  assert.equal(player.voice,voice);
  assert.equal(voice.speed,1);
  player.latency=25;
  player.setLocal('autoSync',true);
  step();step();
  assert.equal(voice.speed,1);
  player.latency=20;
  step();step();step();
  assert(voice.speed<1);
  assert.equal(player.delay,25);
  player.voice=null;
});

test('small drift is corrected gradually and rate is capped',()=>{
  assert.equal(correction(1.3),1);
  assert.equal(correction(100),1.005);
  assert.equal(correction(-400),.995);
  let err=24;
  for (let i=0;i<50;i++) err-=(correction(err)-1)*480;
  assert(Math.abs(err)<3);
});

test('live packets never overlap under variable output latency',()=>{
  for (const lag of [.015,.086,.18]) {
    let end=0;
    for (let i=0;i<1200;i++) {
      const now=5+Math.floor(i/2)*.02+(i%7===2?.002:0);
      const target=5+i*.01+.055-lag;
      const p=planPacket(now,end,target,.01);
      assert(p);
      assert(p.when>=end-1e-8 && p.when>=now);
      assert(p.when-now<.18);
      end=p.when+.01/p.rate;
    }
    assert.equal(planPacket(12,14,12.1,.01),null);
  }
});

test('PCM WAV reader preserves sample rate, peaks and boundaries',()=>{
  const createBuffer=(channels,length,sampleRate)=>{
    const data=Array.from({length:channels},()=>new Float32Array(length));
    return {channels,length,sampleRate,getChannelData:i=>data[i]};
  };
  const ctx={createBuffer};
  const b=wav(.2,1000);
  const buffer=b.buffer.slice(b.byteOffset,b.byteOffset+b.length);
  const result=pcmWave(ctx,buffer);
  assert.equal(result.sampleRate,24000);
  assert.equal(result.length,4800);
  assert.equal(result.getChannelData(0)[6],3000/32768);
  assert.equal(pcmWave(ctx,buffer.slice(0,41)),null);
  assert.equal(pcmWave(ctx,buffer.slice(0,55)),null);
  const invalid=buffer.slice(0);
  new DataView(invalid).setUint16(32,0,true);
  assert.equal(pcmWave(ctx,invalid),null);
});

test('Player clamps retiring voices on rapid play and clears timers on dispose',t=>{
  const prevStorage=globalThis.localStorage;
  const store=new Map();
  globalThis.localStorage={getItem:k=>store.get(k)??null,setItem:(k,v)=>store.set(k,String(v))};
  t.after(()=>{ if (prevStorage===undefined) delete globalThis.localStorage; else globalThis.localStorage=prevStorage; });
  const nodes=[];
  const gainParam=()=>({value:0,setValueAtTime(){},linearRampToValueAtTime(){},cancelScheduledValues(){},setTargetAtTime(){}});
  const ctx={
    currentTime:10,state:'running',
    createGain:()=>({gain:gainParam(),connect(){},disconnect(){}}),
    createBufferSource:()=>{
      const n={buffer:null,starts:[],stops:[],disconnected:false,playbackRate:{setValueAtTime(){}},
        connect(){},disconnect(){n.disconnected=true;},start(w,o){n.starts.push({w,o});},stop(w){n.stops.push(w);}};
      nodes.push(n);
      return n;
    }
  };
  const clock={locked:true,rtt:2,now:()=>1000};
  const player=new Player(clock,()=>{},async()=>{},()=>{},()=>{});
  t.after(()=>player.dispose());
  Object.assign(player,{ctx,gain:ctx.createGain(),allowed:true,online:true,bufferId:'demo',buffer:{duration:32}});
  player.state={rev:1,mode:'playing',track:{id:'demo',ms:32000},pos:0,at:1000};
  player.apply();
  assert.equal(nodes.length,1);
  player.stop(10.5);
  assert.equal(player.retiring.size,1);
  assert(Math.abs(nodes[0].stops.at(-1)-10.514)<1e-6);
  player.state={rev:2,mode:'playing',track:{id:'demo',ms:32000},pos:1000,at:1000};
  player.apply();
  assert.equal(nodes.length,2);
  const clampedStop=nodes[0].stops.at(-1);
  assert(clampedStop<10.1 && Math.abs(clampedStop-(nodes[1].starts[0].w+0.014))<1e-6);
  player.disconnect();
  assert.equal(player.retiring.size,0);
  assert(nodes[0].disconnected && nodes[1].disconnected);
  player.dispose();
  assert.equal(player.checkTimer,null);
});
