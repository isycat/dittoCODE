// The tests' files (src/commonTest/resources, which Kotlin lays beside the bundle), served to the page for testResource.
config.files.push({ pattern: require("path").join(__dirname, "kotlin", "*.{txt,dump}"), included: false, served: true, watched: false });
// As the other modules' (karma.config.d/busy-machine.js, which a module with its own misses): longer than mocha's 2 s on a busy machine.
config.client = Object.assign({}, config.client, { mocha: Object.assign({}, (config.client || {}).mocha, { timeout: 120000 }) });
config.pingTimeout = 120000;
config.browserDisconnectTimeout = 120000;
config.browserNoActivityTimeout = 300000;
