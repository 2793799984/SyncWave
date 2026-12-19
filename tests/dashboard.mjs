import {chromium} from 'playwright';
import assert from 'node:assert/strict';
import {launch} from './common.mjs';
const room=await launch();
const browser=await chromium.launch();
try {
  const startup=await browser.newPage({viewport:{width:2040,height:986}});
  startup.setDefaultTimeout(6000);
  await startup.route('**/dashboard.mjs',route=>route.fulfill({
    contentType:'text/javascript',body:'export function mount(){throw new ReferenceError("test mount failure")}'
  }),{times:1});
  await startup.goto(room.url.href);
  await startup.waitForSelector('#startup button');
  assert.equal(await startup.isVisible('#gate'),false);
  await startup.click('#startup button');
  await startup.waitForSelector('#enter');
  await startup.reload();
  await startup.waitForSelector('#enter');
  for (const [width,height,scale] of [[1280,800,1],[375,740,1],[320,480,1.25],[667,375,1]]) {
    await startup.setViewportSize({width,height});
    const frames=await startup.evaluate(async scale=>{
      const {gate}=await import('/view.mjs');
      document.documentElement.style.setProperty('--text-scale',scale);
      await document.fonts.ready;
      return ['host','enter','pair','wait','lost'].map(mode=>{
        gate(mode,'房间状态',mode==='pair'?'在建房设备上打开「邀请设备」\n查看 6 位房间码。':'请连接同一个 Wi-Fi。');
        const card=document.querySelector('#gate > [data-slot=card]');
        const title=document.getElementById('gate-title');
        const button=[...card.querySelectorAll('button')].findLast(b=>b.offsetHeight);
        return {width:card.offsetWidth,height:card.offsetHeight,title:title.getBoundingClientRect().top,
          bottom:button?.getBoundingClientRect().bottom};
      });
    },scale);
    assert.equal(frames[0].width,Math.min(width-32,384));
    if (width===1280) assert.equal(frames[0].height,400);
    for (const frame of frames) assert.deepEqual({...frame,bottom:frame.bottom??frames[0].bottom},frames[0]);
  }
  await startup.close();
  for (const mobile of [false,true]) {
    const page=await browser.newPage({viewport:mobile?{width:375,height:740}:{width:1365,height:840},colorScheme:'light'});
    page.setDefaultTimeout(6000);
    const errors=[], added=[];
    page.on('pageerror',e=>{errors.push(e);console.log(e)});
    let connected=false;
    await page.route('**/api/music',async route=>{
      const {op,id}=route.request().postDataJSON();
      if(op==='check') connected=true;
      if(op==='disconnect') connected=false;
      if(op==='enqueue') added.push(id);
      const json={
        session:{connected},login:{qr:'https://music.163.com/login?codekey=test'},check:{status:803},
        lists:{list:[{id:'9',name:'通勤歌单'},...Array.from({length:35},(_,i)=>({id:String(i+100),name:i===0?'书写诗情画意喜欢的音乐 · 收藏的现场演出与不插电版本'.repeat(3):'周末旅行 · '+(i+1)}))]},tracks:{list:[{id:'1',name:'海浪'},{id:'2',name:'晨光'}]},
        enqueue:{},disconnect:{}
      }[op];
      await route.fulfill({json});
    });
    await page.goto(room.url.href);
    await page.waitForSelector('#gate .stereo');
    await page.click('#enter');
    if (mobile) {
      await page.click('#invite');
      const pin=await page.textContent('#room-code');
      await page.click('#close');
      const guest=await browser.newPage({viewport:{width:320,height:480}});
      guest.setDefaultTimeout(6000);
      await guest.goto(room.url.origin);
      await guest.waitForSelector('#gate .ticket');
      await guest.fill('#pin','123');
      await guest.click('#pair button');
      await guest.waitForSelector('#pin-error:visible');
      await guest.fill('#pin',pin);
      assert.equal(await guest.textContent('#pin-error'),'');
      await guest.click('#pair button');
      await guest.waitForSelector('#gate .album');
      assert.equal(await guest.locator('.room-art > :visible').count(),1);
      await guest.click('#enter');
      await guest.waitForSelector('#player');
      await guest.close();
    }
    const menu=async label=>{
      if(mobile) await page.click('[aria-label="切换侧栏"]');
      await page.locator('[data-sidebar=menu-button]:visible').filter({hasText:label}).click();
    };
    await menu('设置');
    await page.selectOption('#ui-font','custom');
    await page.getByLabel('本机字体名称').fill('Arial');
    await page.getByRole('slider',{name:'字号百分比'}).press('End');
    await page.click('#ui-bold');
    await page.click('#ui-reduce');
    await page.waitForSelector('html.reduce-motion');
    await page.screenshot({path:'build/screens/appearance-'+mobile+'.png'});
    assert(await page.locator('#sheet-body').evaluate(e=>e.scrollWidth<=e.clientWidth+1));
    await page.getByRole('tab',{name:'浅色'}).click();
    await page.waitForSelector('html:not(.dark)');
    assert.equal(await page.evaluate(()=>getComputedStyle(document.body).backgroundColor),'rgb(255, 255, 255)');
    const paletteButton=name=>page.getByRole('button',{name,exact:true});
    const slider=name=>page.getByRole('slider',{name,exact:true});
    const primary=()=>page.evaluate(()=>getComputedStyle(document.body).getPropertyValue('--color-primary').trim());
    const hex=page.getByLabel('主题色 HEX');
    await paletteButton('海蓝').click();
    assert.equal(await primary(),'#215dcc');
    await paletteButton('自定义').click();
    assert.equal(await hex.inputValue(),'#215dcc');
    await hex.fill('invalid');
    assert.equal(await hex.getAttribute('aria-invalid'),'true');
    assert.equal(await primary(),'#215dcc');
    await hex.fill('#FF0000');
    await slider('色相').press('End');
    await slider('饱和度').press('Home');
    await slider('明度').press('End');
    assert.equal(await hex.inputValue(),'#ffffff');
    assert.notEqual(await primary(),'#ffffff');
    assert.deepEqual(await page.locator('.palette-preview').evaluate(e=>{
      const style=getComputedStyle(e);
      return [style.backgroundColor,style.color];
    }),['rgb(255, 255, 255)','rgb(0, 0, 0)']);
    await hex.fill('22B3A8');
    await slider('背景染色').press('End');
    assert(await page.locator('#sheet-body').evaluate(e=>e.scrollWidth<=e.clientWidth+1));
    const tinted=await page.evaluate(()=>getComputedStyle(document.body).backgroundColor);
    assert.notEqual(tinted,'rgb(255, 255, 255)');
    await page.reload();
    await page.click('#enter');
    assert.equal(await page.evaluate(()=>getComputedStyle(document.body).colorScheme),'light');
    assert.equal(await page.evaluate(()=>getComputedStyle(document.body).backgroundColor),tinted);
    // On narrow screens the play button can appear beneath the last entry click.
    await page.mouse.move(0,0);
    await page.waitForFunction(()=>getComputedStyle(document.querySelector('#play')).backgroundColor==='rgb(34, 179, 168)');
    const typography=()=>page.evaluate(()=>{
      const style=getComputedStyle(document.body);
      return [style.fontFamily.split(',')[0],style.fontSize,style.fontWeight,getComputedStyle(document.querySelector('.record')).animationName];
    });
    assert.deepEqual(await typography(),['Arial','20px','600','none']);
    await menu('设置');
    assert.equal(await hex.inputValue(),'#22b3a8');
    assert.equal(await slider('背景染色').getAttribute('aria-valuenow'),'100');
    await paletteButton('重置配色').click();
    assert.equal(await primary(),'#6743c0');
    assert.equal(await slider('背景染色').getAttribute('aria-valuenow'),'0');
    assert.deepEqual(await typography(),['Arial','20px','600','none']);
    await paletteButton('青瓷').click();
    assert.equal(await page.getByLabel('本机字体名称').inputValue(),'Arial');
    await page.selectOption('#ui-font','serif');
    assert.equal((await typography())[0],'Georgia');
    await page.getByRole('slider',{name:'字号百分比'}).press('Home');
    assert.equal((await typography())[1],'13.6px');
    await page.getByRole('button',{name:'恢复默认外观'}).click();
    assert.equal(await primary(),'#c4b5fd');
    assert.deepEqual(await typography(),['Geist','16px','400','spin']);
    await page.getByRole('tab',{name:'跟随系统'}).click();
    await paletteButton('海蓝').click();
    assert.equal(await primary(),'#215dcc');
    await page.emulateMedia({colorScheme:'dark'});
    await page.waitForSelector('html.dark');
    assert.equal(await primary(),'#85baff');
    await page.click('#close');
    await menu('使用帮助');
    await page.waitForSelector('#guide-music');
    await page.getByText('怎么播放本地音乐？').click();
    await page.waitForSelector('[data-slot=accordion-content] p:visible');
    await page.click('#guide-music');
    await page.click('#music-login');
    await page.waitForSelector('#music-qr:visible');
    await page.waitForSelector('#music-connected:visible');
    assert.match(await page.innerText('#music-account'),/登录成功/);
    await page.waitForSelector('#music-playlists button');
    await page.emulateMedia({colorScheme:'light'});
    await page.waitForSelector('html:not(.dark)');
    await page.fill('#music-filter','旅行 · 35');
    assert.equal(await page.locator('#music-playlists button:visible').count(),1);
    await page.click('#music-playlists button:visible');
    await page.waitForSelector('#music-tracks button');
    if (mobile) await page.click('#music-back');
    assert.equal(await page.inputValue('#music-filter'),'旅行 · 35');
    await page.fill('#music-filter','');
    await page.getByText('通勤歌单').click();
    await page.waitForSelector('#music-name:text("通勤歌单")');
    assert.equal(await page.textContent('#music-playlists [aria-current]'),'通勤歌单');
    assert(await page.locator('#music-playlists').evaluate(e=>e.scrollWidth<=e.clientWidth+1));
    await page.mouse.move(1,1);
    await page.waitForTimeout(250);
    await page.screenshot({path:'build/screens/tracks-'+mobile+'.png'});
    await page.click('#music-batch');
    await page.waitForFunction(()=>document.querySelector('#music-status').textContent.includes('已加入 2 首'));
    assert.deepEqual(added,['1','2']);
    await page.click('#close');
    await page.emulateMedia({colorScheme:'dark'});
    await menu('添加歌单');
    await page.waitForSelector('#music-rows button');
    await page.waitForTimeout(250);
    await page.screenshot({path:'build/screens/music-'+mobile+'.png'});
    assert(await page.locator('#sheet-body').evaluate(e=>e.scrollWidth<=e.clientWidth+1));
    await page.click('#music-out');
    await page.waitForSelector('#music-connected',{state:'hidden'});
    assert.equal(connected,false);
    assert.deepEqual(errors,[]);
    console.log(mobile?'mobile passed':'desktop passed');
    await page.close();
  }
} finally {await browser.close();await room.close()}


