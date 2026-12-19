// All values crossing the network use milliseconds on a monotonic clock.
export const clamp = (x, min, max) => Math.min(max, Math.max(min, x));
export const median = xs => {
  const sorted = [...xs].sort((a,b) => a-b);
  const i = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[i] : (sorted[i-1] + sorted[i]) / 2;
};

export class Clock {
  constructor() { this.reset(); }
  reset(estimate = 0) {
    this.offset = estimate;
    this.samples = [];
    this.rtt = 0;
  }
  get locked() { return this.samples.length >= 3; }
  now(perf = performance.now()) { return perf + this.offset; }
  observe(t0, s1, s2, t3) {
    const delay = (t3 - t0) - (s2 - s1);
    if (![t0, s1, s2, t3, delay].every(Number.isFinite) || delay < -2 || delay > 1000 || s2 < s1) return;
    const shift = ((s1 - t0) + (s2 - t3)) / 2;
    // A suspended phone can resume with a different performance.now() epoch.
    if (this.samples.length && Math.abs(t3 - this.samples.at(-1).time) > 15000) this.reset(shift);
    this.samples.push({delay: Math.max(0, delay), shift, time: t3});
    this.samples = this.samples.filter(s => t3 - s.time < 30000).slice(-32);
    const best = [...this.samples].sort((a,b) => a.delay - b.delay)
      .slice(0, Math.max(1, Math.min(7, Math.ceil(this.samples.length / 3))));
    this.rtt = median(best.map(s => s.delay));
    const corrected = median(best.map(s => s.shift));
    const delta = corrected - this.offset;
    this.offset += this.samples.length <= 5 || Math.abs(delta) > 40 ? delta : delta * 0.38;
  }
}

// Timeline position at a specified physical output instant, including local speaker adjustment.
export function position(state, now, trim = 0) {
  if (!state) return 0;
  const elapsed = state.mode === 'playing' ? Math.max(0, now - state.at - trim) : 0;
  return clamp(state.pos + elapsed, 0, state.track.ms || Infinity);
}

// Convert the room epoch to the audio-render epoch. Never start a late joiner from zero.
export function plan(state, now, contextNow, latencyMs, delayMs) {
  const lead = Math.max(16, state.at + delayMs - now - latencyMs);
  return {
    when: contextNow + lead / 1000,
    offset: Math.max(0, state.pos + now + lead + latencyMs - state.at - delayMs) / 1000
  };
}

export function correction(ms) {
  if (!Number.isFinite(ms) || Math.abs(ms) < 1.5) return 1;
  return 1 + clamp(ms / 1500, -0.005, 0.005);
}

// Estimate how far the render timeline leads the samples leaving the speaker.
function stampedDelay(ctx, now, t) {
  let stamp;
  try { stamp = ctx.getOutputTimestamp?.(); } catch { return null; }
  if (stamp && stamp.contextTime > 0 && stamp.performanceTime > 0) {
    const age = now - stamp.performanceTime;
    const lag = (t - stamp.contextTime) * 1000 - age;
    if (age > -100 && age < 500 && lag >= 0 && lag < 1000) return lag;
  }
  return null;
}

function reportedDelay(ctx) {
  const latency = ((ctx.baseLatency || 0) + (ctx.outputLatency || 0)) * 1000;
  return latency > 0 && latency < 1000 ? latency : 18;
}

export function outputDelay(ctx, now) {
  return stampedDelay(ctx, now, ctx.currentTime) ?? reportedDelay(ctx);
}

// currentTime advances in render blocks. Filter the mapping between the two
// clocks instead of carrying a previous block's queue depth into the next one.
export class OutputClock {
  reset() {
    this.origins = [];
    this.last = this.lastStamp = -Infinity;
  }
  constructor() { this.reset(); }

  sample(ctx, now, t) {
    const lag = stampedDelay(ctx, now, t);
    const renderOrigin = now - t * 1000;
    const origin = renderOrigin + (lag ?? reportedDelay(ctx));
    // Prefer hardware stamps as soon as the audio device warms up. Bridge
    // occasional missing stamps, but expire mappings after a stall or resume.
    const recent = now - this.last < 500;
    if (lag === null && now - this.lastStamp < 350 && recent)
      return clamp(median(this.origins) - renderOrigin, 0, 1000);
    if (!recent || this.stamped !== (lag !== null)) this.reset();
    this.stamped = lag !== null;
    if (this.stamped) this.lastStamp = now;
    this.last = now;
    this.origins.push(origin);
    if (this.origins.length > 5) this.origins.shift();
    return clamp(median(this.origins) - renderOrigin, 0, 1000);
  }
}

// A live packet already represents past audio. Play as soon as the jitter budget permits,
// drop stale data and rebase rather than allowing a slow link to grow an unbounded delay.
export function planPacket(t, end, target, length) {
  // High-latency devices cannot meet an earlier hardware deadline. Keep their render
  // queue continuous instead of continually rescheduling packets on top of one another.
  const desired = Math.max(t + 0.018, target);
  if (!Number.isFinite(target) || length <= 0 || end > desired + 0.125) return null;
  if (end < t + 0.003 || desired - end > 0.075)
    return {when: Math.max(end,desired), rate:1};
  const difference = end - desired;
  const rate = 1 + (Math.abs(difference) < 0.002 ? 0 : clamp(difference * 0.28,-0.004,0.004));
  return {when:end,rate};
}
