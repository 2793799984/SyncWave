import { createHash } from 'node:crypto';
import { existsSync, readFileSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { join, basename } from 'node:path';
import { spawnSync } from 'node:child_process';

const pins = {
  'com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar': 'b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0',
  'com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.jar': '67543f0736fc422ae927ed0e504b98bc5e269fda0d3500579337cb713da28412',
  'org/jetbrains/kotlin/kotlin-stdlib/1.9.25/kotlin-stdlib-1.9.25.jar': 'f9cdcdbff1f5de85380ae526977e683726c2aa42db1ed6e6e50ae89e496e95fd',
  'org/jetbrains/annotations/13.0/annotations-13.0.jar': 'ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478',
  'org/json/json/20250517/json-20250517.jar': '3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796'
};

const hash = p => createHash('sha256').update(readFileSync(p)).digest('hex');

export async function resolveJars(dir, android) {
  mkdirSync(dir, { recursive: true });
  const jars = [];
  for (const [path, digest] of Object.entries(pins)) {
    if (android && path.startsWith('org/json/')) continue;
    const dest = join(dir, basename(path));
    if (!existsSync(dest) || hash(dest) !== digest) {
      const url = 'https://repo.maven.apache.org/maven2/' + path;
      console.log('Checking', basename(path));
      const result = spawnSync(process.platform === 'win32' ? 'curl.exe' : 'curl',
        ['--fail', '--location', '--silent', '--show-error', '--retry', '2', '--max-time', '90', url, '-o', dest],
        { stdio: 'inherit' });
      if (result.status !== 0 || !existsSync(dest) || hash(dest) !== digest) {
        rmSync(dest, { force: true });
        throw new Error('Unable to verify Maven dependency ' + path);
      }
    }
    jars.push(dest);
  }
  return jars;
}
