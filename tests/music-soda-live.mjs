import {launch} from './common.mjs';
import {chromium} from 'playwright';
import assert from 'node:assert/strict';

// Opt-in check of the real pre-login flow. Never save or log the QR image.
const host=await launch();
let browser;
try {
  browser=await chromium.launch();
  const page=await browser.newPage({viewport:{width:390,height:850}});
  await page.goto(host.url.href);
  for (const id of ['enter','source','music-source','soda']) await page.click('#'+id);
  const response=op=>page.waitForResponse(r=>r.url().endsWith('/api/music')
    && JSON.parse(r.request().postData()).op===op,{timeout:30000});
  const qr=response('login'), poll=response('check');
  await page.click('#music-login');
  const login=await qr;
  assert.equal(login.status(),200);
  assert.deepEqual(Object.keys(await login.json()),['image']);
  await page.waitForFunction(()=>document.getElementById('soda-qr').naturalWidth>100);
  assert.equal((await (await poll).json()).status,801);
  const out=response('disconnect');
  await page.click('#music-out');
  assert.equal((await out).status(),200);
  await page.waitForSelector('#soda-qr',{state:'hidden'});
  const lists=response('lists');
  await page.click('#music-lists');
  assert.equal((await lists).status(),400);
  console.log('PASS real QR rendered, waiting for scan, disconnected, playlists protected');
}finally{await browser?.close(); await host.close()}
