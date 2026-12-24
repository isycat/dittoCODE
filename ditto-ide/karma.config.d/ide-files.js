// The files dittoCODE ships, served to the page as a site serves them (bundledForTests), and time for the tests that check
// thousands of random edits, which mocha's 2 s are not.
const files = require("path").resolve(__dirname, "../../../../ditto-ide/src/jvmMain/resources/ditto/ide");
config.files.push({ pattern: files + "/**/*", included: false, served: true, watched: false });
config.proxies = Object.assign({}, config.proxies, { "/ditto/ide/": "/absolute" + files + "/" });
// The ditto parts' fonts, unpacked from their library (partFonts), which a page has among those files.
const fonts = require("path").resolve(__dirname, "../../../../ditto-ide/build/part-fonts/ditto-fonts");
config.files.push({ pattern: fonts + "/*", included: false, served: true, watched: false });
config.proxies["/ditto/ide/ditto-fonts/"] = "/absolute" + fonts + "/";
config.client = Object.assign({}, config.client, { mocha: Object.assign({}, (config.client || {}).mocha, { timeout: 120000 }) });
// A test holds the page's one thread while it runs, so on a busy machine it answers karma late.
config.pingTimeout = 120000;
config.browserDisconnectTimeout = 120000;
config.browserNoActivityTimeout = 300000;
