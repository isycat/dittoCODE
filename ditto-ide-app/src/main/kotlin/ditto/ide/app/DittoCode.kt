package ditto.ide.app

/** dittoCODE on its own: `ditto-ide [directory or file]` (runIde). A distribution with languages of its own calls runIde with its product. */
fun main(args: Array<String>) = runIde(args, DittoCode.product())
