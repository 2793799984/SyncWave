import qrcode from './qrcode.mjs';

const paths = {
  wave:'M2 10v4m4-8v12m4-15v18m4-14v10m4-12v14m4-9v4',
  mark:'M3 11v3m4-6v9m5-14v18m5-14v9m4-6v4',
  qr:'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h3v3h4m-7 0v4m4 0h3m0-7v.1',
  down:'M5 9l7 7 7-7', right:'M9 5l7 7-7 7',
  radio:'M7.5 7.5a6.4 6.4 0 0 0 0 9m9-9a6.4 6.4 0 0 1 0 9M4.5 4.5a10.6 10.6 0 0 0 0 15m15-15a10.6 10.6 0 0 1 0 15M14 12a2 2 0 1 0-4 0 2 2 0 1 0 4 0',
  prev:'M5 4Q4 4 4 5v14q0 1 1 1h1q1 0 1-1v-6l11 7q2 1 2-1V5q0-2-2-1L7 11V5Q7 4 6 4Z',
  next:'M19 4q1 0 1 1v14q0 1-1 1h-1q-1 0-1-1v-6L6 20q-2 1-2-1V5q0-2 2-1l11 7V5q0-1 1-1Z',
  play:'M6.2 4.7C6.2 3.1 7.7 2.6 9 3.4l12 7.2c1.15.7 1.15 2.1 0 2.8L9 20.6c-1.3.8-2.8.3-2.8-1.3Z',
  pause:'M5 5Q5 3 7 3h1q2 0 2 2v14q0 2-2 2H7q-2 0-2-2Zm9 0q0-2 2-2h1q2 0 2 2v14q0 2-2 2h-1q-2 0-2-2Z',
  loading:'M20.7 12a8.7 8.7 0 1 1-8.7-8.7',
  list:'M3 5h18M3 11h11M3 17h8m6-2v6l5-3z',
  repeat:'M4 11V9a3 3 0 0 1 3-3h13m-3-3 3 3-3 3m3 4v2a3 3 0 0 1-3 3H4m3-3-3 3 3 3',
  one:'M4 11V9a3 3 0 0 1 3-3h13m-3-3 3 3-3 3m3 4v2a3 3 0 0 1-3 3H4m3-3-3 3 3 3m4-10 1.5-1v4.5',
  stop:'M4 6h16M4 12h10M4 18h10M18 12v6h4v-6Z',
  volume:'M3 9h4l5-5v16l-5-5H3zM16 8a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14',
  muted:'M3 9h4l5-5v16l-5-5H3zM16 9l6 6m-6 0 6-6',
  sliders:'M3 6h4m4 0h10M3 12h10m4 0h4M3 18h4m4 0h10M7 4v4m10 2v4M7 16v4',
  'add-device':'M12 21H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v5m-7 8h3m4-2h7m-3.5-3.5v7',
  headphones:'M3 14v-2a9 9 0 0 1 18 0v2m-18 0q0-2 2-2h2q1 0 1 1v6q0 1-1 1H5q-2 0-2-2Zm18 0q0-2-2-2h-2q-1 0-1 1v6q0 1 1 1h2q2 0 2-2Z',
  link:'M9 15l6-6m-3-2 3-3a4.3 4.3 0 1 1 6 6l-3 3m-6 4-3 3a4.3 4.3 0 0 1-6-6l3-3',
  plus:'M12 4v16M4 12h16', x:'M6 6l12 12M18 6 6 18',
  external:'M14 3h7v7m0-7L10 14m0-10H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-5',
  music:'M9 18V6l12-3v13M9 10l12-3M9 18a3.5 3 0 1 1-7 0 3.5 3 0 0 1 7 0Zm12-2a3.5 3 0 1 1-7 0 3.5 3 0 0 1 7 0Z',
  info:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 11v5m0-9v.1',
  copy:'M8 8h12v13H8zM4 16V3h12',
  pulse:'M2 12h5l3-8 4 16 3-8h5',
  cast:'M3 18a3 3 0 0 1 3 3m-3-7a7 7 0 0 1 7 7M3 10a11 11 0 0 1 11 11M3 6V5q0-2 2-2h15q2 0 2 2v13q0 2-2 2h-2',
  phone:'M8 2h8q2 0 2 2v16q0 2-2 2H8q-2 0-2-2V4q0-2 2-2ZM10 18.5h4',
  pc:'M4 4h16q2 0 2 2v9q0 2-2 2H4q-2 0-2-2V6q0-2 2-2Zm8 13v4m-4 0h8'
};

export function icon(el, name) {
  if (!name || !paths[name]) return;
  if (el.dataset.i === name && el.firstChild) return;
  el.dataset.i = name;
  el.setAttribute('aria-hidden','true');
  const solid = ['play','pause','prev','next'].includes(name);
  el.innerHTML = '<svg viewBox="0 0 24 24" fill="' + (solid ? 'currentColor' : 'none')
    + '" stroke="' + (solid ? 'none' : 'currentColor')
    + '" stroke-width="1.85" stroke-linecap="round" stroke-linejoin="round"><path d="' + paths[name] + '"/></svg>';
}

export function qr(canvas, text) {
  const code = qrcode(0,'M');
  code.addData(text);
  code.make();
  const count = code.getModuleCount();
  const size = 10;
  canvas.width = canvas.height = size * (count + 8);
  const c = canvas.getContext('2d');
  c.fillStyle = 'white';
  c.fillRect(0,0,canvas.width,canvas.height);
  c.fillStyle = '#111318';
  for (let r = 0; r < count; r++)
    for (let i = 0; i < count; i++)
      if (code.isDark(r,i)) c.fillRect((i+4)*size,(r+4)*size,size,size);
}

// Parametric album art. Each song gets one of five palettes and a distinct etched shoreline.
export function cover(canvas, id) {
  let seed = 0;
  for (let i = 0; i < id.length; i++) seed = (Math.imul(seed,31) + id.charCodeAt(i)) >>> 0;
  if (id === 'demo') seed = 0;
  const [top, bottom, sun, mid, ink, lines] = [
    ['#ac414b','#ff9461','#fff0bd','#b43a3e','#251c32','#ff9970'],
    ['#3d407b','#a4bafd','#f8dca6','#795f9b','#181d3d','#b4bef8'],
    ['#206263','#93c5b2','#ffe5a8','#36757a','#0f2337','#8befe2'],
    ['#953763','#ed96b0','#ffdbbf','#af4b7b','#311b43','#ed93ca'],
    ['#9c663e','#f4cf86','#fff9ed','#c7704c','#282235','#ffbe76']
  ][seed % 5];
  canvas.closest('.player')?.style.setProperty('--glow',top);
  const c = canvas.getContext('2d');
  const bg = c.createLinearGradient(0,0,0,710);
  bg.addColorStop(0,top); bg.addColorStop(.5,bottom); bg.addColorStop(1,mid);
  c.fillStyle = bg; c.fillRect(0,0,720,720);
  const sunX = 421 - (seed % 160), sunY = 306;
  const glow = c.createRadialGradient(sunX,sunY,102,sunX,sunY,430);
  glow.addColorStop(0,sun+'64'); glow.addColorStop(1,bottom+'00');
  c.fillStyle=glow; c.fillRect(0,0,720,720);
  c.fillStyle=sun;
  c.beginPath(); c.arc(sunX,sunY,133,0,2*Math.PI); c.fill();
  const phase = (seed % 32) / 9;
  for (let row=0; row<99; row++) {
    const u = row / 99;
    const yAt = x => 341 + row*5.1 + Math.sin(x*.008 + u*5.3 + phase)*64
      + Math.sin(x*.016 - u*6.2 - 1.7)*22 + 24*Math.sin(x*.003 - u*4);
    c.beginPath(); c.moveTo(-2,740);
    for (let x=-2; x<=724; x+=3) c.lineTo(x,yAt(x));
    c.lineTo(724,740); c.closePath();
    c.fillStyle = row < 6 ? mid : ink;
    c.globalAlpha = row < 6 ? .24 : row < 26 ? .19 : .9;
    c.fill();
    c.globalAlpha = (row < 8 ? .21 : .72) * (1-u*.72);
    c.strokeStyle = lines; c.lineWidth = 1.65; c.stroke();
  }
  c.globalAlpha=1;
  const pixels = c.getImageData(0,0,720,720);
  for (let i=0; i<pixels.data.length; i+=4) {
    seed = (Math.imul(1664525,seed)+1013904223)>>>0;
    const grain = (seed/4294967296-.5)*17;
    for (let j=0; j<3; j++) pixels.data[i+j] += grain;
  }
  c.putImageData(pixels,0,0);
}
