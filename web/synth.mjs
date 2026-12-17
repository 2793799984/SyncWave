// The tutorial song and metronome are deterministic and generated locally, offline.
export function synth(ctx, id) {
  const rate = 24000;
  const click = id === 'tick';
  const out = ctx.createBuffer(1, rate * (click ? 30 : 32), rate);
  const data = out.getChannelData(0);
  const tau = 2 * Math.PI;
  let seed = 7081;
  const noise = () => (seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0) / 2147483648 - 1;

  function tone(time, length, hz, volume, decay, kind) {
    const start = Math.round(time * rate);
    const n = Math.min(data.length - start, Math.floor(length * rate));
    const w = tau * hz / rate;
    const e = Math.exp(-decay / rate);
    let env = volume;
    for (let i = 0; i < n; i++) {
      const x = i * w;
      const attack = kind === 'pad' ? 4200 : kind === 'pluck' ? 80 : 14;
      const edge = Math.min(i / attack, 1, (n - i) / Math.min(700, n / 4));
      let wave;
      if (kind === 'kick') wave = Math.sin(x + 5.8 * (1 - Math.exp(-i / 550)));
      else if (kind === 'hat') wave = noise();
      else if (kind === 'pluck') wave = 0.8 * Math.sin(x) + 0.17 * Math.sin(x * 2) + 0.03 * Math.sin(x * 3);
      else if (kind === 'pad') wave = (Math.sin(x) + Math.sin(x * 1.004)) * 0.5;
      else wave = Math.sin(x);
      data[start + i] += env * edge * wave;
      env *= e;
    }
  }
  if (click) {
    for (let i = 0; i < 30; i++) tone(i + 0.25, 0.075, i % 4 === 0 ? 1480 : 990, 0.48, 65, 'sine');
    return out;
  }
  const hz = note => 440 * 2 ** ((note - 69) / 12);
  const chords = [[50,57,60,65,69],[46,53,57,62,65],[41,48,55,60,64],[48,55,59,62,67]];
  const line = [2,4,3,1,3,2,4,3,2,4,3,1,2,3,1,2];
  for (let bar = 0; bar < 16; bar++) {
    const chord = chords[bar % 4];
    const at = bar * 2;
    for (const note of chord.slice(1)) tone(at, 2.26, hz(note), 0.054, 0.53, 'pad');
    for (let step = 0; step < 8; step++) {
      const t = at + step * 0.25;
      if (step === 0 || step === 4 || (bar >= 4 && step === 6)) {
        tone(t, 0.33, 56, 0.32, 13, 'kick');
        tone(t, 0.55, hz(chord[0] - 12), 0.18, 4, 'sine');
      }
      if (step % 2) tone(t, 0.055, 1, 0.085, 66, 'hat');
      if (step % 4 === 2 && bar > 1) tone(t, 0.17, 1, 0.12, 30, 'hat');
      if (![0,3,4,6].includes(step)) continue;
      const idx = line[bar % 4 * 4 + [0,3,4,6].indexOf(step)];
      const pitch = hz(chord[idx] + ((bar >= 8 && bar < 12) ? 24 : 12));
      tone(t, 0.64, pitch, 0.21, 5.4, 'pluck');
      tone(t + 0.375, 0.51, pitch, 0.055, 6, 'pluck');
    }
  }
  for (let i = 0; i < rate; i++) data[data.length - i - 1] *= i / rate;
  return out;
}
