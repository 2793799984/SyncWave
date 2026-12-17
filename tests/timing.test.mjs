import test from 'node:test';
import assert from 'node:assert/strict';
import {Clock, median, plan, position, correction, outputDelay, planPacket} from '../web/timing.mjs';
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
