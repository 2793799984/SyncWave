import {clamp, median, outputDelay, plan, correction, planPacket} from './timing.mjs';
import {synth} from './synth.mjs';
import {pcmWave} from './wav.mjs';

export class Player {
  constructor(clock, send, media, changed, toast) {
    Object.assign(this, {clock, send, media, changed, toast});
    this.ctx = null;
    this.latency = 18;
    this.observations = [];
    this.delay = +localStorage.getItem('sw.delay') || 0;
    this.trim = +(localStorage.getItem('sw.trim') ?? 100);
    this.jitter = +(localStorage.getItem('sw.jitter') ?? 55);
    this.measured = 0;
    this.drift = [];
    this.activePackets = new Set();
    this.online = false;
    this.frameEnd = 0;
    this.serial = 0;
    this.loading = '';
    this.bufferId = '';
    this.problem = '';
    this.applied = -1;
    this.owner = false;
    setInterval(() => this.measure(), 250);
    setInterval(() => this.check(), 480);
  }

  get running() { return this.ctx?.state === 'running'; }
  get unlocked() { return this.running && this.allowed; }

  async enable() {
    try {
      if (!this.ctx) {
        if (navigator.audioSession) {
          try { navigator.audioSession.type = 'playback'; } catch {}
        }
        const Audio = window.AudioContext || window.webkitAudioContext;
        this.ctx = new Audio({latencyHint:'interactive'});
        this.gain = this.ctx.createGain();
        this.gain.gain.value = 0;
        this.gain.connect(this.ctx.destination);
        this.ctx.onstatechange = () => {
          if (this.running && this.allowed) this.recover();
          else { this.stop(); this.status(); this.changed(); }
        };
      }
      // Initiate audio synchronously inside the tap handler, before the first await on iOS.
      const empty = this.ctx.createBufferSource();
      empty.buffer = this.ctx.createBuffer(1, 1, this.ctx.sampleRate);
      empty.connect(this.ctx.destination);
      empty.start();
      const resume = this.ctx.resume();
      await Promise.race([resume, new Promise(resolve => setTimeout(resolve, 900))]);
      if (!this.running) throw new Error('请再点一次开启声音，并检查是否有其他 App 占用音频');
      this.allowed = true;
      this.recover();
      return true;
    } catch (e) {
      this.toast(e.message || '无法启用声音，请在系统浏览器中打开');
      this.changed();
      return false;
    }
  }

  recover() {
    if (!this.unlocked) return;
    this.observations.length = 0;
    this.measure();
    this.status();
    this.volume(true);
    this.applied = -1;
    this.prepare();
    this.changed();
  }

  identify(owner) {
    this.owner = owner;
    this.online = true;
    this.state = null;
    this.applied = -1;
    this.lastLevel = null;
    this.hasReported = false;
  }

  disconnect() {
    this.online = false;
    this.stop();
    this.cancelLoad();
    this.resetLive();
  }

  receive(state) {
    const old = this.state;
    this.state = state;
    if (old?.track.id !== state.track.id || !!old?.live !== state.live) {
      this.cancelLoad();
      this.stop();
      this.resetLive();
      if (this.bufferId !== state.track.id) { this.bufferId = ''; this.buffer = null; }
      this.problem = '';
      this.hasReported = false;
    }
    this.volume();
    this.prepare();
  }

  setLocal(name, value) {
    this[name] = value;
    localStorage.setItem('sw.' + name, value);
    if (name === 'trim') this.volume(true);
    if (name === 'delay') { this.applied = -1; this.apply(); }
    if (name === 'jitter') this.resetLive();
    this.status();
  }

  volume(force = false) {
    if (!this.ctx || !this.state) return;
    const {muted, level, levelAt} = this.state;
    const value = muted ? 0 : (level / 100) * (this.trim / 100);
    if (!force && value === this.lastLevel) return;
    this.lastLevel = value;
    const now = this.ctx.currentTime;
    const t = now + clamp(levelAt - this.clock.now() - this.latency, 0, 70) / 1000;
    const g = this.gain.gain;
    g.cancelScheduledValues(now);
    g.setTargetAtTime(value, t, 0.008);
  }

  cancelLoad() {
    this.serial++;
    this.controller?.abort();
    this.loading = '';
  }

  retry() {
    this.problem = '';
    this.hasReported = false;
    this.prepare();
  }

  async prepare() {
    if (!this.online || !this.unlocked || !this.state || this.state.live) return;
    const id = this.state.track.id;
    if (this.bufferId === id && this.buffer) {
      if (!this.hasReported && this.clock.locked) {
        this.hasReported = true;
        this.send({type:'ready', id, ms:this.buffer.duration * 1000});
      }
      this.apply();
      return;
    }
    if (this.loading === id || this.problem) return;
    this.loading = id;
    this.controller = new AbortController();
    const serial = ++this.serial;
    this.changed();
    try {
      let buffer;
      if (id === 'demo' || id === 'tick') {
        buffer = synth(this.ctx, id);
      } else {
        const bytes = await this.media(id, this.controller.signal);
        if (serial !== this.serial) return;
        if (bytes.byteLength !== this.state.track.size) throw new Error('未完整收到音频，请检查连接后重试');
        buffer = pcmWave(this.ctx,bytes) || await this.ctx.decodeAudioData(bytes);
      }
      if (serial !== this.serial) return;
      if (buffer.duration < 0.1 || buffer.duration > 1800) throw new Error('时长需在 0.1 秒至 30 分钟内');
      this.buffer = buffer;
      this.bufferId = id;
      this.loading = '';
      this.hasReported = false;
      this.prepare();
    } catch (e) {
      if (serial !== this.serial) return;
      this.loading = '';
      this.problem = e.name === 'EncodingError' ? '当前设备无法解码，请换用 MP3、M4A 或 WAV' : e.message || '音频加载失败';
      this.send({type:'ready', id, ms:0, error:this.problem});
      this.toast(this.problem);
    } finally { if (serial === this.serial) this.changed(); }
  }

  stop(when = this.ctx?.currentTime ?? 0) {
    const old = this.voice;
    this.voice = null;
    this.drift.length = 0;
    this.measured = 0;
    this.applied = -1;
    if (!old) return;
    const t = Math.max(when, this.ctx.currentTime);
    const g = old.fade.gain;
    g.cancelScheduledValues(t);
    g.setTargetAtTime(0, t, 0.0025);
    try { old.node.stop(t + 0.014); } catch {}
  }

  apply() {
    const s = this.state;
    if (!this.online || !this.unlocked || !this.clock.locked || !s || s.live ||
        this.bufferId !== s.track.id || this.applied === s.rev) return;
    const t = this.ctx.currentTime;
    const now = this.clock.now();
    if (s.mode !== 'playing') {
      const wait = s.mode === 'paused' ? clamp(s.at + this.delay - now - this.latency, 0, 1200) : 0;
      this.stop(t + wait / 1000);
      this.applied = s.rev;
      return;
    }
    const {when, offset} = plan(s, now, t, this.latency, this.delay);
    this.stop(when);
    this.applied = s.rev;
    if (offset >= this.buffer.duration) return;
    const node = this.ctx.createBufferSource();
    const fade = this.ctx.createGain();
    node.buffer = this.buffer;
    node.connect(fade);
    fade.connect(this.gain);
    fade.gain.setValueAtTime(0, when);
    fade.gain.linearRampToValueAtTime(1, when + 0.005);
    node.onended = () => { node.disconnect(); fade.disconnect(); };
    node.start(when, offset);
    this.voice = {node, fade, when, anchor:when, offset, speed:1};
  }

  measure() {
    if (!this.running) return;
    this.observations.push(outputDelay(this.ctx, performance.now()));
    if (this.observations.length > 11) this.observations.shift();
    this.latency = median(this.observations);
  }

  check() {
    const v = this.voice, s = this.state;
    if (!v || !this.unlocked || !this.online || !this.clock.locked || s.mode !== 'playing' || s.live) return;
    const t = this.ctx.currentTime;
    if (t - v.when < 0.2) return;
    // Compare in render time, not current wall time: rendered samples are still queued for output.
    const rendered = v.offset + (t - v.anchor) * v.speed;
    const expected = s.pos + this.clock.now() + this.latency - s.at - this.delay;
    this.drift.push(expected - rendered * 1000);
    if (this.drift.length > 5) this.drift.shift();
    this.measured = median(this.drift);
    if (this.drift.length < 3) return;
    if (Math.abs(this.measured) > 50) {
      this.applied = -1;
      this.apply();
      return;
    }
    const next = correction(this.measured);
    if (Math.abs(next - v.speed) < 0.00005) return;
    v.node.playbackRate.setValueAtTime(next, t);
    Object.assign(v, {anchor:t, offset:rendered, speed:next});
  }

  status() {
    if (this.online) this.send({type:'status', rtt:this.clock.rtt, latency:this.latency,
      drift:this.measured, delay:this.delay, unlocked:!!this.unlocked});
  }

  resetLive() {
    for (const source of this.activePackets) { try { source.stop(); } catch {} }
    this.activePackets.clear();
    this.frameEnd = 0;
    this.lastSeq = -1;
  }

  probe(message) {
    if (!this.unlocked || !this.clock.locked || !this.online || this.state?.live) return;
    const {ctx} = this;
    // Use fresh, untrimmed timing so the result is an absolute correction, not an increment.
    const when = ctx.currentTime + (message.at - this.clock.now() - this.latency) / 1000;
    if (when < ctx.currentTime + 0.035 || when > ctx.currentTime + 2) return;
    const tone = ctx.createBuffer(1,2160,48000);
    const samples = tone.getChannelData(0);
    const [a,b] = message.up ? [900,3300] : [3300,900];
    for (let i=0;i<samples.length;i++) {
      const t = i / 48000;
      const phase = 2 * Math.PI * (a*t + (b-a)*t*t / 0.09);
      samples[i] = 0.56 * Math.sin(phase) * Math.sin(Math.PI*t / 0.045)**2;
    }
    this.probeId = message.id;
    for (let i=0;i<3;i++) {
      const node = ctx.createBufferSource();
      node.buffer = tone;
      node.connect(this.gain);
      node.onended = () => { node.disconnect(); this.activePackets.delete(node); };
      this.activePackets.add(node);
      node.start(when+i*0.9);
    }
    this.toast('正在校准 · 请让两台设备保持静止');
  }

  packet(data) {
    if (!this.unlocked || !this.state?.live || this.owner || !this.clock.locked ||
        data.byteLength <= 16 || data.byteLength % 4) return;
    const info = new DataView(data);
    const seq = info.getUint32(0, true);
    const rate = info.getUint32(4, true);
    const sent = info.getFloat64(8, true);
    if (rate !== 48000 || !Number.isFinite(sent)) return;
    const frames = (data.byteLength - 16) / 4;
    const t = this.ctx.currentTime;
    const age = this.clock.now() - sent;
    const roomDelay = Math.max(this.jitter, this.state.liveDelay || 75);
    if (age > Math.max(260,roomDelay + this.delay + 120) || age < -50) return;
    const target = t + (roomDelay + this.delay - age - this.latency) / 1000;
    if (seq !== this.lastSeq + 1 && this.frameEnd < t) this.frameEnd = 0;
    this.lastSeq = seq;
    const schedule = planPacket(t, this.frameEnd, target, frames / rate);
    if (!schedule || target > t + 1) return;
    this.measured = (schedule.when - target) * 1000;
    const buffer = this.ctx.createBuffer(2, frames, rate);
    const left = buffer.getChannelData(0), right = buffer.getChannelData(1);
    const samples = new Int16Array(data, 16);
    for (let i = 0; i < frames; i++) {
      left[i] = samples[2*i] / 32768;
      right[i] = samples[2*i+1] / 32768;
    }
    const node = this.ctx.createBufferSource();
    node.buffer = buffer;
    node.playbackRate.value = schedule.rate;
    node.connect(this.gain);
    node.onended = () => { node.disconnect(); this.activePackets.delete(node); };
    this.activePackets.add(node);
    node.start(schedule.when);
    this.frameEnd = schedule.when + buffer.duration / schedule.rate;
  }
}
