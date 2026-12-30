// The packaging tool's jars in one directory, for the trial to sign with.
allprojects {
    if (path == ":ditto-ide-app") afterEvaluate {
        tasks.register<Sync>("trialTool") { from(configurations["packagingTool"]); into(rootProject.file("build/trial/tool")) }
    }
}
