import {createHash,sign,verify} from 'node:crypto';
import {readFileSync,writeFileSync} from 'node:fs';
const read = p=>readFileSync(p);
const {version}=JSON.parse(read('package.json'));
const payload={version};
for (const file of ['SyncWave-Android.apk','SyncWave-Windows-x64.zip']) {
  const bytes=read('build/'+file);
  payload[file]={size:bytes.length,sha256:createHash('sha256').update(bytes).digest('hex')};
}
const raw=Buffer.from(JSON.stringify(payload));
const signature=sign('sha256',raw,read(process.env.SW_UPDATE_KEY || '.local/update-signing.pem'));
if (!verify('sha256',raw,read('scripts/update-public.pem'),signature)) throw Error('Wrong update signing key');
writeFileSync('build/syncwave-update.json', JSON.stringify({payload:raw.toString('base64'),signature:signature.toString('base64')}));
console.log('Signed release v'+version+' · upload build/syncwave-update.json and both packages together.');
