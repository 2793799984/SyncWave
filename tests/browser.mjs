import {chromium, firefox, webkit} from 'playwright';
import {setTimeout as sleep} from 'node:timers/promises';
import assert from 'node:assert/strict';
import {mkdirSync} from 'node:fs';
import {launch, wav} from './common.mjs';

const engines={chromium,firefox,webkit};
const choice=process.env.SW_BROWSERS?.split(',') || ['chromium','chromium'];
const room=await launch();
const browsers=[];
const errors=[];
mkdirSync('build/screens',{recursive:true});
const screenshot=(page,name)=>page.screenshot({path:'build/screens/'+name+'.png',fullPage:true,animations:'disabled',timeout:20000});
const ui=async (page,id,expected,timeout=12000) => {
  await page.waitForFunction(([id,expected])=>document.getElementById(id)?.textContent===expected,[id,expected],{timeout});
};
async function make(engine,mobile,url) {
  const browser=await engines[engine].launch({headless:true,
    ...(engine==='chromium' && process.env.SW_CHROMIUM ? {executablePath:process.env.SW_CHROMIUM}:{})});
  browsers.push(browser);
  const page=await browser.newPage({
    viewport:mobile ? {width:440,height:956} : {width:1365,height:840},
    isMobile:mobile && engine!=='firefox',hasTouch:mobile,locale:'zh-CN',
    ...(mobile?{userAgent:'Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 Version/18.5 Mobile/15E148 Safari/604.1'}:{})
  });
  page.setDefaultTimeout(20000);
  page.on('pageerror',e=>errors.push(engine+': '+String(e)));
  page.on('requestfailed',r=>console.warn('Request failed',engine,new URL(r.url()).pathname,r.failure()?.errorText));
  page.on('websocket',ws=>ws.on('framesent',({payload})=>{
    if (typeof payload==='string' && payload.includes('"error"')) console.warn('Decoder feedback',engine,payload);
  }));
  // Observe the actual Web Audio calls and signal without changing any production API or playback timing.
  await page.addInitScript(()=>{
    window.starts=[];
    window.gains=[];
    window.sockets=[];
    const W=window.WebSocket;
    window.WebSocket=class extends W { constructor(...args){super(...args);window.sockets.push(this);} };
    if (!window.AudioBufferSourceNode) return;
    const start=AudioBufferSourceNode.prototype.start;
    AudioBufferSourceNode.prototype.start=function(...args) {
      const result=start.apply(this,args);
      if(this.buffer?.duration>.1) {
        const ctx=this.context;
        const t=ctx.currentTime;
        const origin=performance.timeOrigin + performance.now();
        const stamp=ctx.getOutputTimestamp?.();
        const raw=stamp?.contextTime>0 && stamp.performanceTime>0 ?
          (t-stamp.contextTime)*1000 - (performance.now()-stamp.performanceTime) : null;
        const fromApi=((ctx.baseLatency||0)+(ctx.outputLatency||0))*1000;
        // The Linux WebKit port can report performanceTime *in the future* by the full
        // age of the context. That is not an output time for an already rendered sample.
        const age=performance.now()-stamp?.performanceTime;
        const usable=raw!=null && raw>=0 && raw<1000 && age>=-100 && age<=500;
        const estimate=usable ? raw : fromApi;
        const output=origin+(args[0]-t)*1000+estimate;
        window.starts.push({at:origin,when:args[0],lead:(args[0]-t)*1000,offset:args[1]||0,
          output,epoch:output-(args[1]||0)*1000,duration:this.buffer.duration,raw,age,fromApi,usable});
      }
      return result;
    };
    const connect=AudioNode.prototype.connect;
    AudioNode.prototype.connect=function(...args) {
      const result=connect.apply(this,args);
      if(this instanceof GainNode && args[0]===this.context.destination) {
        window.mix=this;
        window.analyser=this.context.createAnalyser();
        connect.call(this,window.analyser);
      }
      return result;
    };
  });
  await page.goto(url,{waitUntil:'domcontentloaded',timeout:60000});
  await page.waitForSelector('#enter:visible',{timeout:30000});
  const webAudio=await page.evaluate(()=>typeof AudioContext==='function' || typeof webkitAudioContext==='function');
  assert(webAudio, engine+' build lacks Web Audio; use Linux WebKit instead of Windows WebKit.');
  await page.click('#enter');
  await page.waitForSelector('#main:visible');
  await page.waitForFunction(()=>document.querySelector('.member.self .tag')?.textContent==='已就绪');
  return page;
}
const voice=page=>page.evaluate(()=>window.starts.at(-1));
const gain=page=>page.evaluate(()=>window.mix.gain.value);
const audio=page=>page.evaluate(()=>{
  const samples=new Float32Array(window.analyser.fftSize);
  window.analyser.getFloatTimeDomainData(samples);
  return Math.max(...samples.map(Math.abs));
});
const checkWidth=page=>page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1);
async function slider(page,id,value) {
  await page.locator('#'+id).evaluate((el,v)=>{
    el.value=v;
    el.dispatchEvent(new Event('input',{bubbles:true}));
    el.dispatchEvent(new Event('change',{bubbles:true}));
  },value);
}
try{
  console.log('Starting',choice.join(' + '));
  const a=await make(choice[0],false,room.url.href);
  const key=await a.evaluate(()=>window.sockets.length);
  assert.equal(key,1);
  await a.click('#invite');
  const pin=await a.locator('#room-code').innerText();
  assert.match(pin,/^\d{6}$/);
  await a.click('#close');
  const response=await fetch(room.url.origin+'/pair',{method:'POST',body:pin,headers:{'Content-Type':'application/json'}});
  assert.equal(response.status,200);
  const url=room.url.origin+'/#'+(await response.json()).key;
  const b=await make(choice[1] || choice[0],true,url);
  const both=[a,b];
  await Promise.all(both.map(p=>ui(p,'device-count','2')));
  await Promise.all(both.map(async p=>{
    assert(await checkWidth(p),'Page overflow');
    assert.equal(new URL(p.url()).hash,'');
    assert.equal(await p.locator('.member').count(),2);
  }));
  console.log('Paired and decoded');
  await screenshot(b,'phone');
  await screenshot(a,'desktop');
  assert.equal(await a.locator('#main > div > [data-slot="card"]').count(),4);
  assert.equal(await b.locator('[data-slot="sidebar-wrapper"]').count(),1,'iOS should use unified dashboard UI');
  await ui(a,'stat-devices','2');
  await a.waitForFunction(()=>document.querySelectorAll('.recharts-bar-rectangle').length>=5);
  assert(await a.evaluate(async()=>{
    await document.fonts.ready;
    return ['Geist','Noto Sans SC UI'].every(name=>[...document.fonts].some(
      face=>face.family.replaceAll('"','')===name && face.status==='loaded'));
  }),'Bundled dashboard fonts must load');
  const positions=await a.locator('[data-sidebar=menu-button] > svg').evaluateAll(icons=>
    icons.map(icon=>icon.getBoundingClientRect().left));
  assert(positions.length>=4 && Math.max(...positions)-Math.min(...positions)<1,'Sidebar icons must align');
  const capacity=()=>a.locator('[data-capacity]').evaluate(el=>Number(el.dataset.capacity));
  const initialCapacity=await capacity();
  assert(initialCapacity>15 && initialCapacity<=30);
  const tool=label=>a.locator('[data-sidebar=menu-button]').filter({hasText:label});
  const save=async(label,file)=>{
    const [download]=await Promise.all([a.waitForEvent('download'),tool(label).click()]);
    assert.equal(download.suggestedFilename(),file);
    assert.equal(await download.failure(),null);
  };
  await save('导出网络记录','SyncWave-网络.csv');
  await tool('专注播放').click();
  assert(!await a.locator('#library').isVisible());
  await a.click('#show-queue');
  await a.waitForSelector('#library');
  await a.click('#share');
  await a.click('#tab-direct');
  await ui(a,'submit-link','加入播放队列');
  await a.click('#tab-share');
  await ui(a,'submit-link','发送到房间');
  await a.keyboard.press('Escape');
  await a.waitForSelector('[data-slot=dialog-content]',{state:'hidden'});
  const volume=a.getByRole('slider',{name:'同步音量'});
  const initial=Number(await volume.getAttribute('aria-valuenow'));
  await volume.press('ArrowRight');
  await ui(b,'percent',(initial+1)+'%');
  await volume.press('ArrowLeft');
  await ui(b,'percent',initial+'%');
  await a.click('[data-slot="sidebar-trigger"]');
  await a.waitForSelector('[data-slot="sidebar"][data-state="collapsed"]',{state:'attached'});
  await a.click('[data-slot="sidebar-trigger"]');
  await a.waitForSelector('[data-slot="sidebar"][data-state="expanded"]',{state:'attached'});
  await b.setViewportSize({width:375,height:667});
  await b.getByRole('tab',{name:'队列'}).click();
  await b.click('#share');
  await b.waitForSelector('#paste:visible');
  await b.click('#close');
  await b.getByRole('tab',{name:'播放'}).click();
  await b.waitForSelector('#player:visible');
  await b.setViewportSize({width:440,height:956});
  await a.click('#quick-cast');
  await a.waitForSelector('#source-add:visible');
  await a.click('#close');
  await a.locator('#adjust').evaluate(el=>el.click());
  const auto=a.getByRole('switch',{name:'自动调节出声时间'});
  await auto.waitFor();
  assert.equal(await auto.getAttribute('aria-checked'),'true');
  await auto.click();
  await a.waitForFunction(()=>localStorage.getItem('sw.autoSync')==='false');
  await a.click('#later');
  await ui(a,'delay-val','+1 ms');
  await a.click('#close');
  await a.locator('#adjust').evaluate(el=>el.click());
  await a.waitForSelector('#sync-switch[data-state=unchecked]');
  await a.click('#reset');
  await a.waitForSelector('#sync-switch[data-state=checked]');
  await ui(a,'delay-val','0 ms');
  await a.click('#close');
  await b.getByRole('tab',{name:'设备'}).click();
  await b.click('#adjust');
  const bAuto=b.getByRole('switch',{name:'自动调节出声时间'});
  await bAuto.waitFor();
  assert.equal(await bAuto.getAttribute('aria-checked'),'true');
  await bAuto.click();
  await b.waitForFunction(()=>localStorage.getItem('sw.autoSync')==='false');
  await bAuto.click();
  await b.waitForFunction(()=>localStorage.getItem('sw.autoSync')==='true');
  await b.click('#close');
  await b.getByRole('tab',{name:'播放'}).click();
  await b.click('#play');
  await Promise.all(both.map(p=>ui(p,'playing-status','同步播放中')));
  await sleep(1150);
  const voices=await Promise.all(both.map(voice));
  const signal=await Promise.all(both.map(audio));
  console.log('Audio engine start calls',voices,'measured graph peaks',signal);
  assert(signal.every(v=>v>0.001),'Audio signal should be nonzero on both players');
  assert(voices.every(v=>v.duration===32));
  const delta = Math.abs(voices[0].epoch - voices[1].epoch);
  console.log('Estimated start difference in ms (clock model only, not acoustic)',delta.toFixed(2));
  assert(delta < (choice.every(engine=>engine==='chromium') ? 30 : 160),'Check scheduling latency');
  await slider(b,'level',32);
  await Promise.all(both.map(p=>ui(p,'percent','32%')));
  await sleep(350);
  for(const p of both) assert(Math.abs(await gain(p)-.32)<.01,'Gain mismatch');
  await a.click('#mute');
  await Promise.all(both.map(p=>ui(p,'percent','静音')));
  await sleep(280);
  for(const p of both) assert(await gain(p)<.002,'Mute did not reach gain node');
  await b.click('#mute');
  await slider(a,'seek',12000);
  await Promise.all(both.map(p=>p.waitForFunction(()=>window.starts.at(-1)?.offset>=11.98)));
  await sleep(480);
  await b.click('#play');
  await Promise.all(both.map(p=>ui(p,'playing-status','已暂停')));
  await sleep(400);
  for (const p of both) assert(await audio(p)<.0001,'Paused but graph has audio');
  console.log('Shared volume, mute, seek, pause passed');
  await b.locator('#files').setInputFiles([
    {name:'海边 & 晚风.wav',mimeType:'audio/wav',buffer:wav(16)},
    {name:'这是一首名字比较长的测试歌曲 <track> with & special characters.wav',mimeType:'audio/wav',buffer:wav(10,660)}
  ]);
  await Promise.all(both.map(p=>ui(p,'queue-count','2')));
  await b.getByRole('tab',{name:'队列'}).click();
  await b.locator('.song button:first-child').nth(0).click();
  await b.getByRole('tab',{name:'播放'}).click();
  await Promise.all(both.map(p=>ui(p,'track-title','海边 & 晚风')));
  await Promise.all(both.map(p=>ui(p,'playing-status','同步播放中')));
  await sleep(650);
  for (const p of both) assert(await audio(p)>.001,'Uploaded file silent');
  await save('保存歌单','SyncWave-歌单.txt');
  await a.click('#next');
  await b.waitForFunction(()=>document.querySelector('#track-title')?.textContent.includes('<track>'));
  for (const p of both) assert(await checkWidth(p),'Long title overflow');
  await b.getByRole('tab',{name:'设备'}).click();
  await b.click('#adjust');
  await b.click('#later'); await b.click('#later');
  await ui(b,'delay-val','+2 ms');
  await slider(b,'trim',50);
  await b.click('#close'); await sleep(300);
  assert(Math.abs(await gain(b)-.16)<.01 && Math.abs(await gain(a)-.32)<.01,'Independent trim');
  await b.getByRole('tab',{name:'队列'}).click();
  await b.click('#share');
  await b.fill('#paste','分享歌曲《海边》 https://music.163.com/song?id=123');
  await b.click('#submit-link');
  await ui(a,'request-provider','网易云音乐 · 点歌请求');
  await a.click('#dismiss');
  await b.waitForSelector('#request',{state:'hidden'});
  console.log('File, queue, local trim and request passed');
  await a.click('#demo');
  await ui(b,'track-title','潮汐序曲');
  await ui(b,'playing-status','同步播放中');
  await sleep(1000);
  await b.evaluate(()=>window.sockets.at(-1).close());
  await b.waitForFunction(()=>window.sockets.length>=2 && window.sockets.at(-1).readyState===1);
  await Promise.all(both.map(p=>ui(p,'device-count','2')));
  await b.waitForFunction(()=>window.starts.at(-1)?.duration===32 && window.starts.at(-1).offset>.7);
  await sleep(470);
  assert(await audio(b)>.001,'No audio after reconnect');
  const resumed=await voice(b);
  console.log('Rejoined playing at',resumed.offset.toFixed(3),'seconds');
  await a.click('#play');
  await ui(b,'playing-status','已暂停');
  await a.click('#play');
  await Promise.all(both.map(p=>ui(p,'playing-status','同步播放中')));
  await sleep(180);
  const beforeRapid=(await voice(b)).when;
  await a.click('#play');
  await ui(a,'playing-status','已暂停');
  await slider(a,'seek',6000);
  await a.click('#play');
  await Promise.all(both.map(p=>ui(p,'playing-status','同步播放中')));
  await Promise.all(both.map(p=>p.waitForFunction(()=>window.starts.at(-1)?.offset>=5.95)));
  await sleep(450);
  assert((await voice(b)).when>beforeRapid,'Rapid pause->seek->play did not start new voice');
  for (const p of both) assert(await audio(p)>.001,'Silent after rapid pause->seek->play');
  await a.click('#play');
  await ui(b,'playing-status','已暂停');
  await b.getByRole('tab',{name:'设备'}).click();
  await b.click('#adjust');
  await screenshot(b,'settings');
  await b.click('#close');
  await b.getByRole('tab',{name:'播放'}).click();
  await b.click('#source');
  await screenshot(b,'sources');
  await b.click('#close');
  for(const width of [320,360,390,412,440,768]) {
    await b.setViewportSize({width,height:Math.round(width*2.05)});
    assert(await checkWidth(b),'Layout overflow at width '+width);
  }
  for(const [width,height] of [[320,568],[360,740],[412,900],[768,900],[850,680],[1024,768],[1365,620],[1920,1080]]) {
    await a.setViewportSize({width,height});
    await sleep(250);
    assert(await checkWidth(a),'Dashboard overflow at width '+width);
    assert(await a.evaluate(()=>document.documentElement.scrollHeight===innerHeight && document.body.scrollHeight===innerHeight));
    if(width<850 || height<680) {
      await a.click('#show-queue');
      await a.waitForSelector('#library');
      await a.click('#network');
      await a.waitForSelector('#devices');
      await a.getByRole('tab',{name:'网络'}).click();
      await a.waitForSelector('#history');
      await a.getByRole('tab',{name:'播放'}).click();
    } else {
      assert.equal(await a.locator('.room-grid > [data-slot=card]:visible').count(),4);
      if(width===850) assert.equal(await capacity(),15);
      if(width===1920) assert(await capacity()>initialCapacity && await capacity()<=30);
    }
    if(width===412) {
      await a.click('[data-slot="sidebar-trigger"]');
      await tool('专注播放').click();
      await a.click('#main header button:has-text("返回概览")');
    }
  }
  assert.deepEqual(errors,[]);
  console.log('PASS browser playback and responsive UI',choice);
} catch (e) {
  console.error('Page errors:',errors);
  for (const [i,b] of browsers.entries()) {
    const p=b.contexts()[0]?.pages()[0];
    if (p) {
      console.error('Page',i,(await p.locator('body').innerText({timeout:3000}).catch(()=>'' )).slice(0,500));
      await screenshot(p,'fail'+i).catch(()=>{});
    }
  }
  throw e;
} finally {
  await Promise.allSettled(browsers.map(b=>b.close()));
  await room.close();
}
