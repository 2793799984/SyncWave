import {setupMusic} from './music.mjs';
import {Connection} from './connection.mjs';
import {Player} from './player.mjs';
import {icon} from './art.mjs';
import {widgets,ask,sheetOpen,closeSheet,$,text,paintSlider,show,toast,buildInvite,gate,draw,updateClock} from './view.mjs';

document.querySelectorAll('i[data-i]').forEach(el => icon(el,el.dataset.i));
$('invite').setAttribute('aria-label','邀请设备');
const native = window.SyncWaveNative;
const storedName = localStorage.getItem('sw.name');
const platform = /iPhone/.test(navigator.userAgent) ? 'iPhone' :
  /iPad/.test(navigator.userAgent) || navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1 ? 'iPad' :
  /Android/.test(navigator.userAgent) ? 'Android 手机' : /Macintosh/.test(navigator.userAgent) ? 'Mac' :
  /Windows/.test(navigator.userAgent) ? 'Windows 电脑' : '浏览器';
// Use the unified dashboard UI across all platforms, including iOS and iPadOS.
const dashboard = true;
if (dashboard) {
  const theme = document.createElement('link');
  theme.rel = 'stylesheet';
  theme.href = '/dashboard.css';
  const styled = new Promise((resolve,reject)=>{theme.onload=resolve;theme.onerror=reject;});
  document.head.append(theme);
  document.querySelector('meta[name="theme-color"]').content = '#0d0d0d';
  const [{mount}] = await Promise.all([import('./dashboard.mjs'),styled]);
  document.querySelector('link[href="/style.css"]').disabled = true;
  Object.assign(widgets,mount());
}
let deviceName = storedName || native?.deviceName() || platform;
let info, state, joined = false, entering = false;
let install = false;
const handlers = {
  dragVolume:false,
  seeking:false,
  select: id => command('select',{id,play:true}),
  togglePlayback: async device => {
    const next = device.playback === false;
    if (next && device.id === info?.id && !player.unlocked) await player.enable();
    command('playback',{id:device.id,enabled:next});
  },
  remove: track => {
    ask('从本次房间移除「' + track.name + '」？原文件会保留。',()=>command('remove',{id:track.id}));
  }
};
const render = () => {
  if (!info || !state || !joined) return;
  draw(state,info,player,handlers);
  updateClock(state,player,handlers.seeking);
};
const connection = new Connection({
  packet: data => player.packet(data),
  probe(data) {
    if (data.type === 'probe') player.probe(data);
    else if (data.id === player.probeId) {
      localSetting('delay',data.delay);
      player.probeId = null;
      toast('校准完成 · 接收端已调整 ' + (data.remote>0 ? '+' : '') + data.remote + ' ms');
    }
  },
  network: urls => { info.urls = urls; buildInvite(info,install); },
  toast,
  pair() {
    joined = false;
    player.disconnect();
    gate('pair','加入 SyncWave','在建房设备上打开「邀请设备」\n查看 6 位房间码。');
  },
  attempt(n) {
    if (!joined && n === 0) gate('wait','正在连接房间','请连接同一个 Wi-Fi。');
  },
  welcome(data) {
    info = data;
    $('updates').hidden = !data.owner || !native?.updateSettings;
    $('music-share').hidden = $('music-source').hidden = !data.owner;
    state = null;
    if (dashboard) {
      $('music-open').hidden = $('guide-music').hidden = !data.owner;
      document.dispatchEvent(new Event('room-access'));
    }
    player.identify(data.owner, data.id);
    hello();
    if (joined) {
      gate('ready');
      player.recover();
    } else if (data.owner && native) {
      enter();
    } else {
      gate(data.owner ? 'host' : 'enter',data.owner ? '房间已开启' : '一起听歌',
        data.owner ? '开启声音后，点击「邀请设备」\n就能让朋友扫码加入。' : '开启这台设备的声音，\n和房间里的其他设备同步播放。');
    }
  },
  state(data) {
    const previous = state;
    state = data;
    player.receive(state);
    render();
    if (joined && state.suggestion && previous?.suggestion?.url !== state.suggestion.url) {
      if (info.owner) toast('收到点歌请求，请在播放队列查看');
      if (info.owner && !document.hidden) $('request').scrollIntoView({behavior:'smooth',block:'nearest'});
    }
  },
  synced() {
    player.status();
    player.prepare();
    render();
  },
  status() { player.status(); },
  dropped(n) {
    player.disconnect();
    render();
    if (!joined || n >= 3) gate('lost','房间连接中断','请检查 Wi-Fi 后重试。\n房间重启后，请重新扫码或配对。');
    else toast('连接中断，正在重连…');
  }
});

const send = value => connection.send(value);
const command = (type, extra={}) => {
  if (!send({type,...extra})) toast('正在重连，请稍后再试');
};
const hello = () => send({type:'hello', name:deviceName, unlocked:!!player.unlocked, playback:!!player.playback});
const player = new Player(connection.clock,send,
  (id, signal) => connection.request('/api/track/' + id, {signal}).then(r => r.arrayBuffer()),
  render,toast);
const close = closeSheet;
setupMusic(connection,()=>state?.suggestion?.url);
const click = (id,fn) => $(id).addEventListener('click',fn);
const motion = () => matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth';
const scroll = id => {
  if (dashboard) document.dispatchEvent(new CustomEvent('room-panel',{detail:id}));
  const target = $(id);
  target.scrollIntoView({block:'start',behavior:motion()});
  if (dashboard) return target.animate?.([{opacity:.65},{opacity:1}],{duration:motion()==='instant'?0:450});
  target.animate?.([{borderColor:'#ff9071'},{borderColor:'rgba(255,255,255,.07)'}],{duration:motion()==='instant'?0:950});
};
click('go-player',()=>dashboard ? scroll('player') : window.scrollTo({top:0,behavior:motion()}));
click('mini-play',()=>$(state?.live ? 'media-toggle':'play').click());
click('mini-share',openShare);
click('mini-adjust',adjust);
click('quick-demo',()=>$('demo').click());
click('quick-cast',()=>show('source'));
click('quick-check',adjust);
new IntersectionObserver(([entry])=>{
  $('compact').hidden = entry.isIntersecting || entry.boundingClientRect.bottom >= 0;
}).observe(document.querySelector('.title'));
// Drag only from the header so sliders and scrolling inside a sheet keep their gestures.
if (!dashboard) setupDrag();
function setupDrag() {
  const handle = document.querySelector('.sheet-head');
  let pull = null;
  handle.addEventListener('pointerdown',e=>{
    if (e.target.closest('button') || e.pointerType !== 'touch' || !e.isPrimary || !matchMedia('(max-width:540px)').matches) return;
    handle.setPointerCapture(e.pointerId);
    pull = {id:e.pointerId,y:e.clientY};
  });
  handle.addEventListener('pointermove',e=>{
    if (pull?.id === e.pointerId) $('sheet').style.transform = 'translateY('+Math.max(0,e.clientY-pull.y)+'px)';
  });
  for (const type of ['pointerup','pointercancel','lostpointercapture']) handle.addEventListener(type,e=>{
    if (pull?.id !== e.pointerId) return;
    $('sheet').style.removeProperty('transform');
    if (type === 'pointerup' && e.clientY - pull.y > 76) close();
    pull = null;
  });
}

async function enter() {
  if (entering) return;
  entering = true;
  $('enter').disabled = true;
  const ok = await player.enable();
  $('enter').disabled = false;
  entering = false;
  if (!ok || !connection.connected) {
    if (connection.connected) gate('enter','声音尚未开启','请再点一次，允许这台设备播放声音。');
    return;
  }
  joined = true;
  hello();
  gate('ready');
  render();
  if (connection.shareText) {
    $('paste').value = connection.shareText;
    connection.shareText = '';
    openShare();
  }
  try {
    if (navigator.wakeLock && !document.hidden) await navigator.wakeLock.request('screen');
  } catch {}
}

function adjust() {
  $('name').value = deviceName;
  syncSwitch();
  for (const id of ['trim','delay','jitter']) localSetting(id,player[id],false);
  show('adjust');
  updateClock(state,player,false);
}
function syncSwitch() {
  $('auto-sync').checked = player.autoSync;
  $('auto-sync').dispatchEvent(new Event('sync-value'));
}
$('auto-sync').onchange = e => {
  player.setLocal('autoSync',e.target.checked);
  if (player.autoSync && connection.connected) connection.sample();
  updateClock(state,player,false);
};
function localSetting(id,value,save=true) {
  paintSlider($(id),value);
  const n = Number($(id).value);
  text(id+'-val',(id === 'delay' && n > 0 ? '+' : '') + n + (id === 'trim' ? '%' : ' ms'));
  if (save) player.setLocal(id,n);
}

click('invite',()=>{ install=false; buildInvite(info); show('invite'); });
click('tab-listen',()=>{install=false;buildInvite(info,false);});
click('tab-apk',()=>{install=true;buildInvite(info,true);});
click('pair-phone',()=>$('invite').click());
click('network',()=>scroll('devices'));
click('show-queue',()=>scroll('library'));
click('adjust',adjust);
click('reset',()=>{
  localSetting('delay',0);
  localSetting('trim',100);
  localSetting('jitter',55);
  player.setLocal('autoSync',true);
  syncSwitch();
  updateClock(state,player,false);
});
click('earlier',()=>localSetting('delay',player.delay-1));
click('later',()=>localSetting('delay',player.delay+1));
click('tick',()=>{close(); handlers.select('tick');});
click('calibrate',()=>{
  if (!state) return;
  const active = state.devices.filter(d=>d.unlocked && d.playback !== false);
  if (active.length < 2)
    return toast('请先让至少两台设备加入房间并开启播放');
  if (!player.playback) return toast('请先开启本机播放后再校准');
  if (state.muted || state.level < 10 || player.trim < 10) return toast('请先将设备音量调到适中');
  if (!player.unlocked || !player.clock.locked) return toast('请开启声音并等待时钟同步');
  close();
  if (info.desktopCalibration) {
    toast('请在电脑的 SyncWave 窗口确认使用麦克风');
    command('calibrate');
  } else native?.calibrate();
});
click('demo',()=>{handlers.select('demo');$('go-player').click();});
click('enter',enter);
click('recover',()=>connection.reconnect());
click('re-pair',()=>connection.forget());
click('retry',()=>player.retry());
click('unlock-again',enter);
if (dashboard) {
  document.addEventListener('open-settings',()=>show('appearance'));
  click('guide-demo',()=>{closeSheet(); $('demo').click();});
  click('guide-music',()=>$('music-open').click());
}
click('help',()=>show('help'));
click('updates',()=>native?.updateSettings?.());
click('source',()=>show('source'));
if (!dashboard) click('close',close);
click('cast-help',()=>show('source'));
click('relay',()=>show('source'));
click('exit',()=>{
  if (info.owner && native) {
    ask('结束房间并清空本次临时歌曲？',()=>native.endRoom());
  } else if (info.owner) toast('关闭 Windows 的 SyncWave 房间窗口即可结束房间');
  else { close(); connection.forget(); }
});
if (!dashboard) $('sheet').addEventListener('click',e => {
  const rect = $('sheet').getBoundingClientRect();
  if (e.target === $('sheet') && (e.clientX < rect.left || e.clientX > rect.right ||
    e.clientY < rect.top || e.clientY > rect.bottom)) close();
});
if (!dashboard) $('sheet').addEventListener('close',()=>{
  if ($('toast').parentElement === $('sheet')) document.body.append($('toast'));
});
function pinError(message) {
  if (!dashboard) return toast(message);
  text('pin-error',message);
  $('pin').setAttribute('aria-invalid',String(!!message));
}
if (dashboard) $('pin').addEventListener('input',()=>pinError(''));
$('pair').onsubmit = async e => {
  e.preventDefault();
  const pin = $('pin'), submit = $('pair').querySelector('button');
  if (submit.disabled) return;
  if (!pin.validity.valid) return pinError('请输入 6 位数字房间码');
  if (dashboard) {
    pinError('');
    text('pair-label','正在验证…');
  }
  submit.disabled = pin.readOnly = true;
  try {
    await connection.pair(pin.value);
    pin.value = '';
  } catch (err) {
    pinError(err instanceof TypeError ? '无法连接房间，请检查 Wi-Fi 后重试' : err.message || '无法配对');
  } finally {
    submit.disabled = pin.readOnly = false;
    if (dashboard) text('pair-label','加入房间');
  }
};
$('name').onchange = () => {
  deviceName = $('name').value.trim() || platform;
  localStorage.setItem('sw.name', deviceName);
  hello();
};
for (const id of ['trim','delay','jitter']) $(id).oninput = e => localSetting(id,Number(e.target.value));
$('address').onchange = ()=>buildInvite(info,install);
async function copyInvitation(link,label) {
  try {
    if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(link);
    else {
      const t = document.createElement('textarea');
      t.value = link;
      $('sheet-body').append(t);
      t.select(); t.setSelectionRange(0,link.length);
      const result = document.execCommand('copy');
      t.remove();
      if (!result) throw new Error();
    }
    toast(label+'已复制');
  } catch { prompt('请复制'+label,link); }
}
click('copy',()=>copyInvitation($('address').value + (install ? info.installer : '#' + info.key),
  install ? '下载链接' : '邀请链接'));
if (dashboard) click('pin-box',()=>copyInvitation($('room-code').textContent,'房间码'));

click('play',async()=>{
  if (player.playback && !player.unlocked) { await enter(); if (!player.unlocked) return; }
  if (!state) return;
  command(state.mode === 'paused' ? 'play' : 'pause');
});
click('next',()=>command('next'));
click('prev',()=>command('prev'));
click('repeat',()=>{
  if (!state) return;
  const value = {list:'one',one:'stop',stop:'list'}[state.repeat];
  command('repeat',{value});
  toast({list:'列表循环',one:'单曲循环',stop:'顺序播放，到末尾停止'}[value]);
});
click('mute',()=>{ if (state) command('volume',{value:state.level,mute:!state.muted}); });
$('seek').oninput = e => {
  handlers.seeking = true;
  paintSlider(e.target);
  updateClock(state,player,true);
};
$('seek').onchange = e => { handlers.seeking = false; command('seek',{ms:+e.target.value}); };
$('seek').onpointercancel = () => { handlers.seeking = false; };
let lastVolumeSent = 0;
$('level').oninput = e => {
  const n = +e.target.value;
  handlers.dragVolume = true;
  text('percent',n + '%');
  paintSlider(e.target);
  if (performance.now() - lastVolumeSent > 38) {
    command('volume',{value:n});
    lastVolumeSent = performance.now();
  }
};
$('level').onchange = e => { handlers.dragVolume = false; command('volume',{value:+e.target.value}); };
$('level').onpointercancel = () => { handlers.dragVolume = false; };

click('add',()=>$('files').click());
click('source-add',()=>{close();$('files').click();});
$('files').onchange = async e => {
  const files = [...e.target.files];
  e.target.value = '';
  if (!files.length) return;
  $('upload').hidden = false;
  $('add').disabled = $('source-add').disabled = true;
  const errors = [];
  let i = 0;
  for (const file of files) {
    text('upload-label', (++i) + '/' + files.length + ' · ' + file.name);
    $('progress').value = 0;
    try { await connection.upload(file,n=>$('progress').value = n); }
    catch (e) { errors.push(e.message); }
  }
  $('upload').hidden = true;
  $('add').disabled = $('source-add').disabled = false;
  if (errors.length) toast(errors.length + ' 首未加入 · ' + errors[0]);
  else toast('已添加 ' + files.length + ' 首歌曲');
};

let direct = false;
function switchLink(asDirect) {
  direct = asDirect;
  $('tab-share').setAttribute('aria-pressed',String(!direct));
  $('tab-direct').setAttribute('aria-pressed',String(direct));
  text('paste-tip', direct ? '粘贴你有权播放的公开 MP3、M4A、WAV 或 FLAC 地址。' :
    '在网易云音乐、QQ 音乐或汽水音乐里点「分享 → 复制链接」，粘贴到这里。');
  text('link-note',direct ? '由建房设备获取文件，最大 64 MB。登录页面、歌单和加密流不支持。' :
    '点歌请求会发到房间。建房端可解析网易云和汽水链接，也可用原 App 转播。');
  text('submit-link',direct ? '加入播放队列' : '发送到房间');
}
function openShare() { switchLink(false); show('share'); }
click('share',openShare);
click('tab-share',()=>switchLink(false));
click('tab-direct',()=>switchLink(true));
click('submit-link', async()=>{
  const value = $('paste').value.trim();
  if (!value) return toast('请先粘贴链接');
  if (value.length > 4096) return toast('分享内容过长，请只粘贴链接');
  $('submit-link').disabled = true;
  try {
    if (direct) {
      text('submit-link','正在获取音频…');
      await connection.request('/api/direct',{method:'POST',body:value});
      close(); toast('已加入播放队列');
    } else {
      if (!/https?:\/\/[^\s]+/i.test(value)) throw new Error('请粘贴带链接的音乐分享文案');
      if (!send({type:'share',text:value})) throw new Error('连接已断开，请稍后重试');
      close();
      toast('点歌请求已发送');
    }
    $('paste').value='';
  } catch (e) { toast(e.message || '无法添加，请检查链接'); }
  finally { $('submit-link').disabled = false; switchLink(direct); }
});
click('dismiss',()=>command('dismiss'));
click('open-link',()=>{
  const url = state?.suggestion?.url;
  if (!url) return;
  if (info.owner && native) native.openSong(url);
  else window.open(url,'_blank','noopener,noreferrer');
});
click('cast-toggle',()=>{ if (!state) return; command('cast',{enabled:!state.cast});close();});
click('live-toggle',()=>{
  if (!native || !info.owner || !state) return;
  if (state.live) native.stopLive();
  else {
    const checked = id => dashboard ? $(id).getAttribute('aria-checked') === 'true' : $(id).checked;
    native.requestLive(checked('hardware'),checked('keys'));
  }
  close();
});
click('native-join',()=>{ close(); native?.openNativeReceiver?.(); });
for (const action of ['toggle','prev','next']) click('media-'+action,()=>{
  command('media',{action});
  toast('已发送媒体按键，响应取决于音源 App');
});

if ('mediaSession' in navigator) {
  const actions = {play:'play',pause:'pause',nexttrack:'next',previoustrack:'prev'};
  for (const [action,value] of Object.entries(actions)) {
    try { navigator.mediaSession.setActionHandler(action,()=>{ if (!state?.live) command(value); }); } catch {}
  }
  try { navigator.mediaSession.setActionHandler('seekto',e=>{
    if (!state?.live) command('seek',{ms:e.seekTime*1000});
  }); } catch {}
}
window.addEventListener('keydown',e=>{
  if (e.code === 'Space' && e.target === document.body && joined && !sheetOpen() && !state?.live) {
    e.preventDefault(); $('play').click();
  }
});
document.addEventListener('visibilitychange',()=>{
  if (!document.hidden && joined && player.allowed) {
    if (!player.running) player.ctx.resume().catch(()=>{});
    else player.recover();
    try { if (navigator.wakeLock) navigator.wakeLock.request('screen').catch(()=>{}); } catch {}
  }
});
window.addEventListener('pagehide',()=>{player.disconnect(); connection.stop();});
window.addEventListener('pageshow',e=>{if (e.persisted) connection.connect();});
window.onSyncWaveBack = () => {
  if (document.querySelector('[data-sidebar="sidebar"][data-mobile]')) {
    window.dispatchEvent(new Event('syncwave:close-navigation'));
    return true;
  }
  if (sheetOpen()) {close();return true;}
  return false;
};
setInterval(()=>{if (joined && state && !document.hidden) updateClock(state,player,handlers.seeking);},100);
connection.connect();
