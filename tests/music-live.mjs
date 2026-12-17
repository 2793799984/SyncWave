// Opt-in network smoke test. No account needed, availability depends on region and catalog.
import {chromium} from 'playwright';
import assert from 'node:assert/strict';
import {launch} from './common.mjs';

const host=await launch();
let browser;
try {
  browser=await chromium.launch();
  const page=await browser.newPage({viewport:{width:390,height:850}});
  const errors=[];
  page.on('pageerror',e=>errors.push(e.message));
  await page.goto(host.url.href);
  await page.click('#enter');
  for (const [source,playlist,song] of [
    ['网易云音乐','https://music.163.com/#/playlist?id=3778678','https://music.163.com/song?id=3462903358'],
    ['汽水音乐','https://music.douyin.com/qishui/share/playlist?playlist_id=7096700219496368135',
      'https://music.douyin.com/qishui/share/track?track_id=7079108541549643812']
  ]) {
    await page.click('#source');
    await page.click('#music-source');
    for(const url of [playlist,song]) {
      await page.fill('#music-url',url);
      await page.click('#resolve');
      await page.waitForFunction(()=>!document.querySelector('#music-status').textContent.includes('正在'),null,{timeout:65000});
      const count=await page.locator('#music-rows button').count();
      assert(url===song?count===1:count>1,await page.textContent('#music-status'));
    }
    const response=page.waitForResponse(r=>r.url().endsWith('/api/music'),{timeout:95000});
    await page.click('#music-rows button');
    const result=await response;
    assert(result.ok(),await result.text());
    await page.waitForFunction(name=>document.querySelector('#track-detail').textContent.includes(name)
      && document.querySelector('#elapsed').textContent!=='0:00'
      && document.querySelector('#play').getAttribute('aria-label')==='暂停',source,{timeout:18000});
    console.log(source,await page.textContent('#elapsed'),await page.textContent('#duration'));
    await page.click('#play');
  }
  assert.deepEqual(errors,[]);
} finally {
  await browser?.close();
  await host.close();
}
