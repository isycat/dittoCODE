// The first test of a page starts everything it uses, and holds the page's one thread meanwhile: on a busy machine more than
// mocha's 2 s, and karma hears of it late.
config.client = Object.assign({}, config.client, { mocha: Object.assign({}, (config.client || {}).mocha, { timeout: 120000 }) });
config.pingTimeout = 120000;
config.browserDisconnectTimeout = 120000;
config.browserNoActivityTimeout = 300000;
