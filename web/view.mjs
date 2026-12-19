import {cover, icon, qr} from './art.mjs';
import {position} from './timing.mjs';
export const $ = id => document.getElementById(id);
// The iOS page keeps its native HTML controls. The bundled dashboard registers
// shadcn renderers without importing React on iOS.
export const widgets = {};
export const sheetOpen = () => widgets.open ? widgets.open() : $('sheet').open;
export const closeSheet = () => widgets.close ? widgets.close() : $('sheet').close();
export const ask = (message,action) => {
  if (widgets.confirm) widgets.confirm(message,action);
  else if (confirm(message)) action();
};
export const text = (id, value) => { const n = $(id); if (n.textContent !== value) n.textContent = value; };
const elem = (tag, cls='', value='') => {
  const n = document.createElement(tag);
  n.className = cls;
  n.textContent = value;
  return n;
};
const glyph = name => { const i = elem('i'); icon(i,name); return i; };
const buttonIcon = (id,name) => {
  const target = $(id).querySelector('[data-playback-icon]');
  if (target) target.dispatchEvent(new CustomEvent('playback-icon',{detail:name}));
  else icon($(id).querySelector('i'),name);
};
const clockText = ms => {
  const n = Math.max(0,Math.floor(ms / 1000));
  return Math.floor(n/60) + ':' + String(n % 60).padStart(2,'0');
};
const nameOf = track => track.name.replace(/\.(mp3|flac|wav|m4a|mp4|aac|opus|aiff|ogg)$/i,'');
export const paintSlider = (el,value) => {
  if (value != null) el.value = value;
  if (widgets.open) return el.dispatchEvent(new Event('sync-value'));
  const pct = 100 * (+el.value - +el.min) / (+el.max - +el.min || 1);
  el.style.setProperty('--pct', pct + '%');
};
let noticeTimeout;
export function toast(message) {
  if (!message) return;
  if (widgets.toast) return widgets.toast(message);
  const el = $('toast');
  clearTimeout(noticeTimeout);
  ($('sheet').open ? $('sheet') : document.body).append(el);
  el.textContent = message;
  el.hidden = false;
  noticeTimeout = setTimeout(() => el.hidden = true, 4200);
}

export function gate(mode, title='', detail='') {
  $('gate').dataset.mode = mode;
  $('gate').hidden = mode === 'ready';
  $('app').hidden = mode !== 'ready';
  $('main').hidden = $('footer').hidden = mode !== 'ready';
  if (mode === 'ready') return;
  closeSheet();
  text('gate-title',title);
  text('gate-text',detail);
  $('pair').hidden = mode !== 'pair';
  $('enter').hidden = mode !== 'enter' && mode !== 'host';
  $('re-pair').hidden = $('recover').hidden = mode !== 'lost';
}

export function show(name) {
  let title;
  for (const node of document.querySelectorAll('[data-sheet]')) {
    node.hidden = node.dataset.sheet !== name;
    if (!node.hidden) title = node.dataset.title;
  }
  if (widgets.show) widgets.show(title);
  else {
    text('sheet-title',title);
    if (!$('sheet').open) $('sheet').showModal();
  }
  $('sheet-body').scrollTop = 0;
  $('close')?.focus({preventScroll:true});
}

export function buildInvite(info, install=false) {
  if (!info) return;
  const select = $('address');
  const previous = select.value;
  select.replaceChildren(...info.urls.map(url => new Option(url,url)));
  if (info.urls.includes(previous)) select.value = previous;
  $('install-tabs').hidden = !info.installer;
  $('tab-listen').setAttribute('aria-pressed',String(!install));
  $('tab-apk').setAttribute('aria-pressed',String(install));
  $('pin-box').hidden = install;
  text('copy-title', install ? '复制下载链接' : '复制邀请链接');
  $('qr').setAttribute('aria-label',install ? '安卓版下载二维码' : '房间邀请二维码');
  text('qr-detail',install ? '连接同一 Wi-Fi，用手机扫码下载。\n安装后即可用手机建房。' :
    '连接同一 Wi-Fi，用相机扫码加入。\niPhone 请用 Safari 打开。');
  text('qr-note', install ? '仅在可信网络中从这台电脑下载。' :
    '仅向信任的人分享邀请链接和房间码。');
  text('room-code',info.pin);
  $('qr-detail').hidden = $('qr-note').hidden = !info.urls.length;
  $('address-box').hidden = $('qr').hidden = !info.urls.length;
  $('no-wifi').hidden = !!info.urls.length;
  if (info.urls.length) qr($('qr'),select.value + (install ? info.installer : '#' + info.key));
}

let oldArt, queueKey;
export function draw(state, info, player, handlers) {
  if (!state || !info) return;
  const {track, mode, live, devices, queue, suggestion} = state;
  const localAndroid = info.android && info.owner && !!window.SyncWaveNative;
  const playing = mode === 'playing', pending = mode === 'loading';
  const actual = !player.online ? '正在重连' : !player.playback ? (playing ? '本机不播放 · 同步中' : '本机不播放') :
    live ? '实时转播' : player.problem ? '加载失败' :
    player.loading || pending ? '正在缓冲' : !player.unlocked ? '等待声音' :
    !player.clock.locked ? '正在对时' : playing ? '同步播放中' : state.pos ? '已暂停' : '准备就绪';
  text('playing-status', actual);
  text('mini-status',actual);
  text('online', player.online ? devices.length + ' 台在线' : '重连中');
  $('network').classList.toggle('offline', !player.online);
  document.querySelector('.player').classList.toggle('is-playing', player.online && (live || playing) && (player.unlocked || !player.playback));
  text('source-label',live ? '转播中' : state.cast ? '投放已开' : '音源');
  const title = live ? 'Android 实时转播' : nameOf(track);
  text('track-title',title);
  text('mini-title',title);
  $('track-title').title = title;
  text('track-detail', live ? (info.owner ? '本机播放 · 媒体采集' : '来自建房手机') :
    track.source + (track.size ? '  ·  ' + (track.size/1048576).toFixed(1) + ' MB' : ''));
  const artId = live ? 'live' : track.id;
  if (oldArt !== artId) {
    oldArt = artId;
    cover($('cover'),artId);
    $('mini-art').getContext('2d').drawImage($('cover'),0,0,120,120);
    if (artId === 'demo') $('sample-art').getContext('2d').drawImage($('cover'),0,0,120,120);
    document.title = title + ' · SyncWave';
    if ('mediaSession' in navigator && window.MediaMetadata) {
      try { navigator.mediaSession.metadata = new MediaMetadata({title, artist:'SyncWave', album:track.source}); } catch {}
    }
  }
  text('art-no', live ? 'LIVE' : String(Math.max(1,queue.findIndex(t => t.id === track.id)+1)).padStart(2,'0'));
  $('timeline').hidden = $('transport').hidden = live;
  $('live-meter').hidden = !live;
  $('live-buttons').hidden = !live || !state.canControl;
  text('live-status',state.liveStatus || '等待音源');
  $('play').setAttribute('aria-label',playing || pending ? '暂停' : '播放');
  $('play').classList.toggle('pending',pending);
  buttonIcon('play', pending ? 'loading' : playing ? 'pause' : 'play');
  for (const id of ['prev','next']) $(id).disabled = !queue.length;
  $('play').disabled = !player.online || (player.playback && !!player.problem);
  $('mini-play').hidden = live && !state.canControl;
  $('mini-play').disabled = !player.online || (!live && player.playback && !!player.problem);
  $('mini-play').setAttribute('aria-label',live ? '播放或暂停音源' : $('play').getAttribute('aria-label'));
  buttonIcon('mini-play', live ? 'headphones' : pending ? 'loading' : playing ? 'pause' : 'play');
  const repeat = {one:'单曲循环', list:'列表循环', stop:'顺序播放'}[state.repeat];
  if (widgets.probes) {
    text('stat-devices',String(devices.length));
    const ready = devices.filter(d => d.playback !== false && d.unlocked && (live || d.ready) && !d.error).length;
    text('stat-ready',ready + ' 台已就绪');
    text('stat-songs',String(queue.length));
    text('stat-mode',live ? '实时转播' : repeat);
    const synced = player.online && player.clock.locked;
    text('stat-clock',!player.online ? '正在重连' : synced ? '时钟已同步' : '正在对时');
  }
  $('repeat').title = repeat;
  $('repeat').setAttribute('aria-label',repeat);
  buttonIcon('repeat',state.repeat === 'list' ? 'repeat' : state.repeat);
  $('seek').disabled = !track.ms || (player.playback && !!player.problem);
  $('seek').max = track.ms || 1;
  text('duration',track.ms ? clockText(track.ms) : '–:––');
  $('unlock-again').hidden = !player.playback || !!player.unlocked || !player.online;
  $('retry').hidden = !player.playback || !player.problem;
  if (!handlers.dragVolume) {
    paintSlider($('level'),state.level);
    text('percent',state.muted ? '静音' : state.level + '%');
  }
  buttonIcon('mute',state.muted || state.level === 0 ? 'muted' : 'volume');
  $('mute').setAttribute('aria-label',state.muted ? '取消静音' : '静音');
  const limitVolume = live && info.owner && !state.linkVolume;
  $('level').disabled = $('mute').disabled = false;
  document.querySelector('label[for=level]').textContent = live && !state.linkVolume ? '接收端音量' : '同步音量';
  $('level').title = limitVolume ? '只调节其他接收设备的音量' : '房间播放器音量';
  text('device-count',String(devices.length));
  $('pair-phone').hidden = devices.length > 1;
  text('foot-status',info.owner ? '建房设备 · 同一 Wi-Fi' : '局域网播放 · 请保持前台');
  const members = devices.map(device => {
    const local = info.id === device.id;
    const pc = /windows|mac|pc|电脑|linux/i.test(device.name);
    const playback = device.playback !== false;
    const canToggle = !(live && device.owner);
    const extra = [local ? '本机' : '', device.owner ? '房主' : '', device.udp ? 'UDP 原生' : '',
      device.rtt ? device.rtt + ' ms 往返' : ''].filter(Boolean);
    const detail = extra.join(' · ') || '局域网设备';
    const active = playback && device.unlocked && (live || device.ready);
    const status = !playback ? '不播放' : !device.unlocked ? '未启用' :
      live ? device.owner ? '音源' : (device.udp ? 'UDP同步' : '接收中') : device.error ? '解码失败' :
        !device.ready ? '缓冲中' : playing ? '播放中' : '已就绪';
    if (widgets.members) return {device,id:device.id,local,pc,name:device.name,extra:detail,status,playback,canToggle};
    const item = elem('li','member' + (local ? ' self' : '') + (playback ? '' : ' silent'));
    const image = elem('div','member-icon');
    image.append(glyph(pc ? 'pc' : 'phone'));
    const desc = elem('div','description');
    desc.append(elem('b','',device.name),elem('small','',detail));
    const tag = elem('span',active ? 'tag' : 'tag wait',status);
    item.append(image,desc,tag);
    if (canToggle) {
      const toggle = elem('button','plain circle secondary member-toggle');
      toggle.setAttribute('aria-pressed',String(playback));
      toggle.setAttribute('aria-label',(playback ? '关闭 ' : '开启 ') + device.name + ' 播放');
      toggle.title = playback ? '设为不播放' : '恢复该设备播放';
      toggle.append(glyph(playback ? 'volume' : 'muted'));
      toggle.onclick = () => handlers.togglePlayback(device);
      item.append(toggle);
    }
    return item;
  });
  if (widgets.members) widgets.members(members,handlers);
  else $('members').replaceChildren(...members);
  const key = track.id + ':' + queue.map(t=>t.id).join(',') + ':' + live;
  if (key !== queueKey) {
    queueKey = key;
    text('queue-count',String(queue.length));
    const songs = queue.map((t,i) => {
      const selected = t.id === track.id && !live;
      const extra = t.source + ' · ' + (t.size / 1048576).toFixed(1) + ' MB';
      if (widgets.songs) return {track:t,number:i+1,selected,name:nameOf(t),extra};
      const item = elem('li','song' + (selected ? ' selected' : ''));
      const btn = elem('button','plain');
      btn.disabled = live;
      btn.title = t.name;
      btn.onclick = () => handlers.select(t.id);
      const num = elem('span','track-number', selected ? '' : String(i+1).padStart(2,'0'));
      if (selected) num.append(glyph('wave'));
      const desc = elem('div','description');
      desc.append(elem('b','',nameOf(t)),elem('small','',extra));
      btn.append(num,desc);
      const remove = elem('button','plain circle secondary');
      remove.setAttribute('aria-label','移除 ' + t.name);
      remove.append(glyph('x'));
      remove.onclick = () => handlers.remove(t);
      item.append(btn,remove);
      return item;
    });
    if (widgets.songs) widgets.songs(songs,handlers,live);
    else $('songs').replaceChildren(...songs);
  }
  $('empty').hidden = !!queue.length || !!suggestion;
  $('request').hidden = !suggestion;
  if (suggestion) {
    text('request-provider',suggestion.provider + ' · 点歌请求');
    text('request-title',suggestion.label);
    const resolve = info.owner && !live && suggestion.provider !== 'QQ 音乐';
    $('music-request').hidden = !resolve;
    text('request-info',resolve ? '解析歌曲或歌单后可选歌播放，汽水可能仅提供试听。' : localAndroid ? live ? '打开原 App 播放，其他设备可接收允许转播的声音。' :
      '这是歌曲页面。先开启转播，再打开原 App 播放。' : info.android ?
      '请在建房手机开启转播并打开原 App。分享页面本身不含音频。' :
      '请在建房端处理点歌请求，也可以使用 DLNA 投放。');
    $('relay').hidden = !localAndroid || live;
    $('open-link').hidden = info.android && !info.owner;
  }
  $('jitter-box').hidden = info.owner || !live;
  $('automatic').hidden = !localAndroid && !info.desktopCalibration;
  $('auto-sync').disabled = live;
  if ($('sync-switch')) $('sync-switch').disabled = live;
  $('calibrate').disabled = live;
  $('tick').disabled = live;
  $('demo').disabled = live;
  $('quick-demo').hidden = live;
  $('demo').hidden = !queue.length && !suggestion;
  $('queue-hint').hidden = !$('demo').hidden;
  $('exit').textContent = info.owner ? localAndroid ? '结束房间' : '如何结束房间' : '退出房间';
  $('cast-toggle').hidden = !info.owner;
  $('cast-toggle').disabled = live;
  text('cast-toggle', state.cast ? '关闭 DLNA 投放' : '开启 DLNA 投放');
  text('cast-note', state.cast ? '请在已加入房间的手机上，用支持 DLNA 的 App 选择 SyncWave，投放后回到播放器。' :
    (info.owner ? '开启后，可在兼容的音乐 App 中选择 SyncWave。仅接收已配对设备的可播放文件。' :
      '请先在建房设备的「音源」中开启。支持 DLNA 的 App 可选择 SyncWave，投放后回到此页面。'));
  $('live-toggle').hidden = !localAndroid;
  $('native-join').hidden = !localAndroid;
  $('link-hardware').hidden = !localAndroid || live;
  $('link-keys').hidden = !localAndroid || live;
  text('live-toggle',live ? '停止实时转播' : '开始实时转播');
  text('live-note',localAndroid ? '在系统窗口授权后，切到一加上的音乐 App 播放。接收设备保持此页面打开。' :
    info.android ? '在建房手机开启转播，播放允许采集的歌曲。此设备保持页面打开。' :
      '此功能需要 Android 手机建房。Windows 可作为接收端。');
}

export function updateClock(state, player, seeking) {
  if (!state) return;
  widgets.probes?.(player.online ? player.clock.samples : []);
  const time = position(state,player.clock.now());
  if (!seeking) paintSlider($('seek'),time);
  text('elapsed',clockText(seeking ? +$('seek').value : time));
  if (sheetOpen()) {
    const tracking = player.voice && !player.voice.ended && player.drift.length >= 3;
    text('sync-status', state.live ? '实时转播使用单独的缓冲设置。' :
      !player.autoSync ? '仅在起播和跳转时对齐，播放中不自动纠偏。' :
      !player.online || !player.unlocked || !player.clock.locked ? '等待开启声音并同步时钟。' :
      !tracking ? '播放时持续跟踪输出延迟，自动纠正偏差。' :
      player.voice.speed !== 1 ? '正在微调播放速度，缩小进度偏差。' :
      '正在跟随房间进度，自动补偿输出延迟。');
    text('ping-stat', player.clock.locked ? Math.round(player.clock.rtt) + ' ms' : '—');
    text('output-stat', player.unlocked ? Math.round(player.latency) + ' ms' : '—');
    text('drift-stat', tracking && !state.live ? Math.round(player.measured) + ' ms' : '—');
  }
}
