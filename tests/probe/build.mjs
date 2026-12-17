import {spawnSync} from 'node:child_process';
import {mkdirSync, readFileSync} from 'node:fs';
import {join, resolve} from 'node:path';

const sdk=process.env.ANDROID_HOME;
const tools=join(sdk,'build-tools','36.0.0');
const api=join(sdk,'platforms','android-36','android.jar');
const out=resolve('build/probe');
const apk=join(out,'probe.apk');
const run=(bin,...args)=>{
  const r=spawnSync(bin,args,{stdio:'inherit'});
  if (r.error || r.status) throw r.error || Error('Failed: '+bin);
};
mkdirSync(join(out,'classes'),{recursive:true});
mkdirSync(join(out,'dex'),{recursive:true});
run(join(tools,'aapt2'),'link','-o',apk,'-I',api,'--min-sdk-version','29','--target-sdk-version','36',
    '--manifest','tests/probe/AndroidManifest.xml');
run('javac','--release','11','-encoding','UTF-8','-cp',api,'-d',join(out,'classes'),'tests/probe/Tone.java');
run('jar','--create','--file',join(out,'probe.jar'),'-C',join(out,'classes'),'.');
run('java','-cp',join(tools,'lib','d8.jar'),'com.android.tools.r8.D8','--min-api','29','--lib',api,'--output',
    join(out,'dex'),join(out,'probe.jar'));
run('jar','--update','--file',apk,'-C',join(out,'dex'),'.');
run(join(tools,'zipalign'),'-f','4',apk,join(out,'aligned.apk'));
process.env.PROBE_PASSWORD=readFileSync('.local/keystore.pass','utf8').trim();
run('java','-jar',join(tools,'lib','apksigner.jar'),'sign','--ks','.local/android.p12','--ks-pass','env:PROBE_PASSWORD',
    '--out',join(out,'qa.apk'),join(out,'aligned.apk'));
console.log('Emulator-only test app built in build/probe/qa.apk');
