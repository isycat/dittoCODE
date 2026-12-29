package ditto.ide.schema

import ditto.ide.yaml.isStackOverflow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import ditto.ide.Bundled
import ditto.ide.code.codePointsIn
import ditto.ide.code.hex
import ditto.ide.text

/** A JSON Schema dialect: the release whose keywords a schema is read by. */
enum class Dialect(val release: Int, val uri: String) {
    DRAFT4(4, "http://json-schema.org/draft-04/schema"),
    DRAFT6(6, "http://json-schema.org/draft-06/schema"),
    DRAFT7(7, "http://json-schema.org/draft-07/schema"),
    DRAFT2019(2019, "https://json-schema.org/draft/2019-09/schema"),
    DRAFT2020(2020, "https://json-schema.org/draft/2020-12/schema");

    companion object {
        /** The dialect a `$schema` names: its URI, with or without the empty fragment; null for any other. */
        fun of(uri: String): Dialect? = entries.firstOrNull { it.uri == uri.removeSuffix("#") }
    }
}

/** What an instance breaks of a schema: where in the instance ([path], keys and indexes), the keyword, and why. */
class SchemaError(val path: List<Any>, val keyword: String, val message: String) {
    override fun toString(): String = "/${path.joinToString("/")}: $message"
}

/**
 * JSON Schema (draft-04, -06, -07, 2019-09 and 2020-12, as each release reads its keywords), checked against the JSON
 * Schema Test Suite. Schemas are kept by their URIs, those a document names (`$id`, `id`) and its anchors; a schema
 * not kept yet is asked of [load] by its URI (without fragment). `format` is an annotation, as 2019-09 and 2020-12 say
 * by default and the earlier releases allow. Its methods are synchronized: one check at a time. A URI [load] gave
 * nothing for is not asked again; a registry made anew asks again.
 */
class SchemaRegistry(private val defaultDialect: Dialect = Dialect.DRAFT7, private val load: (SchemaUri) -> JsonElement? = { null }) {
    /** A schema resource: the element at a URI, the base its relative references resolve against, its dialect. */
    private class Resource(val schema: JsonElement, val base: SchemaUri, val dialect: Dialect, val root: JsonElement)

    /** Where a schema object stands: its base URI and dialect, set as its document was read. */
    private class Place(val base: SchemaUri, val dialect: Dialect, val resource: JsonElement)

    private val lock = SynchronizedObject()
    private val resources = HashMap<SchemaUri, Resource>()
    private val anchors = HashMap<SchemaUri, Resource>()
    private val dynamicAnchors = HashMap<SchemaUri, Resource>()
    private val places = identityMap<JsonElement, Place>()
    private val tried = HashSet<SchemaUri>()

    /** Resources whose meta-schema leaves out the validation vocabulary (2019-09 on): their validation keywords are not read. */
    private val withoutValidation = identitySet<JsonElement>()

    /** Whether the meta-schema at [uri] names its vocabularies and the validation vocabulary is not among them. */
    private fun leavesOutValidation(uri: String): Boolean {
        if (Dialect.of(uri) != null) return false
        val vocabularies = (runCatching { resource(SchemaUri(uri)) }.getOrNull()?.schema as? JsonObject)?.get("\$vocabulary") as? JsonObject ?: return false
        return vocabularies.keys.none { it.endsWith("/vocab/validation") }
    }

    /** The documents kept, by the URI each was added at. */
    private val documents = LinkedHashMap<SchemaUri, JsonElement>()

    /**
     * Keeps [schema] at [uri], with its embedded resources and anchors. A schema added again at a URI already kept
     * replaces it: every document is then read again, so nothing of the old one stays.
     */
    fun add(uri: SchemaUri, schema: JsonElement): JsonElement {
        return synchronized(lock) {
            val bare = uri.withoutFragment()
            val old = documents.put(bare, schema)
            if (old == null) read(bare, schema)
            else if (old !== schema) {
                resources.clear(); anchors.clear(); dynamicAnchors.clear(); places.clear(); withoutValidation.clear()
                for ((at, document) in documents.entries.toList()) read(at, document)
            }
            return schema
        }
    }

    private fun read(bare: SchemaUri, schema: JsonElement) {
        val dialect = (schema as? JsonObject)?.string("\$schema")?.let { metaDialect(it) } ?: defaultDialect
        if (dialect.release >= 2019) (schema as? JsonObject)?.string("\$schema")?.let { if (leavesOutValidation(it)) withoutValidation.add(schema) }
        index(schema, bare, dialect, schema, root = true)
        if (bare !in resources) resources[bare] = Resource(schema, bare, dialect, schema)
    }

    /** The dialect a `$schema` URI names: a release's, else that of the meta-schema it names (read in turn); null where none. */
    private fun metaDialect(uri: String, seen: MutableSet<String> = HashSet()): Dialect? {
        Dialect.of(uri)?.let { return it }
        if (!seen.add(uri)) return null
        val meta = runCatching { resource(SchemaUri(uri)) }.getOrNull() ?: return null
        val named = (meta.schema as? JsonObject)?.string("\$schema") ?: return meta.dialect
        return if (named.removeSuffix("#") == uri.removeSuffix("#")) meta.dialect else metaDialect(named, seen) ?: meta.dialect
    }

    private fun index(schema: JsonElement, inheritedBase: SchemaUri, inheritedDialect: Dialect, resource: JsonElement, root: Boolean) {
        if (schema !is JsonObject) {
            places[schema] = Place(inheritedBase, inheritedDialect, resource)
            return
        }
        var base = inheritedBase
        var dialect = inheritedDialect
        var res = resource
        // Up to draft-07 a `$ref` makes every keyword beside it ignored, `$id` too.
        val refIgnoresSiblings = inheritedDialect.release <= 7 && "\$ref" in schema
        if (!root && inheritedDialect.release >= 2019) schema.string("\$schema")?.let { named -> metaDialect(named)?.let { dialect = it } }
        val idKey = if (dialect == Dialect.DRAFT4) "id" else "\$id"
        val id = if (refIgnoresSiblings) null else schema.string(idKey)
        // An id that is no URI names nothing.
        val resolved = id?.let { resolve(base, it) }
        if (id != null && resolved != null) {
            if (id.startsWith("#") && dialect.release <= 7) {
                // A plain-name fragment as an id, an anchor (draft-04 to -07).
                anchors[resolved] = Resource(schema, base, dialect, res)
            } else if (!id.startsWith("#")) {
                base = resolved.withoutFragment()
                res = schema
                resources[base] = Resource(schema, base, dialect, schema)
                // An id with a plain-name fragment also names an anchor there (draft-06, -07).
                resolved.rawFragment?.takeIf { it.isNotEmpty() && dialect.release <= 7 }?.let { anchors[resolved] = Resource(schema, base, dialect, res) }
            }
        }
        if (dialect.release >= 2019) {
            schema.string("\$anchor")?.let { resolve(base, "#" + it) }?.let { anchors[it] = Resource(schema, base, dialect, res) }
            schema.string("\$dynamicAnchor")?.takeIf { dialect.release >= 2020 }?.let { resolve(base, "#" + it) }?.let { at ->
                anchors[at] = Resource(schema, base, dialect, res)
                dynamicAnchors[at] = Resource(schema, base, dialect, res)
            }
        }
        places[schema] = Place(base, dialect, res)
        if (refIgnoresSiblings) {
            // The `$ref` alone counts; its siblings are still walked as plain locations a pointer may reach.
            for ((key, value) in schema) if (key != "\$ref") walkLocation(value, base, dialect, res)
            return
        }
        for ((key, value) in schema) {
            when (key) {
                in SINGLE -> index(value, base, dialect, res, root = false)
                in ARRAYS -> if (value is JsonArray) value.forEach { index(it, base, dialect, res, root = false) } else index(value, base, dialect, res, root = false)
                in MAPS -> (value as? JsonObject)?.values?.forEach { index(it, base, dialect, res, root = false) }
                "dependencies" -> (value as? JsonObject)?.values?.forEach { if (it !is JsonArray) index(it, base, dialect, res, root = false) }
                else -> walkLocation(value, base, dialect, res)
            }
        }
    }

    /** Values under keywords that hold no schema: places a JSON pointer may still reach, given the base about them. */
    private fun walkLocation(value: JsonElement, base: SchemaUri, dialect: Dialect, res: JsonElement) {
        if (value in places) return
        places[value] = Place(base, dialect, res)
        when (value) {
            is JsonObject -> value.values.forEach { walkLocation(it, base, dialect, res) }
            is JsonArray -> value.forEach { walkLocation(it, base, dialect, res) }
            else -> {}
        }
    }

    private fun resource(uri: SchemaUri): Resource? {
        val bare = uri.withoutFragment()
        resources[bare]?.let { return it }
        if (bare in tried) return null
        val loaded = load(bare)
        tried += bare
        add(bare, loaded ?: return null)
        return resources[bare]
    }

    /** The schema [uri] names, with where it stands: a resource, its anchor or a JSON pointer into it. */
    private fun target(uri: SchemaUri): Pair<JsonElement, Place>? {
        val fragment = uri.rawFragment
        if (fragment != null && fragment.isNotEmpty() && !fragment.startsWith("/")) {
            val anchored = anchors[uri] ?: run { resource(uri); anchors[uri] } ?: return null
            return anchored.schema to placeOf(anchored.schema, anchored)
        }
        val res = resource(uri) ?: return null
        if (fragment.isNullOrEmpty()) return res.schema to placeOf(res.schema, res)
        var at: JsonElement = res.schema
        for (raw in fragment.removePrefix("/").split('/')) {
            val token = percentDecode(raw).replace("~1", "/").replace("~0", "~")
            at = when (at) {
                is JsonObject -> at[token] ?: return null
                is JsonArray -> token.toIntOrNull()?.let { at.getOrNull(it) } ?: return null
                else -> return null
            }
        }
        return at to placeOf(at, res)
    }

    private fun placeOf(schema: JsonElement, res: Resource): Place = places[schema] ?: Place(res.base, res.dialect, res.root)

    /** [instance] checked against the schema at [uri]: what it breaks, in the instance's order; empty where it is valid. */
    fun validate(instance: JsonElement, uri: SchemaUri): List<SchemaError> {
        return synchronized(lock) {
            val (schema, place) = target(uri) ?: throw IllegalArgumentException("no schema at $uri")
            return Check().check(schema, place, instance, emptyList(), listOf(place.resource)).errors
        }
    }

    /** The schema [uri] names; null where none is known. */
    fun schemaAt(uri: SchemaUri): JsonElement? = synchronized(lock) { target(uri)?.first }

    /**
     * The subschemas that hold for [path] in [instance] under the schema at [uri], each with the dialect it is read
     * by: for completion and hover, those of every branch (`allOf`, `anyOf`, `oneOf`, `then`/`else`) and reference.
     */
    fun schemasAt(uri: SchemaUri, instance: JsonElement?, path: List<Any>): List<JsonObject> {
        return synchronized(lock) {
            val (schema, place) = target(uri) ?: return emptyList()
            var at = listOf(schema to place)
            var value = instance
            for (step in path) {
                val next = ArrayList<Pair<JsonElement, Place>>()
                for ((s, p) in at.flatMap { expand(it.first, it.second, identitySet()) }) next += childSchemas(s, p, step)
                at = next
                value = when (value) {
                    is JsonObject -> value[step as? String ?: ""]
                    is JsonArray -> (step as? Int)?.let { value.getOrNull(it) }
                    else -> null
                }
            }
            return at.flatMap { expand(it.first, it.second, identitySet()) }.mapNotNull { it.first as? JsonObject }.let { found -> found.filter(identitySet<JsonObject>()::add) }
        }
    }

    /** [schema] with what it applies in place: its references and branches, each once. */
    private fun expand(schema: JsonElement, place: Place, seen: IdentitySet<JsonElement>): List<Pair<JsonElement, Place>> {
        if (!seen.add(schema)) return emptyList()
        val obj = schema as? JsonObject ?: return listOf(schema to place)
        val out = ArrayList<Pair<JsonElement, Place>>().apply { add(schema to place) }
        for (key in listOf("\$ref", "\$dynamicRef", "\$recursiveRef")) {
            obj.string(key)?.let { ref -> resolve(place.base, ref.ifEmpty { "#" })?.let { target(it) }?.let { (s, p) -> out += expand(s, p, seen) } }
        }
        if (place.dialect.release <= 7 && "\$ref" in obj) return out
        for (key in listOf("allOf", "anyOf", "oneOf")) (obj[key] as? JsonArray)?.forEach { out += expand(it, placeOf(it, place), seen) }
        for (key in listOf("then", "else")) obj[key]?.let { out += expand(it, placeOf(it, place), seen) }
        return out
    }

        private fun placeOf(schema: JsonElement, around: Place): Place = places[schema] ?: around

    private fun childSchemas(schema: JsonElement, place: Place, step: Any): List<Pair<JsonElement, Place>> {
        val obj = schema as? JsonObject ?: return emptyList()
        val out = ArrayList<Pair<JsonElement, Place>>()
        if (step is String) {
            (obj["properties"] as? JsonObject)?.get(step)?.let { out += it to placeOf(it, place) }
            (obj["patternProperties"] as? JsonObject)?.forEach { (pattern, s) -> if (Patterns.find(pattern, step) == Found.YES) out += s to placeOf(s, place) }
            if (out.isEmpty()) obj["additionalProperties"]?.let { out += it to placeOf(it, place) }
        } else if (step is Int) {
            val prefix = if (place.dialect.release >= 2020) obj["prefixItems"] as? JsonArray else obj["items"] as? JsonArray
            prefix?.getOrNull(step)?.let { out += it to placeOf(it, place) }
            if (out.isEmpty()) {
                val rest = if (place.dialect.release >= 2020) obj["items"] else obj["items"]?.takeIf { it !is JsonArray } ?: obj["additionalItems"]
                rest?.let { out += it to placeOf(it, place) }
            }
        }
        return out
    }

    /** One check: the keywords' results, with what they evaluated, for `unevaluatedProperties` and `unevaluatedItems`. */
    private inner class Check {
        inner class Result(val errors: List<SchemaError>, val properties: Set<String> = emptySet(), val items: Int = 0, val allItems: Boolean = false, val contained: Set<Int> = emptySet()) {
            val valid: Boolean get() = errors.isEmpty()
        }

        private val depth = IntArray(1)

        /** A schema checked at an instance location: met again while it is still being checked, a reference loop. */
        private inner class Visit(val schema: JsonElement, val path: List<Any>) {
            override fun equals(other: Any?) = other is Visit && other.schema === schema && other.path == path
            override fun hashCode() = identityHashOf(schema) * 31 + path.hashCode()
        }

        private val checking = HashSet<Visit>()

        /** A schema to check an instance by, at the instance's [path], within the resources of [scope]. */
        private inner class Step(val schema: JsonElement, val place: Place, val instance: JsonElement, val path: List<Any>, val scope: List<JsonElement>)

        // Schemas within schemas, each step kept on the heap and not on the stack: natively a value nested about 250 deep
        // took more than a thread's 8 MB (a debug build, 12-22), which ends the program.
        private val steps = DeepRecursiveFunction<Step, Result> { next -> checkStep(next.schema, next.place, next.instance, next.path, next.scope) }

        fun check(schema: JsonElement, place: Place, instance: JsonElement, path: List<Any>, scope: List<JsonElement>): Result =
            steps(Step(schema, place, instance, path, scope))

        private suspend fun DeepRecursiveScope<Step, Result>.checkStep(schema: JsonElement, place: Place, instance: JsonElement, path: List<Any>, scope: List<JsonElement>): Result {
            if (schema is JsonPrimitive && schema.booleanOrNull() != null) {
                // `true` evaluates nothing: only keywords give annotations.
                return if (schema.booleanOrNull() == true) Result(emptyList())
                else Result(listOf(SchemaError(path, "false", "No value is allowed here.")))
            }
            val obj = schema as? JsonObject ?: return Result(emptyList())
            val visit = Visit(obj, path)
            if (!checking.add(visit)) return Result(listOf(SchemaError(path, "\$ref", "The schema refers to itself without end.")))
            if (depth[0] > MAX_DEPTH) {
                checking -= visit
                return Result(listOf(SchemaError(path, "\$ref", "The value is nested too deeply to be checked.")))
            }
            depth[0]++
            try {
                // The dynamic scope: each resource entered, by a reference into it too.
                val at = places[obj] ?: place
                return checkObject(obj, at, instance, path, if (scope.lastOrNull() === at.resource) scope else scope + at.resource)
            } finally {
                checking -= visit
                depth[0]--
            }
        }

        private suspend fun DeepRecursiveScope<Step, Result>.checkObject(s: JsonObject, place: Place, instance: JsonElement, path: List<Any>, scope: List<JsonElement>): Result {
            val d = place.dialect.release
            val validates = place.resource !in withoutValidation
            val errors = ArrayList<SchemaError>()
            val properties = HashSet<String>()
            var items = 0
            var allItems = false
            val contained = HashSet<Int>()
            fun absorb(result: Result) {
                properties += result.properties
                items = maxOf(items, result.items)
                allItems = allItems || result.allItems
                contained += result.contained
            }
            fun take(result: Result) {
                errors += result.errors
                if (result.valid) absorb(result)
            }
            suspend fun DeepRecursiveScope<Step, Result>.sub(at: JsonElement, value: JsonElement, where: List<Any>): Result =
                callRecursive(Step(at, places[at] ?: place, value, where, scope))

            // References.
            s.string("\$ref")?.let { ref ->
                val resolved = resolve(place.base, ref.ifEmpty { "#" }) ?: return@let errors.add(unreadable(path, "\$ref", ref))
                val (target, targetPlace) = target(resolved) ?: return@let errors.add(SchemaError(path, "\$ref", "The schema $resolved cannot be found."))
                take(callRecursive(Step(target, targetPlace, instance, path, scope)))
                if (d <= 7) return Result(errors, properties, items, allItems, contained)
            }
            if (d == 2019) s.string("\$recursiveRef")?.let { ref ->
                val resolved = resolve(place.base, ref) ?: return@let errors.add(unreadable(path, "\$recursiveRef", ref))
                var (target, targetPlace) = target(resolved) ?: return@let errors.add(SchemaError(path, "\$recursiveRef", "The schema $resolved cannot be found."))
                if ((target as? JsonObject)?.get("\$recursiveAnchor")?.let { (it as? JsonPrimitive)?.booleanOrNull() } == true) {
                    // The outermost resource in the dynamic scope that is itself a recursive anchor.
                    scope.firstOrNull { (it as? JsonObject)?.get("\$recursiveAnchor")?.let { a -> (a as? JsonPrimitive)?.booleanOrNull() } == true }?.let { outer ->
                        target = outer
                        targetPlace = places[outer] ?: targetPlace
                    }
                }
                take(callRecursive(Step(target, targetPlace, instance, path, scope)))
            }
            if (d >= 2020) s.string("\$dynamicRef")?.let { ref ->
                val resolved = resolve(place.base, ref) ?: return@let errors.add(unreadable(path, "\$dynamicRef", ref))
                var (target, targetPlace) = target(resolved) ?: return@let errors.add(SchemaError(path, "\$dynamicRef", "The schema $resolved cannot be found."))
                val name = resolved.rawFragment
                // Landing on a dynamic anchor of that name: the outermost resource in the dynamic scope with one goes instead.
                if (name != null && (target as? JsonObject)?.string("\$dynamicAnchor") == name) {
                    for (res in scope) {
                        val found = dynamicAnchors[resolve(places[res]?.base ?: continue, "#$name") ?: continue] ?: continue
                        target = found.schema
                        targetPlace = placeOf(found.schema, found)
                        break
                    }
                }
                take(callRecursive(Step(target, targetPlace, instance, path, scope)))
            }

            // Any instance.
            if (validates) (s["type"])?.let { type ->
                val types = (type as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: listOfNotNull((type as? JsonPrimitive)?.content)
                if (types.none { isType(instance, it, d) }) errors += SchemaError(path, "type", "Incorrect type. Expected ${types.joinToString(" or ") { "\"$it\"" }}.")
            }
            if (validates) (s["enum"] as? JsonArray)?.let { values ->
                if (values.none { same(it, instance) }) errors += SchemaError(path, "enum", "Value is not accepted. Valid values: ${values.joinToString(", ") { it.toString() }}.")
            }
            if (validates && d >= 6) s["const"]?.let { value -> if (!same(value, instance)) errors += SchemaError(path, "const", "Value must be $value.") }
            (s["allOf"] as? JsonArray)?.forEach { take(sub(it, instance, path)) }
            (s["anyOf"] as? JsonArray)?.let { branches ->
                val results = branches.map { sub(it, instance, path) }
                val valid = results.filter { it.valid }
                if (valid.isEmpty()) errors += best(results, path, "anyOf", "Matches none of the allowed schemas.")
                valid.forEach(::absorb)
            }
            (s["oneOf"] as? JsonArray)?.let { branches ->
                val results = branches.map { sub(it, instance, path) }
                val valid = results.filter { it.valid }
                when {
                    valid.isEmpty() -> errors += best(results, path, "oneOf", "Matches none of the allowed schemas.")
                    valid.size > 1 -> errors += SchemaError(path, "oneOf", "Matches more than one of the schemas only one may match.")
                    else -> absorb(valid.single())
                }
            }
            s["not"]?.let { if (sub(it, instance, path).valid) errors += SchemaError(path, "not", "Matches a schema that is not allowed.") }
            if (d >= 7) s["if"]?.let { condition ->
                val tested = sub(condition, instance, path)
                if (tested.valid) {
                    absorb(tested)
                    s["then"]?.let { take(sub(it, instance, path)) }
                } else s["else"]?.let { take(sub(it, instance, path)) }
            }

            when (instance) {
                is JsonObject -> {
                    if (validates) (s["maxProperties"] as? JsonPrimitive)?.long()?.let { if (instance.size > it) errors += SchemaError(path, "maxProperties", "Object has more properties than the limit of $it.") }
                    if (validates) (s["minProperties"] as? JsonPrimitive)?.long()?.let { if (instance.size < it) errors += SchemaError(path, "minProperties", "Object has fewer properties than the required number of $it.") }
                    if (validates) (s["required"] as? JsonArray)?.forEach { key -> (key as? JsonPrimitive)?.content?.let { if (it !in instance) errors += SchemaError(path, "required", "Missing property \"$it\".") } }
                    val props = s["properties"] as? JsonObject
                    val patterns = s["patternProperties"] as? JsonObject
                    for ((key, value) in instance) {
                        var matched = false
                        props?.get(key)?.let { matched = true; properties += key; errors += sub(it, value, path + key).errors }
                        patterns?.forEach { (pattern, schema) ->
                            val found = Patterns.find(pattern, key)
                            if (found == Found.UNREADABLE || found == Found.ENDLESS) errors += patternError(path + key, "patternProperties", pattern, found)
                            if (found == Found.YES) { matched = true; properties += key; errors += sub(schema, value, path + key).errors }
                        }
                        if (!matched) s["additionalProperties"]?.let { extra ->
                            properties += key
                            if (extra is JsonPrimitive && extra.booleanOrNull() == false) errors += SchemaError(path + key, "additionalProperties", "Property $key is not allowed.")
                            else errors += sub(extra, value, path + key).errors
                        }
                    }
                    if (d >= 6) s["propertyNames"]?.let { names ->
                        for (key in instance.keys) sub(names, JsonPrimitive(key), path + key).errors.firstOrNull()?.let { errors += SchemaError(path + key, "propertyNames", "Property name $key is not allowed: ${it.message}") }
                    }
                    (s["dependencies"] as? JsonObject)?.takeIf { d <= 7 }?.forEach { (key, dependency) ->
                        if (key !in instance) return@forEach
                        if (dependency is JsonArray) dependency.forEach { needed -> (needed as? JsonPrimitive)?.content?.let { if (it !in instance) errors += SchemaError(path, "dependencies", "Object is missing property $it required by property $key.") } }
                        else take(sub(dependency, instance, path))
                    }
                    if (d >= 2019) {
                        if (validates) (s["dependentRequired"] as? JsonObject)?.forEach { (key, needed) ->
                            if (key in instance) (needed as? JsonArray)?.forEach { n -> (n as? JsonPrimitive)?.content?.let { if (it !in instance) errors += SchemaError(path, "dependentRequired", "Object is missing property $it required by property $key.") } }
                        }
                        (s["dependentSchemas"] as? JsonObject)?.forEach { (key, dependency) -> if (key in instance) take(sub(dependency, instance, path)) }
                        s["unevaluatedProperties"]?.let { rest ->
                            for ((key, value) in instance) {
                                if (key in properties) continue
                                val result = sub(rest, value, path + key)
                                if (result.valid) properties += key
                                else if (rest is JsonPrimitive && rest.booleanOrNull() == false) errors += SchemaError(path + key, "unevaluatedProperties", "Property $key is not allowed.")
                                else errors += result.errors
                            }
                        }
                    }
                }
                is JsonArray -> {
                    if (validates) (s["maxItems"] as? JsonPrimitive)?.long()?.let { if (instance.size > it) errors += SchemaError(path, "maxItems", "Array has too many items. Expected $it or fewer.") }
                    if (validates) (s["minItems"] as? JsonPrimitive)?.long()?.let { if (instance.size < it) errors += SchemaError(path, "minItems", "Array has too few items. Expected $it or more.") }
                    if (validates && (s["uniqueItems"] as? JsonPrimitive)?.booleanOrNull() == true) {
                        for (i in instance.indices) for (j in 0 until i) if (same(instance[i], instance[j])) {
                            errors += SchemaError(path + i, "uniqueItems", "Array has duplicate items.")
                        }
                    }
                    val prefix = if (d >= 2020) s["prefixItems"] as? JsonArray else s["items"] as? JsonArray
                    prefix?.let {
                        for (i in 0 until minOf(it.size, instance.size)) errors += sub(it[i], instance[i], path + i).errors
                        items = maxOf(items, minOf(it.size, instance.size))
                    }
                    val rest = if (d >= 2020) s["items"] else if (s["items"] is JsonArray) s["additionalItems"] else s["items"]
                    rest?.let { schema ->
                        val from = prefix?.size ?: 0
                        for (i in from until instance.size) {
                            if (schema is JsonPrimitive && schema.booleanOrNull() == false) errors += SchemaError(path + i, "items", "Array has too many items. Expected ${from} or fewer.")
                            else errors += sub(schema, instance[i], path + i).errors
                        }
                        if (from < instance.size || prefix == null) allItems = true
                    }
                    if (d >= 6) s["contains"]?.let { schema ->
                        val matching = instance.indices.filter { sub(schema, instance[it], path + it).valid }
                        val min = if (d >= 2019) (s["minContains"] as? JsonPrimitive)?.long() ?: 1 else 1
                        val max = if (d >= 2019) (s["maxContains"] as? JsonPrimitive)?.long() else null
                        if (matching.size < min) errors += SchemaError(path, "contains", if (min == 1L) "Array does not contain a required item." else "Array has fewer than $min of the required items.")
                        if (max != null && matching.size > max) errors += SchemaError(path, "maxContains", "Array has more than $max of the items it may contain.")
                        contained += matching
                    }
                    if (d >= 2019) s["unevaluatedItems"]?.let { schema ->
                        if (!allItems) for (i in items until instance.size) {
                            if (i in contained) continue
                            if (schema is JsonPrimitive && schema.booleanOrNull() == false) errors += SchemaError(path + i, "unevaluatedItems", "Item $i is not allowed.")
                            else errors += sub(schema, instance[i], path + i).errors
                        }
                        allItems = true
                    }
                }
                is JsonPrimitive -> if (instance.isString) {
                    val text = instance.content
                    val length = text.codePointsIn(0, text.length)
                    if (validates) (s["maxLength"] as? JsonPrimitive)?.long()?.let { if (length > it) errors += SchemaError(path, "maxLength", "String is longer than the maximum length of $it.") }
                    if (validates) (s["minLength"] as? JsonPrimitive)?.long()?.let { if (length < it) errors += SchemaError(path, "minLength", "String is shorter than the minimum length of $it.") }
                    if (validates) (s["pattern"] as? JsonPrimitive)?.content?.let {
                        when (val found = Patterns.find(it, text)) {
                            Found.YES, Found.UNKNOWN -> {}
                            Found.NO -> errors += SchemaError(path, "pattern", "String does not match the pattern of \"$it\".")
                            else -> errors += patternError(path, "pattern", it, found)
                        }
                    }
                } else if (validates) number(instance)?.let { n ->
                    fun bound(key: String) = (s[key] as? JsonPrimitive)?.let(::number)
                    val exclusiveMax = s["exclusiveMaximum"] as? JsonPrimitive
                    val exclusiveMin = s["exclusiveMinimum"] as? JsonPrimitive
                    bound("maximum")?.let { max ->
                        val exclusive = d == 4 && exclusiveMax?.booleanOrNull() == true
                        if (if (exclusive) n >= max else n > max) errors += SchemaError(path, "maximum", "Value is above the ${if (exclusive) "exclusive " else ""}maximum of ${max.toPlainString()}.")
                    }
                    bound("minimum")?.let { min ->
                        val exclusive = d == 4 && exclusiveMin?.booleanOrNull() == true
                        if (if (exclusive) n <= min else n < min) errors += SchemaError(path, "minimum", "Value is below the ${if (exclusive) "exclusive " else ""}minimum of ${min.toPlainString()}.")
                    }
                    if (d >= 6) {
                        exclusiveMax?.let(::number)?.let { if (n >= it) errors += SchemaError(path, "exclusiveMaximum", "Value is above the exclusive maximum of ${it.toPlainString()}.") }
                        exclusiveMin?.let(::number)?.let { if (n <= it) errors += SchemaError(path, "exclusiveMinimum", "Value is below the exclusive minimum of ${it.toPlainString()}.") }
                    }
                    bound("multipleOf")?.let { by -> if (by.signum() > 0 && !n.isMultipleOf(by)) errors += SchemaError(path, "multipleOf", "Value is not divisible by ${by.toPlainString()}.") }
                }
            }
            return Result(errors, properties, items, allItems, contained)
        }

        /** Why no branch matched: the errors of the branch that came nearest (fewest errors), under one that says so. */
        private fun best(results: List<Result>, path: List<Any>, keyword: String, message: String): List<SchemaError> {
            val nearest = results.minByOrNull { result -> result.errors.count { it.keyword == "type" && it.path == path } * 1000 + result.errors.size }
            val typeOnly = nearest?.errors?.all { it.keyword == "type" && it.path == path } ?: true
            return if (nearest == null || typeOnly) listOf(SchemaError(path, keyword, message)) else nearest.errors
        }
    }

    /**
     * [ref] resolved against [base], an opaque base (`urn:`) taking a fragment alone. Characters a URI may not hold
     * (spaces, `|`, `{`) are percent-encoded, as a browser does; null where it is still no URI (`http://[`).
     */
    private fun resolve(base: SchemaUri, ref: String): SchemaUri? = runCatching {
        val uri = SchemaUri(encoded(ref))
        if (uri.isAbsolute) return@runCatching uri
        if (base.isOpaque) return@runCatching if (ref.startsWith("#")) base.withFragment(uri.rawFragment) else uri
        base.resolve(uri)
    }.getOrNull()

    private fun patternError(path: List<Any>, keyword: String, pattern: String, found: Found) = SchemaError(path, keyword,
        if (found == Found.UNREADABLE) "The schema's pattern \"$pattern\" is no valid regular expression." else "The schema's pattern \"$pattern\" takes too many steps to match.")

    private fun unreadable(path: List<Any>, keyword: String, ref: String) = SchemaError(path, keyword, "The reference \"$ref\" is no URI.")

    companion object {
        /** Checks nested deeper than this (an instance this deep, or references taking no step into it) stop. */
        private const val MAX_DEPTH = 300

        private const val URI_CHARS = "-._~:/?#[]@!$&'()*+,;="

        /** [text] with each character a URI may not hold percent-encoded (UTF-8), and each `%` that starts no escape. */
        internal fun encoded(text: String): String {
            val out = StringBuilder(text.length)
            for ((i, c) in text.withIndex()) {
                val escape = c == '%' && i + 2 < text.length && text[i + 1].isHex() && text[i + 2].isHex()
                when {
                    c == '%' && !escape -> out.append("%25")
                    c == '%' || c in URI_CHARS || (c.isLetterOrDigit() && c.code <= 0x7f) || (c.code > 0x7f && !c.isISOControl() && !isSpaceChar(c)) -> out.append(c)
                    else -> c.toString().encodeToByteArray().forEach { out.append('%').append(hex(it.toInt() and 0xff, 2)) }
                }
            }
            return out.toString()
        }

        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        // Keywords whose value is a schema, an array of schemas (or a schema), and an object of schemas.
        private val SINGLE = setOf("additionalProperties", "additionalItems", "unevaluatedProperties", "unevaluatedItems", "not", "if", "then", "else", "contains", "propertyNames", "contentSchema")
        private val ARRAYS = setOf("allOf", "anyOf", "oneOf", "items", "prefixItems")
        private val MAPS = setOf("properties", "patternProperties", "definitions", "\$defs", "dependentSchemas")

        /** [text] read as JSON. */
        fun parse(text: String): JsonElement = Json.parseToJsonElement(text)

        /** The meta-schemas of the releases (and their vocabularies), carried: the schema at [uri], where it is one. */
        fun metaSchema(uri: SchemaUri): JsonElement? {
            val text = uri.toString().removeSuffix("#")
            val name = when {
                text.startsWith("http://json-schema.org/") -> text.removePrefix("http://json-schema.org/")
                text.startsWith("https://json-schema.org/") -> text.removePrefix("https://json-schema.org/")
                else -> return null
            }.replace('/', '_')
            return parse(Bundled.text("schema/meta/$name.json") ?: return null)
        }
    }
}

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonPrimitive.booleanOrNull(): Boolean? = if (isString) null else when (content) { "true" -> true; "false" -> false; else -> null }

private fun JsonPrimitive.long(): Long? = number(this)?.toLong()

/** A JSON number's exact value; null for anything else. */
internal fun number(value: JsonPrimitive): Decimal? = if (value.isString || value is JsonNull) null else Decimal.parseOrNull(value.content)

/** Whether [instance] is of JSON Schema's [type], as [release] reads it (draft-04: an integer has no fraction part written). */
private fun isType(instance: JsonElement, type: String, release: Int): Boolean = when (type) {
    "null" -> instance is JsonNull
    "object" -> instance is JsonObject
    "array" -> instance is JsonArray
    "string" -> instance is JsonPrimitive && instance.isString
    "boolean" -> instance is JsonPrimitive && instance.booleanOrNull() != null
    "number" -> instance is JsonPrimitive && number(instance) != null
    "integer" -> instance is JsonPrimitive && number(instance)?.let { n ->
        n.isWhole()
    } == true && (release != 4 || instance.content.none { it == '.' || it == 'e' || it == 'E' })
    else -> false
}

/** JSON equality: numbers by value, objects whatever their keys' order. */
internal fun same(a: JsonElement, b: JsonElement): Boolean = when {
    a is JsonObject && b is JsonObject -> a.size == b.size && a.all { (k, v) -> b[k]?.let { same(v, it) } == true }
    a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
    a is JsonNull || b is JsonNull -> a is JsonNull && b is JsonNull
    a is JsonPrimitive && b is JsonPrimitive -> {
        val (na, nb) = number(a) to number(b)
        when {
            a.isString || b.isString -> a.isString && b.isString && a.content == b.content
            na != null && nb != null -> na.compareTo(nb) == 0
            else -> a.content == b.content
        }
    }
    else -> false
}

/**
 * What a pattern made of a string: matched, not matched, or no answer: a pattern the engine cannot read, one that took too
 * many steps, or one naming a Unicode script where the platform knows none.
 */
internal enum class Found { YES, NO, UNREADABLE, ENDLESS, UNKNOWN }

/**
 * ECMA-262 patterns, as JSON Schema's are, translated to Java's regular expressions where the two differ, each
 * compiled once (the most recent [KEPT] kept). A match takes at most [STEPS] reads of the text per character: a
 * pattern that backtracks without end (`(a+)+$`) gives [Found.ENDLESS] rather than holding the thread.
 */
internal object Patterns {
    private const val KEPT = 512
    private const val STEPS = 10_000L

    // Least recently used last: a pattern read again moves to the end; past [KEPT] the first goes.
    private val compiled = LinkedHashMap<String, Result<Regex>>()
    private val lock = SynchronizedObject()

    private fun compiled(pattern: String): Result<Regex> = synchronized(lock) {
        compiled.remove(pattern)?.let { return it.also { kept -> compiled[pattern] = kept } }
        val made = runCatching { Regex(ecma(pattern)) }
        compiled[pattern] = made
        if (compiled.size > KEPT) compiled.remove(compiled.keys.first())
        made
    }

    /** Whether [pattern] matches somewhere in [text]. */
    fun find(pattern: String, text: String): Found {
        val regex = compiled(pattern).getOrElse { return if (it is ScriptsUnknown) Found.UNKNOWN else Found.UNREADABLE }
        return try {
            if (regex.containsMatchIn(Counted(text, STEPS * (text.length + 1)))) Found.YES else Found.NO
        } catch (_: TooManySteps) {
            Found.ENDLESS
        } catch (overflow: Throwable) {
            if (!isStackOverflow(overflow)) throw overflow
            // Java's engine recurses once per repetition of a group: a long text can outrun the stack.
            Found.ENDLESS
        }
    }

    private class TooManySteps : RuntimeException()

    /** A pattern naming a Unicode script, where the platform's engine has none ([readsScripts]). */
    private class ScriptsUnknown : IllegalArgumentException()

    /** Whether this platform's engine reads Unicode's scripts: Java's does, Kotlin's own (native, a browser) does not. */
    private val readsScripts = runCatching { Regex("\\p{sc=Latin}") }.isSuccess

    /** [text], counting the engine's reads of it. */
    private class Counted(private val text: String, private var left: Long) : CharSequence {
        override val length get() = text.length
        override fun get(index: Int): Char {
            if (--left < 0) throw TooManySteps()
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString() = text
    }

    /** ECMA-262's white space and line terminators, `\s`. */
    private const val SPACE = "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

    /** ECMA-262's General_Category values by their long names and aliases, as their short names (Java reads only those). */
    private val CATEGORIES = mapOf(
        "Letter" to "L", "Cased_Letter" to "LC", "Uppercase_Letter" to "Lu", "Lowercase_Letter" to "Ll", "Titlecase_Letter" to "Lt",
        "Modifier_Letter" to "Lm", "Other_Letter" to "Lo", "Mark" to "M", "Combining_Mark" to "M", "Nonspacing_Mark" to "Mn",
        "Spacing_Mark" to "Mc", "Enclosing_Mark" to "Me", "Number" to "N", "Decimal_Number" to "Nd", "digit" to "Nd",
        "Letter_Number" to "Nl", "Other_Number" to "No", "Punctuation" to "P", "punct" to "P", "Connector_Punctuation" to "Pc",
        "Dash_Punctuation" to "Pd", "Open_Punctuation" to "Ps", "Close_Punctuation" to "Pe", "Initial_Punctuation" to "Pi",
        "Final_Punctuation" to "Pf", "Other_Punctuation" to "Po", "Symbol" to "S", "Math_Symbol" to "Sm", "Currency_Symbol" to "Sc",
        "Modifier_Symbol" to "Sk", "Other_Symbol" to "So", "Separator" to "Z", "Space_Separator" to "Zs", "Line_Separator" to "Zl",
        "Paragraph_Separator" to "Zp", "Other" to "C", "Control" to "Cc", "cntrl" to "Cc", "Format" to "Cf", "Surrogate" to "Cs",
        "Private_Use" to "Co", "Unassigned" to "Cn",
    )
    private val SHORT = CATEGORIES.values.toSet()

    /** A `\p{...}` name of ECMA-262 as Java names it; null where Java has no such property. */
    private fun property(name: String): String? {
        val (key, value) = name.indexOf('=').let { if (it < 0) null to name else name.substring(0, it) to name.substring(it + 1) }
        return when (key) {
            null -> CATEGORIES[value] ?: value.takeIf { it in SHORT } ?: "Is$value"
            "General_Category", "gc" -> (CATEGORIES[value] ?: value.takeIf { it in SHORT })
            "Script", "sc" -> if (readsScripts) "sc=$value" else throw ScriptsUnknown()
            else -> null
        }
    }

    /** The character of code point [hex], `\u{...}`'s, as `\uXXXX` or beyond those as itself: every platform's engine reads both. */
    private fun character(hex: String): String {
        val cp = hex.toIntOrNull(16)?.takeIf { it in 0..0x10FFFF } ?: throw IllegalArgumentException("\\u{$hex}")
        if (cp <= 0xFFFF) return "\\u" + cp.toString(16).padStart(4, '0')
        return charArrayOf((0xD800 + ((cp - 0x10000) shr 10)).toChar(), (0xDC00 + ((cp - 0x10000) and 0x3FF)).toChar()).concatToString()
    }

    /**
     * [pattern] (ECMA-262, Unicode mode) as Java reads it: `\s` and `.` with ECMA-262's characters, `$` the end of the
     * text alone, `\p{...}` by long names, `\u{...}`, and `[` and `&&` inside a class taken as themselves.
     */
    internal fun ecma(pattern: String): String {
        val out = StringBuilder(pattern.length + 16)
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i++]
            when {
                c == '\\' && i < pattern.length -> {
                    val e = pattern[i++]
                    when (e) {
                        's' -> out.append(if (inClass) SPACE else "[$SPACE]")
                        'S' -> out.append("[^$SPACE]")
                        'b' -> out.append(if (inClass) "\\x08" else "\\b")
                        'p', 'P' -> {
                            val end = pattern.indexOf('}', i)
                            if (i >= pattern.length || pattern[i] != '{' || end < 0) throw IllegalArgumentException("\\$e without a name")
                            out.append('\\').append(e).append('{').append(property(pattern.substring(i + 1, end)) ?: throw IllegalArgumentException(pattern.substring(i + 1, end))).append('}')
                            i = end + 1
                        }
                        'u' -> if (i < pattern.length && pattern[i] == '{') {
                            val end = pattern.indexOf('}', i)
                            if (end < 0) throw IllegalArgumentException("\\u{ without its end")
                            out.append(character(pattern.substring(i + 1, end)))
                            i = end + 1
                        } else out.append("\\u")
                        else -> out.append('\\').append(e)
                    }
                }
                inClass && c == '[' -> out.append("\\[")
                inClass && c == '&' -> out.append("\\&")
                inClass && c == ']' -> { inClass = false; out.append(']') }
                c == '[' -> when {
                    pattern.startsWith("]", i) -> { out.append("(?!)"); i++ }
                    pattern.startsWith("^]", i) -> { out.append("[\\s\\S]"); i += 2 }
                    else -> {
                        inClass = true
                        out.append('[')
                        if (pattern.startsWith("^", i)) { out.append('^'); i++ }
                    }
                }
                c == '$' -> out.append("\\z")
                c == '.' -> out.append("[^\\n\\r\\u2028\\u2029]")
                else -> out.append(c)
            }
        }
        return out.toString()
    }
}
