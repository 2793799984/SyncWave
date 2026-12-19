import { spawnSync } from 'node:child_process';
import { resolve, join, basename, delimiter, sep, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomBytes, createPublicKey } from 'node:crypto';
import {
  cpSync, copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync,
  realpathSync, rmSync, writeFileSync, statSync
} from 'node:fs';
import { resolveJars } from './deps.mjs';
import { buildDashboard } from './dashboard.mjs';
import { icons } from './icon.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
process.chdir(root);
const mode = process.argv[2] || 'core';
const isWin = process.platform === 'win32';
const isAndroid = mode === 'android';
const build = join(root,'build');
const {version} = JSON.parse(readFileSync('package.json','utf8'));
const jdk = process.env.JAVA_HOME;
const tool = name => jdk ? join(jdk,'bin',name + (isWin ? '.exe' : '')) : name;
const mkdir = p => { mkdirSync(p,{recursive:true}); return p; };
const reset = p => {
  if (!p.startsWith(build + sep) || realpathSync(build) !== build) throw new Error('Unsafe output path');
  if (existsSync(p)) {
    if (!realpathSync(p).startsWith(build + sep)) throw new Error('Refusing to follow a link');
    rmSync(p,{recursive:true,force:true,maxRetries:6,retryDelay:100});
  }
  return mkdir(p);
};
function run(exe,args,options={}) {
  const r = spawnSync(exe,args,{stdio:'inherit',...options});
  if (r.error) throw r.error;
  if (r.status !== 0) process.exit(r.status || 1);
}
const javaFiles = p => readdirSync(p,{recursive:true}).filter(f=>f.endsWith('.java')).map(f=>resolve(p,f));
const deps = await resolveJars(join(build,'deps'), isAndroid);
const stage = reset(join(build,isAndroid ? 'android-stage':'stage'));
const classes = mkdir(join(stage,'classes'));
if (!/^[1-9]\d{0,3}\.\d{1,2}\.\d{1,2}$/.test(version)) throw new Error('Use major.minor.patch with minor and patch below 100');
const versionCode = version.split('.').reduce((n,s)=>100*n+Number(s),0);
const pub = createPublicKey(readFileSync('scripts/update-public.pem')).export({type:'spki',format:'der'}).toString('base64');
const releaseInfo = join(stage,'ReleaseInfo.java');
writeFileSync(releaseInfo,`package syncwave;
final class ReleaseInfo {
    static final String VERSION = "${version}";
    static final String PUBLIC_KEY = "${pub}";
}`);
const web = join(stage,'web');
cpSync('web',web,{recursive:true});
await buildDashboard(web,run);
copyFileSync('node_modules/qrcode-generator/dist/qrcode.mjs',join(web,'qrcode.mjs'));
icons(stage);
copyFileSync(join(stage,'icon.png'),join(web,'icon.png'));
if (existsSync('THIRD_PARTY.md')) copyFileSync('THIRD_PARTY.md',join(stage,'THIRD_PARTY.md'));
const compile = (classpath, sources) => run(tool('javac'),[
  '--release','11','-encoding','UTF-8','-g:source,lines','-cp',classpath.join(delimiter),
  '-d',classes,releaseInfo,...javaFiles('core/src'),...sources
]);

if (isAndroid) {
  const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT;
  if (!sdk) throw new Error('Set ANDROID_HOME to the Android SDK directory.');
  const base = join(sdk,'build-tools',process.env.ANDROID_BUILD_TOOLS || '36.0.0');
  const androidJar = join(sdk,'platforms','android-36','android.jar');
  const sdkTool = name => join(base,name + (isWin ? '.exe' : ''));
  const dex = mkdir(join(stage,'dex'));
  const assets = mkdir(join(stage,'assets'));
  cpSync(web,join(assets,'web'),{recursive:true});
  if (existsSync('THIRD_PARTY.md')) copyFileSync('THIRD_PARTY.md',join(assets,'THIRD_PARTY.md'));
  cpSync('android/res',join(stage,'res'),{recursive:true});
  copyFileSync(join(stage,'icon.png'),join(mkdir(join(stage,'res','drawable-nodpi')),'launcher.png'));
  const compiled = join(stage,'resources.zip');
  const tmpApk = join(stage,'unaligned.apk');
  const aligned = join(stage,'aligned.apk');
  run(sdkTool('aapt2'),['compile','--dir',join(stage,'res'),'-o',compiled]);
  run(sdkTool('aapt2'),['link','-o',tmpApk,'-I',androidJar,'--manifest','android/AndroidManifest.xml',
    '--min-sdk-version','29','--target-sdk-version','36','--version-code',String(versionCode),'--version-name',version,
    '--java',mkdir(join(stage,'gen')),compiled]);
  compile([androidJar,...deps],[...javaFiles('android/src'),...javaFiles(join(stage,'gen'))]);
  const jar = join(stage,'classes.jar');
  run(tool('jar'),['--create','--file',jar,'-C',classes,'.']);
  run(tool('java'),['-Xmx2g','-cp',join(base,'lib','d8.jar'),'com.android.tools.r8.D8',
    '--release','--min-api','29','--lib',androidJar,'--output',dex,jar,...deps]);
  // aapt2 -A on Windows may emit backslashes in nested asset entries. A JAR always uses '/'.
  run(tool('jar'),['--update','--file',tmpApk,'-C',dex,'.','-C',stage,'assets']);
  run(sdkTool('zipalign'),['-f','-p','4',tmpApk,aligned]);
  const local = mkdir(join(root,'.local'));
  const store = process.env.SW_KEYSTORE || join(local,'android.p12');
  const name = process.env.SW_KEY_ALIAS || 'syncwave';
  const passFile = join(local,'keystore.pass');
  if (!process.env.SW_KEYSTORE && !existsSync(store)) {
    writeFileSync(passFile, randomBytes(32).toString('hex'), {mode:0o600});
    process.env.SW_KEY_PASSWORD = readFileSync(passFile,'utf8').trim();
    run(tool('keytool'),['-genkeypair','-keystore', store,'-alias',name,'-storetype','PKCS12',
      '-storepass:env','SW_KEY_PASSWORD','-keyalg','RSA','-keysize','3072','-validity','10000',
      '-dname','CN=SyncWave Local Build,O=SyncWave']);
  } else if (!process.env.SW_KEYSTORE) process.env.SW_KEY_PASSWORD = readFileSync(passFile,'utf8').trim();
  if (!process.env.SW_KEY_PASSWORD) throw new Error('Set SW_KEY_PASSWORD for the selected signer');
  const apk = join(build,'SyncWave-Android.apk');
  const signer = ['-jar',join(base,'lib','apksigner.jar')];
  run(tool('java'),[...signer,'sign','--ks',store,'--ks-key-alias',name,'--ks-pass','env:SW_KEY_PASSWORD',
    '--v4-signing-enabled','false','--out',apk,aligned]);
  run(tool('java'),[...signer,'verify','--verbose','--print-certs',apk]);
  console.log(apk,statSync(apk).size + ' bytes');
} else {
  const test = mode === 'test';
  compile(deps,[...javaFiles('desktop/src'),...(test ? javaFiles('tests/java') : [])]);
  const dist = reset(join(build, test ? 'test-jars':'jars'));
  const jar = join(dist,'syncwave.jar');
  const manifest = join(stage,'manifest.txt');
  writeFileSync(manifest,'Manifest-Version: 1.0\nMain-Class: syncwave.Windows\nClass-Path: '
    + deps.map(d=>basename(d)).join(' ') + '\n\n');
  for (const d of deps) copyFileSync(d,join(dist,basename(d)));
  run(tool('jar'),['--create','--file',jar,'--manifest',manifest,'-C',classes,'.','-C',stage,'web','-C','desktop','update.ps1']);
  if (test) {
    run(tool('java'),['-ea','-cp',join(dist,'*'),'syncwave.RoomTests']);
    run(process.execPath,['--test','tests/timing.test.mjs','tests/room.test.mjs']);
  } else if (mode === 'start') run(tool('java'),['-jar',jar,...process.argv.slice(3)]);
  else if (mode === 'windows') {
    if (!isWin) throw new Error('Run the Windows packaging command on Windows.');
    const dest = reset(join(build,'windows'));
    const androidInstaller = join(build,'SyncWave-Android.apk');
    if (existsSync(androidInstaller)) copyFileSync(androidInstaller,join(dist,'SyncWave-Android.apk'));
    run(tool('jpackage'),['--type','app-image','--name','SyncWave','--app-version',version,'--input',dist,
      '--main-jar',basename(jar),'--main-class','syncwave.Windows','--dest',dest,'--icon',join(stage,'icon.ico'),
      '--java-options','-Dfile.encoding=UTF-8','--add-modules','java.base,java.desktop,java.logging,java.naming,java.management,java.security.jgss,jdk.crypto.ec,jdk.crypto.mscapi,jdk.charsets']);
    for (const doc of ['README.md','THIRD_PARTY.md']) if (existsSync(doc)) copyFileSync(doc,join(dest,'SyncWave',doc));
    const zip = join(build,'SyncWave-Windows-x64.zip');
    run('tar.exe',['-a','-cf',zip,'-C',dest,'SyncWave']);
    console.log(zip);
  } else console.log('Built',jar);
}
