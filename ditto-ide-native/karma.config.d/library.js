// The library as a page has it (pageLibrary), served to the tests, and time for a busy machine.
const library = require("path").resolve(__dirname, "../../../../ditto-ide-native/build/page/ditto_ide.wasm");
config.files.push({ pattern: library, included: false, served: true, watched: false });
config.proxies = Object.assign({}, config.proxies, { "/ditto_ide.wasm": "/absolute" + library });
config.client = Object.assign({}, config.client, { mocha: Object.assign({}, (config.client || {}).mocha, { timeout: 60000 }) });
config.browserDisconnectTimeout = 120000;
config.browserNoActivityTimeout = 300000;
