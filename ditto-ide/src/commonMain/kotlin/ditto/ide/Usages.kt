package ditto.ide

import toolkit.files.FilePath

/**
 * The uses of [name] across a module, as a language's analysis finds them: each file's ranges in [byFile], those that
 * are its declaration's own name in [declared] (their starts), and [texts], the files' texts the ranges are in.
 */
class Usages(
    val name: String,
    val byFile: Map<FilePath, List<IntRange>>,
    val declared: Map<FilePath, Set<Int>> = emptyMap(),
    val texts: Map<FilePath, String> = emptyMap(),
)
