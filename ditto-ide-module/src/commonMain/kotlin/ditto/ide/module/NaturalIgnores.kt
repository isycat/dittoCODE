package ditto.ide.module

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ditto.ide.Disk
import ditto.ide.gradle.GRADLE_SETTINGS
import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * Shared preference for whether naturally ignored build and framework directories (Gradle `build`, Cargo `target`,
 * Node `node_modules`, Python `__pycache__`, CMake `cmake-build-*`, etc.) are shown in the file tree.
 * Hidden by default, persisted in shared preferences beside dotfiles and git-ignored files.
 */
class NaturalVisibility(private val kept: Preferences? = Preferences.shared()) {
    var shown: Boolean by mutableStateOf(kept?.read(KEY)?.trim() == "true")
        private set

    fun show(visible: Boolean) {
        shown = visible
        kept?.write(KEY, visible.toString())
    }

    companion object {
        val shared: NaturalVisibility by lazy { NaturalVisibility() }
        private const val KEY = "files-show-build-dirs"
    }
}

/**
 * Recognises directories naturally generated and ignored by Gradle and other build/framework toolchains for a
 * project rooted at [root]:
 * - Gradle: `build`, `out`, `.gradle`, `.kotlin`, `.cxx`
 * - Rust / Cargo: `target`
 * - Maven: `target`
 * - Node / JS / TS: `node_modules`, `dist`, `out`, `build`, `coverage`, `.next`, `.nuxt`, `.svelte-kit`, `.astro`, `.turbo`, `.parcel-cache`, `.vite`, `.cache`, `storybook-static`
 * - Python: `__pycache__`, `.venv`, `venv`, `.pytest_cache`, `.mypy_cache`, `.ruff_cache`, `.tox`, `.nox`, `.eggs`, `*.egg-info`, `build`, `dist`
 * - CMake / Meson / Bazel: `cmake-build-*`, `CMakeFiles`, `build`, `builddir`, `bazel-*`
 * - Zig / Swift / Elixir / .NET: `zig-out`, `zig-cache`, `.zig-cache`, `.build`, `_build`, `deps`, `bin`, `obj`
 *
 * Detection is framework-aware so ordinary directories of the same name (such as a Kotlin package `src/main/kotlin/.../build`
 * or a `target` directory outside a Cargo/Maven project) are never hidden.
 */
internal class NaturalIgnores(private val root: FilePath) {
    private data class DirMarkers(
        val gradleDir: Boolean,
        val cargoDir: Boolean,
        val mavenDir: Boolean,
        val nodeDir: Boolean,
        val pythonDir: Boolean,
        val cmakeDir: Boolean,
        val mesonDir: Boolean,
        val bazelDir: Boolean,
        val zigDir: Boolean,
        val swiftDir: Boolean,
        val elixirDir: Boolean,
        val dotnetDir: Boolean,
        val hasSrcChild: Boolean,
    )

    private val markerCache = HashMap<FilePath, DirMarkers>()
    private val withinIgnoredCache = HashMap<FilePath, Boolean>()
    private val gradleRoot: Boolean by lazy { hasGradleAncestor(root) }
    private val nodeRoot: Boolean by lazy { hasAnyAncestor(root, NODE_MARKERS) }
    private val pythonRoot: Boolean by lazy { hasAnyAncestor(root, PYTHON_MARKERS) }

    /**
     * Whether [dir] is itself (or inside) a naturally ignored directory below [root].
     * Used so expanding a build directory when build directories are toggled visible still lists its children even if
     * the build directory is also matched by `.gitignore`.
     */
    fun isWithinIgnored(dir: FilePath): Boolean = withinIgnoredCache.getOrPut(dir) {
        var current: FilePath? = dir
        while (current != null && current != root && current.startsWith(root)) {
            val parent = current.parent ?: break
            if (isIgnored(parent, current.name, directory = true)) return@getOrPut true
            current = parent
        }
        false
    }

    fun isIgnored(within: FilePath, name: String, directory: Boolean): Boolean {
        if (!directory) return false
        if (name in UNIVERSAL_CACHE_DIRS || name.endsWith(".egg-info")) return true
        if (name == ".$productId") return true

        val markers = markersOf(within)
        val inGradle = markers.gradleDir || gradleRoot || hasGradleAncestor(within)
        val underSrc = isUnderSrc(within)

        // Gradle: root/subproject build, out, .gradle, .kotlin, .cxx (never a package inside src/).
        if (inGradle && !underSrc && (markers.gradleDir || markers.hasSrcChild)) {
            if (name in GRADLE_DIRS) return true
        }
        // Rust / Cargo and Maven: target/ beside Cargo.toml or pom.xml.
        if ((markers.cargoDir || markers.mavenDir) && name == "target") return true
        // Node / JS / TS: node_modules anywhere in a JS/TS workspace, plus framework build outputs beside package.json/tsconfig.json.
        val inNode = markers.nodeDir || nodeRoot || hasAnyAncestor(within, NODE_MARKERS)
        if (inNode && name == "node_modules") return true
        if (markers.nodeDir && name in NODE_BUILD_DIRS) return true
        // Python: virtualenv and build/dist outputs in a Python project, or any dir containing pyvenv.cfg.
        val inPython = markers.pythonDir || pythonRoot || hasAnyAncestor(within, PYTHON_MARKERS)
        if (inPython && (name in PYTHON_DIRS || (markers.pythonDir && name in PYTHON_BUILD_DIRS))) return true
        if (name in VENV_NAMES && Disk.exists(within.resolve(name).resolve("pyvenv.cfg"))) return true
        // CMake / Meson / Bazel
        if (markers.cmakeDir && (name == "build" || name == "CMakeFiles" || name.startsWith("cmake-build-"))) return true
        if (markers.mesonDir && (name == "build" || name == "builddir")) return true
        if (markers.bazelDir && name.startsWith("bazel-")) return true
        // Zig, Swift, Elixir, .NET
        if (markers.zigDir && name in ZIG_DIRS) return true
        if (markers.swiftDir && name == ".build") return true
        if (markers.elixirDir && (name == "_build" || name == "deps")) return true
        if (markers.dotnetDir && (name == "bin" || name == "obj")) return true

        return false
    }

    private fun markersOf(dir: FilePath): DirMarkers = markerCache.getOrPut(dir) {
        val entries = Disk.list(dir).map { it.name }.toSet()
        DirMarkers(
            gradleDir = entries.any { it in GRADLE_MARKERS },
            cargoDir = "Cargo.toml" in entries,
            mavenDir = "pom.xml" in entries,
            nodeDir = entries.any { it in NODE_PROJECT_MARKERS },
            pythonDir = entries.any { it in PYTHON_PROJECT_MARKERS },
            cmakeDir = "CMakeLists.txt" in entries || "CMakePresets.json" in entries,
            mesonDir = "meson.build" in entries,
            bazelDir = "WORKSPACE" in entries || "WORKSPACE.bazel" in entries || "MODULE.bazel" in entries,
            zigDir = "build.zig" in entries,
            swiftDir = "Package.swift" in entries,
            elixirDir = "mix.exs" in entries,
            dotnetDir = entries.any { it.endsWith(".csproj") || it.endsWith(".fsproj") || it.endsWith(".vbproj") || it.endsWith(".sln") },
            hasSrcChild = "src" in entries && Disk.isDirectory(dir.resolve("src")),
        )
    }

    private fun isUnderSrc(dir: FilePath): Boolean {
        var current: FilePath? = dir
        while (current != null && current != root && current.startsWith(root)) {
            if (current.name == "src") return true
            current = current.parent
        }
        return false
    }

    private fun hasGradleAncestor(from: FilePath): Boolean {
        var current: FilePath? = from
        while (current != null) {
            if (GRADLE_SETTINGS.any { Disk.exists(current.resolve(it)) } ||
                GRADLE_BUILD_SCRIPTS.any { Disk.exists(current.resolve(it)) }
            ) return true
            if (current == root) break
            val next = current.parent
            if (next == null || !next.startsWith(root)) break
            current = next
        }
        return false
    }

    private fun hasAnyAncestor(from: FilePath, names: Set<String>): Boolean {
        var current: FilePath? = from
        while (current != null) {
            if (names.any { Disk.exists(current.resolve(it)) }) return true
            if (current == root) break
            val next = current.parent
            if (next == null || !next.startsWith(root)) break
            current = next
        }
        return false
    }

    private companion object {
        val GRADLE_BUILD_SCRIPTS = setOf("build.gradle.kts", "build.gradle")
        val GRADLE_MARKERS = GRADLE_SETTINGS.toSet() + GRADLE_BUILD_SCRIPTS
        val GRADLE_DIRS = setOf("build", "out", ".gradle", ".kotlin", ".cxx")

        val NODE_PROJECT_MARKERS = setOf("package.json", "tsconfig.json", "deno.json", "deno.jsonc")
        val NODE_MARKERS = NODE_PROJECT_MARKERS + setOf("pnpm-workspace.yaml", "yarn.lock", "bun.lock", "bun.lockb")
        val NODE_BUILD_DIRS = setOf(
            "dist", "out", "build", "coverage", ".next", ".nuxt", ".svelte-kit",
            ".astro", ".turbo", ".parcel-cache", ".vite", ".cache", "storybook-static",
        )

        val PYTHON_PROJECT_MARKERS = setOf("pyproject.toml", "setup.py", "setup.cfg")
        val PYTHON_MARKERS = PYTHON_PROJECT_MARKERS + setOf("requirements.txt", "Pipfile", "poetry.lock", "uv.lock")
        val PYTHON_DIRS = setOf("__pycache__", ".venv", "venv", ".eggs", ".pytest_cache", ".mypy_cache", ".ruff_cache", ".tox", ".nox")
        val PYTHON_BUILD_DIRS = setOf("build", "dist")
        val VENV_NAMES = setOf(".venv", "venv", "env")

        val ZIG_DIRS = setOf("zig-out", "zig-cache", ".zig-cache")

        val UNIVERSAL_CACHE_DIRS = setOf(
            "__pycache__", ".pytest_cache", ".mypy_cache", ".ruff_cache", ".tox", ".nox",
            ".gradle", ".kotlin", ".cxx", ".next", ".nuxt", ".svelte-kit", ".astro",
            ".turbo", ".parcel-cache", ".vite", ".zig-cache",
        )
    }
}
