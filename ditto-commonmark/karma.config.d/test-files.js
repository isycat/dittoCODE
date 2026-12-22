// The tests' files (src/commonTest/resources, which Kotlin lays beside the bundle), served to the page for testResource.
config.files.push({ pattern: require("path").join(__dirname, "kotlin", "*.{txt,dump}"), included: false, served: true, watched: false });
