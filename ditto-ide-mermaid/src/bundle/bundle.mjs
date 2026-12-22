/*
 * Writes the Mermaid dittoCODE ships (../jvmMain/resources/ditto/ide/mermaid): mermaid.pack, its modules one after another
 * for ditto-ide-quickjs (each a line `<name> <bytes>`, then its source), so a diagram reads only the modules its type needs;
 * and NOTICES.txt, the licences of everything in it. Run it after raising Mermaid in package.json.
 */
import { build } from 'esbuild';
import fs from 'node:fs';
import path from 'node:path';

const here = import.meta.dirname;
const out = path.join(here, '../jvmMain/resources/ditto/ide/mermaid');

const { outputFiles, metafile } = await build({
  absWorkingDir: here,
  entryPoints: { mermaid: 'draw.mjs' },
  bundle: true,
  minify: true,
  splitting: true,
  format: 'esm',
  target: 'es2023',
  legalComments: 'none',
  chunkNames: '[hash]',
  outdir: 'out',
  write: false,
  metafile: true,
  plugins: [{
    // Diagrams as text are never asked for: their drawing is left out.
    name: 'no-text-diagrams',
    setup(build) {
      build.onResolve({ filter: /ascii\/generated\/loaders\.js$/ }, () => ({ path: 'ascii', namespace: 'none' }));
      build.onLoad({ filter: /.*/, namespace: 'none' }, () => ({ contents: 'export const ASCII_LOADERS = {};' }));
    },
  }],
});

const modules = outputFiles.map((file) => ({ name: path.basename(file.path), text: file.text.replaceAll(/(from|import|import\()(["'])\.\//g, '$1$2') }));
modules.sort((a, b) => (a.name < b.name ? -1 : 1));
fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(path.join(out, 'mermaid.pack'), modules.map(({ name, text }) => `${name} ${Buffer.byteLength(text)}\n${text}`).join(''));

// Every package something in the bundle came from, with its licence and the notices of what it copied.
const packages = new Set(Object.keys(metafile.inputs).map((input) => /^node_modules\/((?:@[^/]+\/)?[^/]+)\//.exec(input)?.[1]).filter(Boolean));
const licences = new Map();
const notices = [];
for (const name of [...packages].sort()) {
  const directory = path.join(here, 'node_modules', name);
  const { version, license } = JSON.parse(fs.readFileSync(path.join(directory, 'package.json'), 'utf8'));
  if (license !== 'MIT') throw new Error(`${name} is ${license}: read its licence before shipping it`);
  const text = fs.readFileSync(path.join(directory, 'LICENSE'), 'utf8').trim();
  licences.set(text, [...(licences.get(text) ?? []), `${name} ${version}`]);
  const notice = path.join(directory, 'THIRD_PARTY_NOTICES');
  if (fs.existsSync(notice)) notices.push(fs.readFileSync(notice, 'utf8').trim());
}
const own = [...licences].map(([text, names]) => `${names.join('\n')}\n\n${text}`);
fs.writeFileSync(path.join(out, 'NOTICES.txt'), `mermaid.pack holds these packages, from npm.\n\n${[...own, ...notices].join('\n\n\n')}\n`);
console.log(`${modules.length} modules, ${modules.reduce((sum, module) => sum + module.text.length, 0)} characters, ${packages.size} packages`);
