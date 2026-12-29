"""Writes ditto-ide-kotlin-web/libraries.txt: the Kotlin libraries dittoCODE's page has beside it (CODE-76).

    python scripts/page-libraries.py

LIBRARIES says which, each with how many of its latest minor versions, of each the last patch; what they use comes with them.
A line of the file is a library, `group:name:version`, the artifact its declarations for a page are in, its licence, and the
libraries it gives its users. The build fetches what the file lists (ditto-ide-kotlin-web's `libraries`). The notices their
projects have for their users go beside their licence, in src/licences/NOTICE.txt.
"""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import re
import urllib.error
import urllib.request

LIBRARIES = {
    "org.jetbrains.kotlin:kotlin-test": 4,
    "org.jetbrains.kotlinx:atomicfu": 4,
    "org.jetbrains.kotlinx:kotlinx-collections-immutable": 3,
    "org.jetbrains.kotlinx:kotlinx-coroutines-core": 4,
    "org.jetbrains.kotlinx:kotlinx-coroutines-test": 4,
    "org.jetbrains.kotlinx:kotlinx-datetime": 4,
    "org.jetbrains.kotlinx:kotlinx-io-core": 4,
    "org.jetbrains.kotlinx:kotlinx-serialization-cbor": 4,
    "org.jetbrains.kotlinx:kotlinx-serialization-core": 6,
    "org.jetbrains.kotlinx:kotlinx-serialization-json": 6,
    "org.jetbrains.kotlinx:kotlinx-serialization-protobuf": 4,
    "org.jetbrains.compose.animation:animation": 4,
    "org.jetbrains.compose.components:components-resources": 4,
    "org.jetbrains.compose.foundation:foundation": 4,
    "org.jetbrains.compose.material:material": 4,
    "org.jetbrains.compose.material:material-icons-core": 1,
    "org.jetbrains.compose.material3:material3": 4,
    "org.jetbrains.compose.runtime:runtime": 4,
    "org.jetbrains.compose.runtime:runtime-saveable": 4,
    "org.jetbrains.compose.ui:ui": 4,
    "com.squareup.okio:okio": 4,
    "io.insert-koin:koin-core": 3,
    "io.ktor:ktor-client-content-negotiation": 3,
    "io.ktor:ktor-client-core": 3,
    "io.ktor:ktor-serialization-kotlinx-json": 3,
}

CENTRAL = "https://maven-central.storage-download.googleapis.com/maven2/"
GOOGLE = "https://maven.google.com/"
# How a library's artifact for a page is named, after the library.
VARIANTS = ("-wasm-js", "-wasmJs")
# As their poms name them. Any other licence is looked at by a person first.
LICENCES = {
    "Apache-2.0": "Apache-2.0",
    "The Apache License, Version 2.0": "Apache-2.0",
    "The Apache Software License, Version 2.0": "Apache-2.0",
}
# Where the notice of the libraries whose names begin so is, on GitHub; None where their project has none.
NOTICES = {
    "androidx.": None,
    "com.squareup.okio:": None,
    "io.insert-koin:": None,
    "io.ktor:": None,
    "org.jetbrains.androidx.": None,
    "org.jetbrains.compose.": None,
    "org.jetbrains.kotlin:": "JetBrains/kotlin/master/license/NOTICE.txt",
    "org.jetbrains.kotlinx:atomicfu": "Kotlin/kotlinx-atomicfu/master/license/NOTICE.txt",
    "org.jetbrains.kotlinx:kotlinx-browser": None,
    "org.jetbrains.kotlinx:kotlinx-collections-immutable": None,
    "org.jetbrains.kotlinx:kotlinx-coroutines": "Kotlin/kotlinx.coroutines/master/license/NOTICE.txt",
    "org.jetbrains.kotlinx:kotlinx-datetime": None,
    "org.jetbrains.kotlinx:kotlinx-io": "Kotlin/kotlinx-io/master/NOTICE",
    "org.jetbrains.kotlinx:kotlinx-serialization": "Kotlin/kotlinx.serialization/master/license/NOTICE.txt",
    "org.jetbrains.skiko:": "JetBrains/skiko/master/NOTICE",
}
# Every page has the standard library of the analysis itself.
STANDARD = ("kotlin-stdlib", "kotlin-dom-api-compat")


def fetched(module, path, method="GET"):
    """The text of [path] of [module]'s artifact for a page, with the artifact's name; None where there is none."""
    group, name = module.split(":")
    for variant in VARIANTS:
        artifact = name + variant
        url = (GOOGLE if group.startswith("androidx") else CENTRAL) + group.replace(".", "/") + f"/{artifact}/" + path.format(artifact=artifact)
        try:
            with urllib.request.urlopen(urllib.request.Request(url, method=method), timeout=60) as answer:
                return artifact, answer.read().decode()
        except urllib.error.HTTPError as error:
            if error.code != 404:
                raise
    return None


def numbers(version):
    return tuple(int(part) for part in re.findall(r"\d+", version))


def latest(module, count):
    found = fetched(module, "maven-metadata.xml")
    if not found:
        raise SystemExit(f"{module} has no artifact for a page")
    by_minor = {}
    for version in re.findall(r"<version>([\d.]+)</version>", found[1]):
        minor = numbers(version)[:2]
        by_minor[minor] = max(by_minor.get(minor, version), version, key=numbers)
    return [f"{module}:{by_minor[minor]}" for minor in sorted(by_minor)[-count:]]


def read(library):
    """[library]'s line, and the libraries it uses; None where it has no artifact for a page."""
    module, version = library.rsplit(":", 1)
    found = fetched(module, version + "/{artifact}-" + version + ".pom")
    # An early one's is named otherwise there: a version beside it is taken.
    if not found or not fetched(module, version + "/{artifact}-" + version + ".klib", "HEAD"):
        return None
    artifact, pom = found
    licences = {LICENCES[name] for name in re.findall(r"<license>\s*<name>(.*?)</name>", pom)}
    if len(licences) != 1:
        raise SystemExit(f"{library} has the licences {licences}")
    uses = []
    for dependency in re.findall(r"<dependency>.*?</dependency>", pom.split("</dependencyManagement>")[-1], re.S):
        said = dict(re.findall(r"<(\w+)>([^<]*)</\1>", dependency))
        variant = next((variant for variant in VARIANTS if said["artifactId"].endswith(variant)), None)
        name = said["artifactId"].removesuffix(variant or "")
        if variant and name not in STANDARD and said.get("scope", "compile") == "compile":
            uses.append(f"{said['groupId']}:{name}:{said['version'].strip('[]')}")
    return " ".join([library, artifact, licences.pop(), *sorted(uses)]), uses


def notices(libraries):
    """The notices of the projects [libraries] are of, each after the names of the libraries it is for."""
    said = {}
    for module in sorted({library.rsplit(":", 1)[0] for library in libraries}):
        prefix = next((prefix for prefix in NOTICES if module.startswith(prefix)), None)
        if prefix is None:
            raise SystemExit(f"NOTICES doesn't say whether {module}'s project has a notice")
        if NOTICES[prefix]:
            said.setdefault(NOTICES[prefix], []).append(module)
    parts = []
    for place, modules in said.items():
        with urllib.request.urlopen("https://raw.githubusercontent.com/" + place, timeout=60) as answer:
            lines = answer.read().decode().strip("\r\n").splitlines()
        parts.append("\n".join([*modules, "", *(line.rstrip() for line in lines)]))
    return "\n\n\n".join(parts) + "\n"


def main():
    with ThreadPoolExecutor(16) as pool:
        waiting = {library for held in pool.map(lambda item: latest(*item), LIBRARIES.items()) for library in held}
        lines = {}
        while waiting:
            asked = sorted(waiting)
            waiting = set()
            for library, found in zip(asked, pool.map(read, asked)):
                lines[library] = found and found[0]
                waiting.update(found[1] if found else ())
            waiting -= lines.keys()
    held = sorted(line for line in lines.values() if line)
    module = Path(__file__).parent.parent / "ditto-ide-kotlin-web"
    (module / "src/licences/NOTICE.txt").write_text(notices(line.split(" ")[0] for line in held), encoding="utf-8", newline="\n")
    (module / "libraries.txt").write_text("\n".join(held) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(held)} libraries; without an artifact for a page: {', '.join(sorted(key for key, line in lines.items() if not line)) or 'none'}")


if __name__ == "__main__":
    main()
