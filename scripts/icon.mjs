import { deflateSync } from 'node:zlib';
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';

// Standalone Windows/Android copies of the vector app icon; no build-time graphics packages.
function block(type, data) {
  const body = Buffer.concat([Buffer.from(type),data]);
  let crc = -1;
  for (const byte of body) {
    crc ^= byte;
    for (let i=0;i<8;i++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
  }
  const out = Buffer.alloc(12 + data.length);
  out.writeUInt32BE(data.length);
  body.copy(out,4);
  out.writeUInt32BE((~crc) >>> 0,out.length - 4);
  return out;
}

function png(n) {
  const header = Buffer.alloc(13);
  header.writeUInt32BE(n,0);
  header.writeUInt32BE(n,4);
  header[8] = 8;
  header[9] = 6;
  const rows = Buffer.alloc(n * (4*n+1));
  const bars = [[17,44,54],[32,31,66],[48,17,79],[64,28,63],[79,39,52]];
  for (let i = 0; i < n*n; i++) {
    const x = (i % n + .5)*96/n;
    const y = (Math.floor(i/n) + .5)*96/n;
    const radius = Math.hypot(Math.max(0, Math.abs(x-48)-23), Math.max(0, Math.abs(y-48)-23));
    const alpha = Math.max(0, Math.min(1, .5+(25-radius)*n/96));
    const dist = Math.min(...bars.map(([cx,y1,y2]) => Math.hypot(x-cx, Math.max(0,y1-y,y-y2))));
    const weight = Math.max(0, Math.min(1, .5+(4.25-dist)*n/96));
    const p = 4*i + Math.floor(i/n) + 1;
    for (let j=0;j<3;j++) rows[p+j] = [255,137,104][j]*(1-weight)+[33,27,33][j]*weight;
    rows[p+3] = alpha*255;
  }
  return Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),block('IHDR',header),
    block('IDAT',deflateSync(rows)),block('IEND',Buffer.alloc(0))]);
}
export function icons(dir) {
  const image = png(256);
  writeFileSync(join(dir,'icon.png'),image);
  const ico = Buffer.alloc(22);
  ico.writeUInt16LE(1,2); ico.writeUInt16LE(1,4);
  ico.writeUInt16LE(1,10); ico.writeUInt16LE(32,12);
  ico.writeUInt32LE(image.length,14); ico.writeUInt32LE(22,18);
  writeFileSync(join(dir,'icon.ico'),Buffer.concat([ico,image]));
}
