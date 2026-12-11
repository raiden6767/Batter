// one bundle, many stills: node tools/stills.mjs outdir t1 t2 ...   (seconds)
import {bundle} from '@remotion/bundler';
import {renderStill, selectComposition} from '@remotion/renderer';
import path from 'node:path'; import fs from 'node:fs';
const [out, ...ts] = process.argv.slice(2); fs.mkdirSync(out, {recursive: true});
const browserExecutable = '/opt/pw-browsers/chromium_headless_shell-1243/chrome-headless-shell-linux64/chrome-headless-shell';
const serveUrl = await bundle({entryPoint: path.resolve('src/index.ts')});
const comp = await selectComposition({serveUrl, id: 'Film', browserExecutable});
for (const t of ts) { await renderStill({composition: comp, serveUrl, output: `${out}/s_${t}.png`, frame: Math.round(parseFloat(t) * 30), browserExecutable, scale: 0.5, imageFormat: 'png'}); console.log('still', t); }
