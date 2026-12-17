// Integration test. Run on an isolated LAN or private VM: it enables short-lived SSDP discovery.
import http from 'node:http';
import dgram from 'node:dgram';
import {once} from 'node:events';
import {randomBytes} from 'node:crypto';
import assert from 'node:assert/strict';
import {launch,peer,wav,until} from './common.mjs';

const host=await launch(undefined,['--port=0']);
const clients=[];
const secret=randomBytes(15).toString('hex');
const music=wav(10);
const server=http.createServer((req,res)=>{
  if(req.url!=='/'+secret){res.writeHead(404);res.end();return;}
  res.writeHead(200,{'Content-Type':'audio/wav','Content-Length':music.length});
  res.end(music);
});
const ssdp=dgram.createSocket('udp4');
try{
  const owner=await peer(host.url,'host');
  clients.push(owner);
  assert(owner.info.urls.length>0,'An isolated private LAN IPv4 interface is required.');
  const url=new URL(owner.info.urls[0]+'#'+owner.info.key);
  server.listen(0,url.hostname);
  await once(server,'listening');
  owner.send('cast',{enabled:true});
  await owner.where(s=>s.cast,'DLNA activation');
  const description=await (await fetch(url.origin+'/upnp/device.xml')).text();
  assert.match(description,/MediaRenderer:1/);
  assert.match(description,/SyncWave/);
  const av='AVTransport', render='RenderingControl', conn='ConnectionManager';
  for (const service of [av,render,conn]) {
    const xml=await (await fetch(url.origin+'/upnp/'+service+'/service.xml')).text();
    assert.match(xml,/actionList/);
  }
  const st='urn:schemas-upnp-org:device:MediaRenderer:1';
  ssdp.bind(0,url.hostname);
  await once(ssdp,'listening');
  const replies=[];
  ssdp.on('message',msg=>replies.push(msg.toString()));
  const query='M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nST: '+st+'\r\nMX: 1\r\n\r\n';
  ssdp.send(query,1900,url.hostname);
  await until(()=>replies.some(m=>m.includes(url.origin+'/upnp/device.xml')),'SSDP response');
  const post=async(service,action,body='',expected=200)=>{
    const urn='urn:schemas-upnp-org:service:'+service+':1';
    const res=await fetch(url.origin+'/upnp/'+service+'/control',{
      method:'POST',headers:{SOAPAction:'"'+urn+'#'+action+'"','Content-Type':'text/xml; charset=utf-8'},
      body:'<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:'+action+' xmlns:u="'+urn+'"><InstanceID>0</InstanceID>'+body+'</u:'+action+'></s:Body></s:Envelope>'
    });
    assert.equal(res.status,expected,action);
    return res.text();
  };
  await post(av,'Play','',403);
  const controller=await peer(url,'phone');
  clients.push(controller);
  assert.match(await post(conn,'GetProtocolInfo'),/audio\/mpeg/);
  await post(av,'SetAVTransportURI','<CurrentURI>file:///private</CurrentURI>',500);
  const link='http://'+url.hostname+':'+server.address().port+'/'+secret;
  const metadata='&lt;item&gt;&lt;dc:title&gt;Room &amp;amp; sea&lt;/dc:title&gt;&lt;/item&gt;';
  await post(av,'SetAVTransportURI','<CurrentURI>'+link+'</CurrentURI><CurrentURIMetaData>'+metadata+'</CurrentURIMetaData>');
  await post(av,'Play','<Speed>1</Speed>');
  const s=await controller.where(s=>s.track.source==='DLNA 投放','received casting URI',9000);
  assert.equal(s.track.name,'Room & sea');
  const data=await (await controller.request('/api/track/'+s.track.id)).arrayBuffer();
  assert.deepEqual(Buffer.from(data),music);
  for(const p of clients) p.ready(s.track.id,10000);
  await owner.where(x=>x.mode==='playing','synchronous cast playback');
  assert.match(await post(av,'GetTransportInfo'),/PLAYING/);
  await post(render,'SetVolume','<DesiredVolume>47</DesiredVolume>');
  await owner.where(x=>x.level===47,'volume through UPnP');
  await post(av,'Seek','<Unit>REL_TIME</Unit><Target>00:00:05</Target>');
  await owner.where(x=>x.pos===5000,'DLNA seek');
  await post(av,'Pause');
  await controller.where(x=>x.mode==='paused','DLNA pause');
  await post(av,'Stop');
  owner.send('cast',{enabled:false});
  await owner.where(x=>!x.cast,'disabled');
  assert.equal((await fetch(url.origin+'/upnp/device.xml')).status,404);
  console.log('PASS isolated SSDP, paired-IP access, SOAP, cast transfer, play, pause, seek, volume and shutdown');
}finally{
  try { ssdp.close(); } catch {}
  server.closeAllConnections();
  server.close();
  for (const c of clients) c.close();
  await host.close();
}
