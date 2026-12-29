package ditto.ide

/**
 * Has the files dittoCODE ships at [paths] (under `ditto/ide/`) there to be read: in a browser fetched from the test
 * page's server (karma.config.d/ide-files.js), as a page fetches them before it shows an editor; elsewhere they are.
 */
expect fun bundledForTests(vararg paths: String)
