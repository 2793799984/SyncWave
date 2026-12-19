import {qr} from './art.mjs';
import {widgets,closeSheet,$,text,show,toast} from './view.mjs';

export function setupMusic(connection,suggestion) {
  const browser = $('music-rows'), library = $('music-library');
  const listsBox = $('music-playlists'), filter = $('music-filter');
  const rows = $('music-tracks') || browser, qrWrap = $('music-qr-wrap');
  const status = (msg,tone='info')=>{
    text('music-status',msg);
    $('music-status').dataset.tone = msg ? tone : '';
  };
  let source = 'cloud', generation = 0, timer, parent, busy = false;
  const batch = $('music-batch'), stop = $('music-stop');
  const connected = new Set();
  let pending = [], stopping = false;
  function account(active, fresh=false) {
    if (active) connected.add(source); else connected.delete(source);
    if (!batch) return;
    $('music-connected').hidden = !active;
    $('music-tip').hidden = active;
    $('music-out').hidden = !active;
    text($('music-login-label')?'music-login-label':'music-login',active?'重新扫码':'扫码登录');
    text('music-account',(source==='cloud'?'网易云音乐':'汽水音乐')+(fresh?' · 登录成功':' · 已登录'));
  }
  function updateBatch() {
    if (!batch) return;
    const count = Math.min(pending.length,Math.max(0,40-Number($('queue-count').textContent)));
    batch.hidden = !pending.length || !stop.hidden;
    batch.disabled = !count;
    text('music-batch-label',count?'加入队列 · 前 '+count+' 首':'队列已满，请先移除歌曲');
    return count;
  }
  if (batch) {
    new MutationObserver(updateBatch).observe($('queue-count'),{childList:true});
    batch.onclick = ()=>run({op:'batch'});
    stop.onclick = ()=>{stopping=true; stop.disabled=true; status('完成当前歌曲后停止…');};
  }
  function filterLists() {
    const term = filter.value.trim().toLowerCase();
    let matches = 0;
    for (const entry of listsBox.children) {
      entry.hidden = !entry.textContent.toLowerCase().includes(term);
      if (!entry.hidden) matches++;
    }
    $('music-empty').hidden = matches > 0;
    text('music-count',(parent?.op==='saved'?'收藏':'歌单')+' · '+listsBox.childElementCount);
  }
  if (library) {
    filter.oninput = filterLists;
    $('music-back').onclick = ()=>{
      if (busy) return;
      clearTracks();
      status('');
      listsBox.querySelector('[aria-current]')?.focus({preventScroll:true});
    };
  }
  function clearRows() {
    if (library) {
      browser.hidden = library.hidden = true;
      listsBox.replaceChildren();
      filter.value = '';
      parent = null;
    }
    clearTracks();
  }
  function clearTracks() {
    if (library) {
      $('music-heading').hidden = $('music-more').hidden = true;
      rows.parentElement.scrollTop = 0;
    }
    rows.replaceChildren();
    pending = [];
    updateBatch();
  }
  function cancel() {
    if (stop) stop.hidden = true;
    clearTimeout(timer);
    generation++;
    $('music-qr').hidden = $('soda-qr').hidden = true;
    if (qrWrap) qrWrap.hidden = true;
    $('soda-qr').removeAttribute('src');
    busy = false;
  }
  function reset() {
    cancel();
    clearRows();
    parent = null;
    $('music-more').hidden = $('music-back').hidden = true;
    status('');
  }
  function select(platform) {
    reset();
    source = platform;
    account(connected.has(source));
    for (const id of ['cloud','soda']) $(id).setAttribute('aria-pressed',String(source===id));
    $('music-saved').hidden = source !== 'soda';
    text('music-tip',source==='cloud' ? '用网易云音乐扫码查看歌单，也可粘贴公开个人主页、歌单或歌曲链接。' :
      '用已登录的抖音 App 扫码，确认汽水音乐 PC 端登录后自动读取我的歌单。公开链接无需登录。未取得可直接播放的整曲时，将尝试公开试听。');
  }
  async function run(query) {
    if (busy && query.op!=='login' && query.op!=='disconnect') return;
    cancel();
    busy = true;
    const version = generation;
    const request = async data=>{
      const body = {source,...data};
      const response = await connection.request('/api/music',{method:'POST',body:JSON.stringify(body)});
      return response.json();
    };
    try {
      if (query.op==='batch') {
        const total = updateBatch();
        stopping = false;
        batch.hidden = true;
        stop.hidden = stop.disabled = false;
        stop.scrollIntoView({block:'nearest'});
        let added = 0, skipped = 0, reason = '';
        for (let i=0; i<total && !stopping; i++) {
          status('正在添加 '+(i+1)+' / '+total+' · '+pending[0].name);
          try {
            await request({...pending[0],op:'enqueue'});
            if (version!==generation) return;
            pending.shift();
            added++;
          } catch (error) {
            if (version!==generation) return;
            reason = error.message;
            if (error.status===401) account(false);
            if (error.status!==422) break;
            pending.shift();
            skipped++;
          }
        }
        busy = false;
        stop.hidden = true;
        updateBatch();
        const message = (stopping?'已停止 · ':'')+'已加入 '+added+' 首'+(skipped?'，跳过 '+skipped+' 首':'')+(reason?' · '+reason:'');
        status(message);
        toast(message);
        return;
      }
      status(query.op==='session'?'正在读取账号…':query.op==='lists'?'正在加载歌单…':query.op==='play'?'正在获取音频…':'正在连接…');
      const result = await request(query);
      if (version!==generation) return;
      busy = false;
      if (query.op==='session') {
        account(result.connected);
        status('');
        if (result.connected) return run({op:'lists'});
        return;
      }
      if (query.op==='resolve') {
        if (result.source!==source) select(result.source);
        if (result.op==='play') {
          clearRows();
          $('music-more').hidden = $('music-back').hidden = true;
          if (library) browser.hidden = $('music-heading').hidden = false;
          if (library) text('music-name','分享歌曲');
          add(result);
          status('已识别歌曲，点击下方歌曲播放');
          return;
        }
        return run(result);
      }
      if (query.op==='disconnect') {
        account(false); reset(); status('本房间已断开该平台'); return;
      }
      if (query.op==='play') {
        status('已加入播放队列');
        closeSheet();
        toast(result.source==='汽水音乐 · 试听'?'平台仅提供试听，已加入队列':'已加入队列并请求播放');
        return;
      }
      if (query.op==='login') {
        clearRows();
        $('music-more').hidden = $('music-back').hidden = true;
        parent = null;
        if (qrWrap) qrWrap.hidden = false;
        if (result.image) {
          $('soda-qr').onerror = ()=>{ cancel(); status('二维码图片加载失败，请点击重新扫码','error'); };
          $('soda-qr').src = result.image;
          $('soda-qr').hidden = false;
          $('soda-qr').onload = ()=>$('soda-qr').scrollIntoView({block:'center'});
        } else {
          qr($('music-qr'),result.qr);
          $('music-qr').hidden = false;
        }
        if (batch && !result.image) $('music-qr').scrollIntoView({block:'center'});
        status(source==='cloud'?'请用网易云音乐扫码并确认':'请用抖音扫码并确认授权');
        async function poll() {
          try {
            const reply = await request({op:'check'});
            if (generation!==version) return;
            if (reply.status===803) {
              account(true,true);
              $('sheet-body').scrollTop = 0;
              const message = (source==='cloud'?'网易云音乐':'汽水音乐')+'登录成功';
              if (widgets.toast) widgets.toast.success(message);
              else toast(message);
              return run({op:'lists'});
            }
            if (![801,802].includes(reply.status)) {
              if (reply.status===800) throw new Error(reply.message || '二维码已过期或已取消，请重新扫码');
              throw new Error(reply.message ? '登录失败（'+reply.status+'）：'+reply.message : '授权失败（状态码 '+reply.status+'），请重新扫码');
            }
            if (reply.status===802) status('已扫码，请在手机上点击确认');

            timer = setTimeout(poll,reply.delay || 2500);
          } catch (e) {
            if (generation===version) { cancel(); status(e.message,'error'); }
          }
        }
        timer = setTimeout(poll,source==='soda'?3000:2000);
        return;
      }
      if (query.op==='lists' && !query.id && !connected.has(source)) account(true);
      const lists = query.op==='lists' || query.op==='saved';
      if (library && lists) {
        if (!query.cursor) {
          clearRows();
          parent = query;
          listsBox.parentElement.scrollTop = 0;
          $('sheet-body').scrollTop = 0;
        }
        for (const item of result.list) add({...item,op:'tracks'},listsBox);
        const more = $('music-list-more');
        more.hidden = !result.next || result.next===query.cursor;
        more.onclick = ()=>run({...query,cursor:result.next});
        browser.hidden = library.hidden = !listsBox.childElementCount;
        filterLists();
        status(browser.hidden?'暂无歌单':'');
        return;
      }
      if (!query.cursor) {
        if (library) {
          clearTracks();
          browser.hidden = $('music-heading').hidden = false;
          for (const entry of listsBox.children) {
            if (entry.dataset.id===String(query.id)) entry.setAttribute('aria-current','true');
            else entry.removeAttribute('aria-current');
          }
        } else clearRows();
        $('sheet-body').scrollTop = 0;
        if (lists) parent = query;
      }
      for (const item of result.list) add({...item,op:lists?'tracks':'play'});
      if (!lists && batch) {
        pending.push(...result.list);
        updateBatch();
      }
      $('music-back').hidden = lists || !parent;
      if (!library) $('music-back').onclick = ()=>run(parent);
      $('music-more').hidden = !result.next || result.next===query.cursor;
      $('music-more').onclick = ()=>run({...query,cursor:result.next});
      if (library) {
        text('music-name',(query.name || '歌单')+' · '+rows.childElementCount+' 首');
        status(rows.childElementCount?'':'歌单里暂无歌曲');
        return;
      }
      status(rows.childElementCount ? (lists?(query.op==='saved'?'收藏的歌单':'选择歌单 · '+rows.childElementCount+' 个'):(query.name || '歌单')+' · '+rows.childElementCount+' 首，点歌名立即播放') : '没有可显示的内容');
    } catch (e) {
      if (generation===version) {
        if (e.status===401) {
          account(false);
          clearRows();
          $('music-more').hidden = $('music-back').hidden = true;
        }
        busy = false;
        status(e.message || '请求失败，请重试','error');
      }
    }
  }
  function add(item,target=rows) {
    const button = document.createElement('button');
    if (library) {
      button.dataset.id = item.id;
      button.title = item.name;
      if (target===rows) button.setAttribute('aria-label','播放 '+item.name);
    }
    if (target===listsBox) {
      const label = document.createElement('span');
      label.textContent = item.name;
      button.append(label);
    } else button.textContent = item.name;
    button.dataset.action = item.op==='tracks'?'查看歌单':'播放';
    button.onclick = ()=>run(item);
    target.append(button);
  }
  $('sheet').addEventListener('close',()=>{cancel();});
  function openPlatform(id) {
    select(id);
    if (batch) run({op:'session'});
  }
  if (batch) $('music-open').onclick = ()=>{
    show('music');
    openPlatform('cloud');
  };
  for (const id of ['cloud','soda']) $(id).onclick = ()=>openPlatform(id);
  for (const id of ['music-share','music-source']) $(id).onclick = ()=>{
    openPlatform(source);
    if (id==='music-share') $('music-url').value = $('paste').value;
    show('music');
  };
  $('resolve').onclick = ()=>run({op:'resolve',text:$('music-url').value.trim()});
  $('music-request').onclick = ()=>{
    select(source);
    $('music-url').value = suggestion() || '';
    show('music');
    $('resolve').click();
  };
  $('music-login').onclick = ()=>run({op:'login'});
  $('music-saved').onclick = ()=>run({op:'saved'});
  $('music-lists').onclick = ()=>run({op:'lists'});
  $('music-out').onclick = ()=>run({op:'disconnect'});
}
