// Decode uncompressed WAV at its original sample rate. Some Web Audio ports reject
// otherwise valid PCM, and keeping identical frames helps align the start of the track.
export function pcmWave(context, buffer) {
  if (buffer.byteLength < 44) return null;
  const view = new DataView(buffer);
  const tag = i => String.fromCharCode(...new Uint8Array(buffer,i,4));
  if (tag(0)!=='RIFF' || tag(8)!=='WAVE') return null;
  const u16 = i=>view.getUint16(i,true), u32=i=>view.getUint32(i,true);
  let fmt, data, bytes;
  for (let i=12; i+8<=view.byteLength;) {
    const size=u32(i+4), end=i+8+size;
    if (end>view.byteLength) return null;
    const name=tag(i);
    if (name==='fmt ' && size>=16) {
      let type=u16(i+8);
      if (type===65534 && size>=40) type=u16(i+32);
      fmt={type,channels:u16(i+10),rate:u32(i+12),stride:u16(i+20),bits:u16(i+22)};
    } else if (name==='data' && size) { data=i+8; bytes=size; }
    if (data && fmt) break;
    i=end+(size%2);
  }
  if (!fmt || !data) return null;
  const {type,channels,rate,stride,bits}=fmt;
  if (channels<1 || channels>2 || rate<8000 || rate>96000 || stride!==channels*bits/8 || !stride) return null;
  const frames=Math.floor(bytes/stride);
  if (!frames || frames>rate*1800 || frames*channels>36000000) return null;
  let sample;
  if (type===1) {
    if (bits===8) sample=i=>(view.getUint8(i)-128)/128;
    if (bits===16) sample=i=>view.getInt16(i,true)/32768;
    if (bits===24) sample=i=>(u16(i)+view.getInt8(i+2)*65536)/8388608;
    if (bits===32) sample=i=>view.getInt32(i,true)/2147483648;
  } else if (type===3 && bits===32) sample=i=>{
    const x=view.getFloat32(i,true);
    return Number.isFinite(x) ? Math.max(-1,Math.min(x,1)) : 0;
  };
  if (!sample) return null;
  const result=context.createBuffer(channels,frames,rate);
  for (let ch=0;ch<channels;ch++) {
    const out=result.getChannelData(ch);
    for (let i=0,p=data+ch*bits/8;i<frames;i++,p+=stride) out[i]=sample(p);
  }
  return result;
}
