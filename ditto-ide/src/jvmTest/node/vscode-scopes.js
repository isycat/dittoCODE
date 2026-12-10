// Reads a file with a TextMate grammar as VS Code does (vscode-textmate 9.4.1, vscode-oniguruma 2.0.1, from npm, beside this
// script): each token's line, start, end and scopes, as JSON. node vscode-scopes.js <file> <grammar> <scope name>
const fs = require('fs'), path = require('path');
const tm = require('vscode-textmate'), onig = require('vscode-oniguruma');
const [file, grammarPath, scopeName] = process.argv.slice(2);
(async () => {
  await onig.loadWASM(fs.readFileSync(path.join(process.env.NODE_MODULES || path.join(__dirname, 'node_modules'), 'vscode-oniguruma/release/onig.wasm')).buffer);
  const registry = new tm.Registry({
    onigLib: Promise.resolve({ createOnigScanner: s => new onig.OnigScanner(s), createOnigString: s => new onig.OnigString(s) }),
    loadGrammar: async s => s === scopeName ? tm.parseRawGrammar(fs.readFileSync(grammarPath, 'utf8'), grammarPath) : null,
  });
  const grammar = await registry.loadGrammar(scopeName);
  let state = tm.INITIAL;
  const tokens = [];
  fs.readFileSync(file, 'utf8').replace(/\r\n/g, '\n').split('\n').forEach((line, l) => {
    const r = grammar.tokenizeLine(line, state);
    for (const t of r.tokens) tokens.push([l, t.startIndex, Math.min(t.endIndex, line.length), t.scopes.join(' ')]);
    state = r.ruleStack;
  });
  process.stdout.write(JSON.stringify({ tokens }));
})();
