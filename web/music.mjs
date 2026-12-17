import {qr} from './art.mjs';
import {$,text,show,toast} from './view.mjs';

export function setupMusic(connection,suggestion) {
  const rows = $('music-rows'), token = $('lx-token'), status = msg=>text('music-status',msg);
  let source = 'cloud', generation = 0, timer, parent, busy = false;
  function cancel() {
    clearTimeout(timer);
    generation++;
    $('music-qr').hidden = $('soda-qr').hidden = true;
    $('soda-qr').removeAttribute('src');
    busy = false;
  }
  function reset() {
    cancel();
    rows.replaceChildren();
    parent = null;
    $('music-more').hidden = $('music-back').hidden = true;
    status('');
  }
  function select(platform) {
    reset();
    source = platform;
    for (const id of ['cloud','soda']) $(id).setAttribute('aria-pressed',String(source===id));
    token.hidden = source !== 'soda';
    token.value = '';
    text('music-tip',source==='cloud' ? '用网易云音乐扫码查看歌单，也可粘贴公开个人主页、歌单或歌曲链接。' :
      '公开歌单和歌曲链接可直接试听。扫码与个人歌单需要建房设备本机运行 LX Server（127.0.0.1 端口 9527），并输入用户令牌。');
  }
  async function run(query) {
    if (busy) return;
    cancel();
    busy = true;
    const version = generation;
    const request = async data=>{
      const body = {source,...data};
      if (source==='soda' && ['login','lists','tracks'].includes(data.op) && token.value) {
        body.token = token.value.trim();
        token.value = '';
      }
      const response = await connection.request('/api/music',{method:'POST',body:JSON.stringify(body)});
      return response.json();
    };
    try {
      status(query.op==='play'?'正在获取音频…':'正在连接…');
      const result = await request(query);
      if (version!==generation) return;
      busy = false;
      if (query.op==='resolve') {
        if (result.source!==source) select(result.source);
        if (result.op==='play') {
          rows.replaceChildren();
          $('music-more').hidden = $('music-back').hidden = true;
          add(result);
          status('已识别歌曲，点击下方歌曲播放');
          return;
        }
        return run(result);
      }
      if (query.op==='disconnect') {
        reset(); token.value=''; status('本房间已断开该平台'); return;
      }
      if (query.op==='play') {
        status('已加入播放队列');
        $('sheet').close();
        toast(source==='soda'?'已加入汽水试听片段':'已加入队列并请求播放');
        return;
      }
      if (query.op==='login') {
        rows.replaceChildren();
        $('music-more').hidden = $('music-back').hidden = true;
        if (result.image) {
          $('soda-qr').src = result.image;
          $('soda-qr').hidden = false;
        } else {
          qr($('music-qr'),result.qr);
          $('music-qr').hidden = false;
        }
        status(source==='cloud'?'请用网易云音乐扫码并确认':'请用抖音扫码并确认授权');
        async function poll() {
          try {
            const reply = await request({op:'check'});
            if (generation!==version) return;
            if (reply.status===803) return run({op:'lists'});
            if (![801,802].includes(reply.status)) throw new Error('授权已取消或过期，请重新扫码');
            if (reply.status===802) status('已扫码，请在手机上确认');
            timer = setTimeout(poll,2200);
          } catch (e) {
            if (generation===version) { cancel(); status(e.message); }
          }
        }
        timer = setTimeout(poll,2000);
        return;
      }
      const lists = query.op==='lists';
      if (!query.cursor) {
        rows.replaceChildren();
        $('sheet-body').scrollTop = 0;
        if (lists) parent = query;
      }
      for (const item of result.list) add({...item,op:lists?'tracks':'play'});
      $('music-back').hidden = lists || !parent;
      $('music-back').onclick = ()=>run(parent);
      $('music-more').hidden = !result.next || result.next===query.cursor;
      $('music-more').onclick = ()=>run({...query,cursor:result.next});
      status(rows.childElementCount ? (lists?'选择歌单':(query.name || '歌单')+' · 点击歌曲播放') : '没有可显示的内容');
    } catch (e) {
      if (generation===version) { busy = false; status(e.message || '请求失败，请重试'); }
    }
  }
  function add(item) {
    const button = document.createElement('button');
    button.textContent = item.name;
    button.dataset.action = item.op==='tracks'?'查看':source==='soda'?'试听':'播放';
    button.onclick = ()=>run(item);
    rows.append(button);
  }
  $('sheet').addEventListener('close',()=>{cancel();token.value='';});
  for (const id of ['cloud','soda']) $(id).onclick = ()=>select(id);
  for (const id of ['music-share','music-source']) $(id).onclick = ()=>{
    select(source);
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
  $('music-lists').onclick = ()=>run({op:'lists'});
  $('music-out').onclick = ()=>run({op:'disconnect'});
}
