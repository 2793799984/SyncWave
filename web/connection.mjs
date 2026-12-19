import {Clock} from './timing.mjs';

export class Connection {
  constructor(events) {
    this.events = events;
    this.clock = new Clock();
    const fragment = new URLSearchParams(location.hash.slice(1).replace(/^([A-Za-z0-9_-]+)(&|$)/, 'key=$1$2'));
    this.key = fragment.get('key') || sessionStorage.getItem('sw.key') || '';
    this.peerId = '';
    this.shareText = fragment.get('share')?.slice(0,4096) || '';
    this.counter = 0;
    this.generation = 0;
    this.times = new Map();
    this.retries = 0;
    this.everReady = false;
    this.timers = [];
    if (location.hash) {
      sessionStorage.setItem('sw.key', this.key);
      history.replaceState(null, '', location.pathname);
    }
    document.addEventListener('visibilitychange', () => {
      if (document.hidden || this.stopped) return;
      this.resume();
    });
    window.addEventListener('online', () => { if (!this.stopped) this.resume(); });
    window.addEventListener('pageshow', e => { if (e.persisted && !this.stopped) this.resume(); });
  }

  resume() {
    if (!this.key) return;
    if (!this.connected || performance.now() - this.lastPong > 8000) this.connect();
    else this.sample();
  }

  reconnect() {
    this.retries = 0;
    this.connect();
  }

  connect() {
    if (!this.key) { this.events.pair(); return; }
    this.stop();
    this.stopped = false;
    this.events.attempt(this.retries);
    const gen = this.generation;
    const ws = this.ws = new WebSocket('ws://' + location.host + '/socket', ['sw1','key.' + this.key]);
    ws.binaryType = 'arraybuffer';
    const timeout = setTimeout(() => { if (!this.connected) ws.close(); }, 6500);
    ws.onmessage = e => {
      if (gen !== this.generation) return;
      if (e.data instanceof ArrayBuffer) { this.events.packet(e.data); return; }
      let data;
      try { data = JSON.parse(e.data); } catch { return; }
      if (!data || typeof data !== 'object') return;
      if (data.type === 'welcome') {
        clearTimeout(timeout);
        this.everReady = this.connected = true;
        this.peerId = data.id || '';
        this.retries = 0;
        this.lastPong = performance.now();
        this.clock.reset(data.now - performance.now());
        this.events.welcome(data);
        this.sample();
        this.heartbeat = setInterval(() => {
          if (performance.now() - this.lastPong > 12000) return ws.close();
          this.ping();
          this.events.status();
        }, 2300);
      } else if (data.type === 'pong') {
        const time = this.times.get(data.id);
        if (time == null) return;
        this.times.delete(data.id);
        this.lastPong = performance.now();
        const before = this.clock.locked;
        this.clock.observe(time, data.s1, data.s2, this.lastPong);
        if (!before && this.clock.locked) this.events.synced();
      } else if (data.type === 'state') this.events.state(data);
      else if (data.type === 'probe' || data.type === 'calibrated') this.events.probe(data);
      else if (data.type === 'network') this.events.network(data.urls);
      else if (data.message) this.events.toast(data.message);
    };
    ws.onclose = () => {
      clearTimeout(timeout);
      if (gen !== this.generation) return;
      this.clear();
      this.connected = false;
      ++this.retries;
      this.events.dropped(this.retries);
      if (!this.everReady && this.retries >= 3) return;
      this.retry = setTimeout(() => this.connect(), Math.min(7000, 450 * 1.8 ** Math.min(6, this.retries-1)));
    };
  }

  clear() {
    clearInterval(this.heartbeat);
    clearTimeout(this.retry);
    this.timers.forEach(clearTimeout);
    this.timers = [];
    this.times.clear();
  }

  stop() {
    this.generation++;
    this.stopped = true;
    this.clear();
    this.connected = false;
    this.ws?.close();
  }

  send(command) {
    if (this.ws?.readyState !== WebSocket.OPEN) return false;
    this.ws.send(JSON.stringify(command));
    return true;
  }

  ping() {
    const id = ++this.counter;
    this.times.set(id, performance.now());
    this.send({type:'ping', id});
    if (this.times.size > 32) this.times.delete(this.times.keys().next().value);
  }

  sample() {
    this.timers.forEach(clearTimeout);
    this.timers = [0,42,86,135,205,320,510,810,1250,1900].map(ms => setTimeout(() => this.ping(), ms));
  }

  async pair(pin) {
    const reply = await fetch('/pair', {method:'POST', headers:{'Content-Type':'application/json'}, body:pin});
    if (!reply.ok) throw new Error(await reply.text());
    this.key = (await reply.json()).key;
    sessionStorage.setItem('sw.key', this.key);
    this.retries = 0;
    this.connect();
  }

  forget() {
    this.stop();
    sessionStorage.removeItem('sw.key');
    this.key = '';
    this.peerId = '';
    this.everReady = false;
    this.events.pair();
  }

  async request(path, options = {}) {
    const headers = {'Authorization':'Bearer ' + this.key};
    if (this.peerId) headers['X-Peer-Id'] = this.peerId;
    const result = await fetch(path, {...options, headers});
    if (!result.ok) throw Object.assign(new Error(await result.text()),{status:result.status});
    return result;
  }

  upload(file, progress) {
    return new Promise((resolve, reject) => {
      if (file.size > 64*1024*1024) return reject(new Error('单曲最大 64 MB'));
      const xhr = new XMLHttpRequest();
      xhr.open('POST','/api/upload');
      xhr.timeout = 180000;
      xhr.setRequestHeader('Authorization','Bearer ' + this.key);
      xhr.setRequestHeader('X-Track-Name',encodeURIComponent(file.name.slice(0,180)));
      xhr.upload.onprogress = e => { if (e.lengthComputable) progress(Math.round(e.loaded/e.total*100)); };
      xhr.onload = () => {
        if (xhr.status !== 200) return reject(new Error(xhr.responseText || '上传失败，请重试'));
        try { resolve(JSON.parse(xhr.responseText)); }
        catch { reject(new Error('服务器响应异常，请重试')); }
      };
      xhr.onerror = xhr.ontimeout = () => reject(new Error('网络中断，请检查房间连接'));
      xhr.send(file);
    });
  }
}
