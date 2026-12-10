// The reference corpus for dittocode's YAML formatter (YamlFormatConformanceTest): each case formatted as Red Hat's
// VS Code YAML extension (redhat.vscode-yaml 2.0.0) formats it for Format Document with its default settings, through
// yaml-language-server 2.0.0's own format path (its settings defaults, its handler's options and its YAMLFormatter),
// which runs Prettier 3.9.9's YAML printer. Written to format.json.gz beside this script as
// { name: { input, cases: { "<indent>": output | null } } }: null where Prettier could not read the text, so the
// extension left it as it was.
//
// Cases: Prettier 3.9.9's own YAML format tests (tests/format/yaml/**), every .yaml/.yml file in the repository, and the
// edge cases below; each with the editor's indent 2 and 4 spaces (the editor's tab size; the extension passes no useTabs).
//
//   git clone --depth 1 --branch 3.9.9 https://github.com/prettier/prettier.git /tmp/prettier
//   npm install --prefix /tmp/yaml-format yaml-language-server@2.0.0 prettier@3.9.9 vscode-languageserver-textdocument@1.0.16
//   node dittocode-ide/src/jvmTest/resources/conformance/prettier-yaml/yaml-format.mjs /tmp/prettier /tmp/yaml-format/node_modules
import { readFileSync, readdirSync, statSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join, relative } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { gzipSync } from "node:zlib";

const [prettierRepo, modules] = process.argv.slice(2);
if (!prettierRepo || !modules) throw new Error("usage: node yaml-format.mjs <prettier checkout> <node_modules>");
const here = dirname(fileURLToPath(import.meta.url));
const repo = join(here, "../../../../../..");
const server = join(modules, "yaml-language-server");

// The versions the extension's release bundles.
const serverRequire = createRequire(join(server, "package.json"));
const versions = {
  "yaml-language-server": JSON.parse(readFileSync(join(server, "package.json"), "utf8")).version,
  prettier: JSON.parse(readFileSync(serverRequire.resolve("prettier/package.json"), "utf8")).version,
};
if (versions["yaml-language-server"] !== "2.0.0" || versions.prettier !== "3.9.9") throw new Error(`unexpected versions ${JSON.stringify(versions)}`);

const load = (path) => import(pathToFileURL(path).href);
const { YAMLFormatter } = await load(join(server, "out/src/languageservice/services/yamlFormatter.js"));
const { SettingsState } = await load(join(server, "out/src/yamlSettings.js"));
const { TextDocument } = await load(serverRequire.resolve("vscode-languageserver-textdocument"));
const prettier = dirname(serverRequire.resolve("prettier/package.json"));
const { format } = await load(join(prettier, "standalone.mjs"));
const yamlPlugin = await load(join(prettier, "plugins/yaml.mjs"));
const estreePlugin = await load(join(prettier, "plugins/estree.mjs"));

// redhat.vscode-yaml 2.0.0's package.json defaults for yaml.format.*, as VS Code hands them to the server.
const extensionDefaults = { enable: true, singleQuote: false, bracketSpacing: true, proseWrap: "preserve", printWidth: 80, trailingComma: true };

async function formatAsExtension(text, tabSize) {
  // LanguageHandlers.resolveFormatterSettings and formatterHandler.
  const formatterSettings = { ...new SettingsState().yamlFormatterSettings, ...extensionDefaults };
  const customFormatterSettings = { tabWidth: tabSize, ...formatterSettings };
  const document = TextDocument.create("file:///case.yaml", "yaml", 1, text);
  const edits = await new YAMLFormatter().format(document, customFormatterSettings);
  return TextDocument.applyEdits(document, edits);
}

// Whether Prettier reads the text, with the options YAMLFormatter.format gives it: it returns no edits either way.
async function prettierReads(text, tabSize) {
  try {
    await format(text, { parser: "yaml", plugins: [yamlPlugin, estreePlugin], tabWidth: tabSize, singleQuote: false, bracketSpacing: true, proseWrap: "preserve", printWidth: 80, trailingComma: "all" });
    return true;
  } catch {
    return false;
  }
}

function files(dir, test) {
  const out = [];
  for (const name of readdirSync(dir).sort()) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) {
      if (name === ".github" || (!name.startsWith(".") && name !== "node_modules" && name !== "build")) out.push(...files(path, test));
    } else if (test(name)) out.push(path);
  }
  return out;
}

const inputs = {};
const prettierTests = join(prettierRepo, "tests/format/yaml");
for (const path of files(prettierTests, (name) => /\.ya?ml$/.test(name))) inputs[`prettier/${relative(prettierTests, path)}`] = readFileSync(path, "utf8");
for (const path of files(repo, (name) => /\.ya?ml$/.test(name))) inputs[`repo/${relative(repo, path)}`] = readFileSync(path, "utf8");

const long = "a long plain scalar that runs well past the eighty column print width of the formatter";
const edge = {
  "comments-everywhere": `# head comment

# before the key
key: # after the key
  # before the value
  value # after the value
  # end of the value
seq: # after seq
  # before the first item
  - one # after one
  # between items
  - two
  # end of the sequence
map:
  a: 1 # trailing
    # more indented
  # less indented
flow: [a, # after a
  b] # after flow
? # explicit key comment
  key
: # value comment
  value
# end of the document
`,
  "anchors-aliases": `base: &base
  a: 1
  b: 2
derived:
  <<: *base
  c: 3
list: &list [1, 2, 3]
again: *list
&key k: &value v
*key : *value
? &a a
: &b b
seq:
  - &item item
  - *item
  - &map
    x: 1
  - *map
`,
  tags: `%TAG !e! tag:example.com,2000:app/
---
str: !!str 123
int: !!int "123"
local: !local value
named: !e!foo bar
verbatim: !<tag:yaml.org,2002:str> verbatim
set: !!set
  ? a
  ? b
omap: !!omap
  - a: 1
  - b: 2
map: !!map
  a: 1
seq: !!seq
  - a
tagged-anchor: !!str &anchor value
anchored-tag: &anchor2 !!str value
empty-tag: !!null
flow: !!map {a: 1}
`,
  "block-scalars": `literal: |
  text
  more
clip-literal: |
  text

strip-literal: |-
  text

keep-literal: |+
  text

folded: >
  folded text
  continues here

  new paragraph
strip-folded: >-
  text
keep-folded: >+
  text

indent-literal: |2
    indented more
  base
indent-strip: |2-
   one
indent-keep: |+2
   two

indent-strip-first: |-2
   three
folded-indent: >1
  two
 one
seq:
  - |
    in a sequence
  - >-
    folded in a sequence
  - |+
    kept

nested:
  deeper:
    literal: |
      deep
        deeper
    folded: >
      deep folded
          more indented
      back
empty-literal: |
empty-folded: >-
comment-header: | # comment
  text
last: |+
  kept at the end


`,
  "flow-collections": `short: [a, b, c]
empty-seq: []
empty-map: {}
at-width: [aaaaaaaaaa, bbbbbbbbbb, cccccccccc, dddddddddd, eeeeeeeeee, ffffffffff, g]
past-width: [aaaaaaaaaa, bbbbbbbbbb, cccccccccc, dddddddddd, eeeeeeeeee, ffffffffff, gggg]
map-past-width: {alpha: aaaaaaaaaa, beta: bbbbbbbbbb, gamma: cccccccccc, delta: dddddddddd, e: eee}
map-at-width: {alpha: aaaaaaaaaa, beta: bbbbbbbbbb, gamma: cccccccccc, delta: ddddd}
nested: [[a, b], {c: d, e: [f, g]}, [], {}]
nested-long: [[aaaaaaaaaaaa, bbbbbbbbbbbb, cccccccccccc], {dddddddddddd: eeeeeeeeeeee, ffffffffff: gggggggggg}]
trailing: [a, b, c,]
multi-line: [
  a,
  b,

  c
]
pairs: [a: 1, b: 2, ? c : 3]
keys: {[a, b]: c, {d: e}: f}
quoted: ["a", 'b', "c d"]
wide: [漢字漢字漢字漢字, 漢字漢字漢字漢字, 漢字漢字漢字漢字, 漢字漢字漢字漢字, 漢字漢字漢字漢字, 漢字]
emoji: [😀😀😀😀😀😀😀😀, 👍🏽👍🏽👍🏽👍🏽👍🏽👍🏽, 👨‍👩‍👧‍👦👨‍👩‍👧‍👦👨‍👩‍👧‍👦, ©️©️©️©️©️, ✂✂✂✂✂, 1️⃣2️⃣3️⃣4️⃣]
`,
  "multi-document": `---
a: 1
---
b: 2
...
---
c: 3
...
# after the end
---
d: 4
`,
  directives: `%YAML 1.2
%TAG ! tag:example.com,2000:
---
!foo value
...
%YAML 1.1
---
!!set {a, b}
`,
  "empty-values": `key:
other: ~
seq:
  -
  - ""
  - ''
map:
  ? explicit
  ?
  : value-only
flow: {a, b: , : c}
last:
`,
  "long-plain": `key: ${long} ${long}
${long}: value
seq:
  - ${long}
multi: this plain scalar
  spans several
  lines in the source
quoted: "${long} ${long}"
single: '${long}'
`,
  crlf: "a: 1\r\nb:\r\n  - x\r\n  - y\r\nc: |\r\n  text\r\n  more\r\n# comment\r\n",
  "no-final-newline": "a: 1\nb: [1, 2]",
  "no-final-newline-block": "a: |\n  text",
  "no-final-newline-keep": "a: |+\n  text",
  "only-comment": "# just a comment",
  empty: "",
  "whitespace-only": "  \n\n",
  bom: "\uFEFFa: 1\n",
  quotes: `a: 'single'
b: "double"
c: 'it''s'
d: "say \\"hi\\""
e: "both ' and \\""
f: 'both '' and "'
g: "escape \\n \\t \\u263A"
h: 'back\\slash'
i: "multi
  line
  quoted"
`,
  "prettier-ignore": `# prettier-ignore
key  :   [a,   b]
other  :   [a,   b]
`,
  indentation: `a:
    b:
        c: 1
    d:
    -   e
    -   f:   g
        h:   i
`,
  "invalid-unclosed-flow": "a: [1, 2\nb: 3\n",
  "invalid-indent": "a:\n  b: 1\n c: 2\n",
  "invalid-tab-indent": "a:\n\tb: 1\n",
  "invalid-duplicate-anchor-props": "a: &x &y 1\n",
  "invalid-alias-props": "a: &x *y\n",
  "invalid-tag-handle": "a: !e!foo bar\n",
  "invalid-set": "s: !!set\n  a: 1\n",
  "invalid-timestamp": "t: !!timestamp not-a-date\n",
  "invalid-double-quote-escape": 'a: "\\q"\n',
  "invalid-implicit-key": "a\nb: 1\n",
  "invalid-directive-without-start": "%YAML 1.2\na: 1\n",
  "keys-and-values": `? |
  block key
: value
? - seq key
: value
? {a: 1}
: value
[a, b]: c
"quoted key": 1
'single key': 2
*alias : x
`,
  "long-keys": `${long}: ${long}
"${long}": short
? ${long}
: ${long}
`,
  "mixed-nesting": `root:
  - name: one
    items:
      - a
      - b: [1, 2]
        c: {d: e}
  - name: two


    blank: lines
  -   - nested
      - seq
  - - compact
    - nested
`,
};
for (const [name, text] of Object.entries(edge)) inputs[`edge/${name}`] = text;

const out = {};
for (const [name, input] of Object.entries(inputs)) {
  const cases = {};
  for (const tabSize of [2, 4]) cases[String(tabSize)] = (await prettierReads(input, tabSize)) ? await formatAsExtension(input, tabSize) : null;
  out[name] = { input, cases };
}
writeFileSync(join(here, "format.json.gz"), gzipSync(JSON.stringify(out, null, 1)));
console.log(`${Object.keys(out).length} cases, ${JSON.stringify(versions)}`);
