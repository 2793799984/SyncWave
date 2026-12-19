import { build } from 'esbuild';
import { join } from 'node:path';
import { readFileSync, readdirSync, appendFileSync } from 'node:fs';

// Bundle locally for rooms without Internet access. Keep notices for the
// packages actually included after tree shaking in both distribution formats.
export async function buildDashboard(web, run) {
  const {metafile} = await build({
    entryPoints:['ui/dashboard.tsx'], outfile:join(web,'dashboard.mjs'),
    bundle:true, format:'esm', jsx:'automatic', minify:true, target:'es2020',
    define:{'process.env.NODE_ENV':'"production"'}, metafile:true
  });
  run(process.execPath,['node_modules/@tailwindcss/cli/dist/index.mjs','-i','ui/theme.css',
    '-o',join(web,'dashboard.css'),'--minify']);

  const packages = new Set(['tailwindcss']);
  for (const output of Object.values(metafile.outputs)) {
    for (const path of Object.keys(output.inputs)) {
      const name = path.match(/^node_modules\/((?:@[^/]+\/)?[^/]+)\//)?.[1];
      if (name) packages.add(name);
    }
  }
  const notices = new Map([[readFileSync('ui/LICENSE.md','utf8').trim(),['shadcn/ui']]]);
  notices.set(readFileSync('ui/geist-license.txt','utf8').trim(),['Geist']);
  notices.set(readFileSync('ui/noto-license.txt','utf8').trim(),['Noto Sans SC']);
  for (const name of [...packages].sort()) {
    const dir = join('node_modules',name);
    const file = readdirSync(dir).find(f => /^licen[cs]e(\.(txt|md))?$/i.test(f));
    if (!file) continue;
    const license = readFileSync(join(dir,file),'utf8').trim();
    if (!notices.has(license)) notices.set(license,[]);
    notices.get(license).push(name);
  }
  for (const [license,names] of notices) {
    appendFileSync(join(web,'dashboard.mjs'),'\n/* '+names.join(', ')+'\n'+license.replaceAll('*/','* /')+'\n*/\n');
  }
}
