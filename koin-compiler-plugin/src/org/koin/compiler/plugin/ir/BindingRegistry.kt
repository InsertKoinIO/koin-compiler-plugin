package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.DeprecatedForRemovalCompilerApi
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.types.classFqName
import org.jetbrains.kotlin.ir.util.fqNameWhenAvailable
import org.jetbrains.kotlin.ir.util.primaryConstructor
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginLogger
import org.koin.compiler.plugin.ProvidedTypeRegistry
import org.koin.compiler.plugin.PropertyValueRegistry

/**
 * Identifies a provided type in the DI container.
 *
 * @param classId The ClassId of the type (for serializable cross-module comparisons)
 * @param fqName The FqName (for display in error messages)
 */
data class TypeKey(
    val classId: ClassId?,
    val fqName: FqName?
) {
    fun render(): String = fqName?.asString() ?: classId?.asFqNameString() ?: "<unknown>"
}

/** The `modules(...)` call that loads a module, and the includes() chain from that call's module down to it. */
data class LoadTrace(val entry: SourceOrigin, val modules: List<String>) {
    fun render(): String =
        "modules() at ${entry.filePath?.substringAfterLast('/') ?: "?"}:${entry.line ?: "?"} → " +
            modules.joinToString(" → ") { it.substringAfterLast('.') }

    companion object {
        fun of(
            moduleId: String,
            includedBy: Map<String, String>,
            entryModuleOrigins: Map<String, SourceOrigin>,
        ): LoadTrace? {
            val chain = generateSequence(moduleId) { includedBy[it] }.toList().asReversed()
            val entry = entryModuleOrigins[chain.first()] ?: return null
            return LoadTrace(entry, chain)
        }
    }
}

/**
 * A dependency requirement from a constructor/function parameter.
 */
data class Requirement(
    val typeKey: TypeKey,
    val paramName: String,
    val isNullable: Boolean,
    val hasDefault: Boolean,
    val isInjectedParam: Boolean,
    val isProvided: Boolean,
    val isScopeId: Boolean,
    val scopeIdName: String?,
    val isLazy: Boolean,
    val isList: Boolean,
    val isProperty: Boolean,
    val propertyKey: String?,
    val qualifier: QualifierValue?
) {
    /**
     * Whether this requirement must be validated (must have a matching provider).
     * Returns false for requirements that are safe without a provider.
     */
    fun requiresValidation(): Boolean {
        if (isInjectedParam) return false  // Provided at runtime via parametersOf()
        if (isProvided) return false       // @Provided — externally available at runtime
        if (isScopeId) return false        // @ScopeId — resolved from named scope at runtime
        if (isNullable) return false        // getOrNull() handles missing
        if (isList) return false            // getAll() returns empty if none
        if (isProperty) return false        // Property injection (validated separately)

        // If skipDefaultValues is enabled and param has a default, skip
        if (KoinPluginLogger.skipDefaultValuesEnabled && hasDefault && qualifier == null) return false

        return true
    }
}

/**
 * Description of a single `@InjectedParam` slot on a definition, used for call-site
 * `parametersOf(...)` validation (KOIN-D005/D006).
 *
 * Captured locally at definition collection AND reconstructed cross-module from the
 * `injectedparams_*` hint function signature — both produce the same shape.
 *
 * @property name the parameter name as declared on the constructor (used in diagnostic messages)
 * @property typeFqName the parameter's classifier FqName (raw; generics are erased to match
 *           Koin's runtime resolution model, see [HintTypeErasure])
 * @property isNullable whether the parameter type is marked nullable
 */
data class InjectedParamSlot(
    val name: String,
    val typeFqName: String,
    val isNullable: Boolean,
)


/**
 * Registry of all provided bindings, with per-module validation.
 *
 * Collects all definitions during annotation processing Phase 1,
 * then validates that each module's definitions can satisfy each other's requirements.
 */
@OptIn(DeprecatedForRemovalCompilerApi::class)
@Suppress("DEPRECATION", "DEPRECATION_ERROR")
class BindingRegistry {

    companion object {
        /**
         * Framework types that are always available at runtime (provided by the platform, not DI).
         * These are skipped during validation to avoid false positives.
         */
        private val WHITELISTED_TYPES = setOf(
            // Android core
            "android.content.Context",
            "android.app.Activity",
            "android.app.Application",
            // AndroidX - scope-provided components
            "androidx.activity.ComponentActivity",
            "androidx.fragment.app.Fragment",
            "androidx.lifecycle.SavedStateHandle",
            "androidx.work.WorkerParameters",
        )

        fun isWhitelistedType(fqName: String): Boolean = fqName in WHITELISTED_TYPES

        /**
         * Pure-graph DFS cycle detector. Generic on node type so it can be unit-tested with
         * `String` keys without standing up IR. Returns each detected cycle as a closed path
         * `[A, ..., A]` in DFS-discovery order.
         *
         * Iterative DFS with three-color marking: WHITE (unseen), GRAY (on current DFS stack),
         * BLACK (fully explored). A back-edge `node -> next` where `next` is GRAY closes a
         * cycle; we reconstruct the path by walking the [parent] map from `node` up to `next`.
         *
         * One cycle is reported per back-edge discovered. Callers that want one report per
         * topologically distinct cycle should canonicalize and dedup (see [canonicalizeCycle]).
         */
        fun <N> findCyclesInGraph(nodes: Iterable<N>, adjacency: Map<N, List<N>>): List<List<N>> {
            val gray = 1
            val black = 2
            val color = HashMap<N, Int>()
            val parent = HashMap<N, N>()
            val results = mutableListOf<List<N>>()

            for (root in nodes) {
                if (color[root] != null) continue
                val stack = ArrayDeque<Pair<N, Iterator<N>>>()
                color[root] = gray
                stack.addLast(root to (adjacency[root] ?: emptyList()).iterator())

                while (stack.isNotEmpty()) {
                    val (node, it) = stack.last()
                    if (!it.hasNext()) {
                        color[node] = black
                        stack.removeLast()
                        continue
                    }
                    val next = it.next()
                    when (color[next]) {
                        null -> {
                            color[next] = gray
                            parent[next] = node
                            stack.addLast(next to (adjacency[next] ?: emptyList()).iterator())
                        }
                        gray -> {
                            val path = mutableListOf<N>()
                            var cur: N? = node
                            while (cur != null && cur != next) {
                                path.add(cur)
                                cur = parent[cur]
                            }
                            if (cur == next) {
                                path.add(next)
                                path.reverse()
                                results.add(path + next)
                            }
                        }
                        black -> { /* fully explored — no new cycle via this edge */ }
                    }
                }
            }
            return results
        }

        /**
         * Canonicalize a closed cycle `[A, B, C, A]` to a stable string by dropping the trailing
         * duplicate and rotating to start at the lexicographically smallest node. So
         * `[A, B, C, A]`, `[B, C, A, B]`, and `[C, A, B, C]` all produce `"A→B→C"`.
         */
        fun canonicalizeCycle(cycle: List<String>): String {
            if (cycle.size <= 1) return cycle.joinToString("→")
            val open = cycle.dropLast(1) // strip trailing duplicate
            val minIdx = open.indices.minByOrNull { open[it] } ?: 0
            val rotated = open.drop(minIdx) + open.take(minIdx)
            return rotated.joinToString("→")
        }

        // ────────────────────────────────────────────────────────────────────────────
        // @InjectedParam call-site shape validation (KOIN-D005)
        // ────────────────────────────────────────────────────────────────────────────

        /**
         * A single positional argument captured from `parametersOf(arg0, arg1, …)` at a call site.
         * `typeFqName == null` means the IR could not be classified (lambda was non-trivial or
         * the arg classifier was missing) — caller should treat the whole call site as ambiguous
         * and SKIP validation rather than reporting a spurious mismatch.
         */
        data class ParametersOfArg(
            val typeFqName: String?,
            val isNullable: Boolean,
        )

        /** Result of [validateInjectedParamShape]. */
        sealed class ShapeCheck {
            object Ok : ShapeCheck()

            /** parametersOf args couldn't be classified — call site is ambiguous, skip reporting. */
            object Ambiguous : ShapeCheck()

            data class ArityMismatch(val expected: Int, val actual: Int) : ShapeCheck()

            /** First positional index that doesn't type-match; [expected]/[actual] are the slot lists. */
            data class TypeMismatch(
                val index: Int,
                val expectedSlot: InjectedParamSlot,
                val actualArg: ParametersOfArg,
            ) : ShapeCheck()
        }

        /**
         * Validate a `parametersOf(...)` shape against the target definition's `@InjectedParam` slots.
         *
         * Rules (intentionally strict to minimise false positives — see plan for KOIN-D005):
         *  - Arity must match exactly. Extra args and missing args are both ERROR.
         *  - Type match: raw FqName equality. Generics are erased (matches Koin runtime + the hint
         *    type-erasure convention used everywhere else in the plugin).
         *  - Nullability: a `null`-typed arg (typeFqName=null with isNullable=true) is always valid;
         *    a non-null arg into a nullable slot is allowed; a nullable arg into a non-null slot
         *    is rejected as a type mismatch.
         *  - Wildcards: an arg whose `typeFqName == null && isNullable == false` means
         *    "couldn't classify" — the whole call is treated as [ShapeCheck.Ambiguous] and skipped.
         *
         * Subtype-aware matching (e.g. `parametersOf(SubFoo())` against a `Foo` slot) is a planned
         * follow-up — pure-data shape check has no view of subtype relations.
         */
        fun validateInjectedParamShape(
            slots: List<InjectedParamSlot>,
            args: List<ParametersOfArg>,
        ): ShapeCheck {
            // If any arg is "couldn't classify" we don't have enough info to compare — skip.
            if (args.any { it.typeFqName == null && !it.isNullable }) return ShapeCheck.Ambiguous

            if (args.size != slots.size) return ShapeCheck.ArityMismatch(slots.size, args.size)

            for (i in slots.indices) {
                val slot = slots[i]
                val arg = args[i]
                // null literal arg: only valid into nullable slot
                if (arg.typeFqName == null && arg.isNullable) {
                    if (!slot.isNullable) return ShapeCheck.TypeMismatch(i, slot, arg)
                    continue
                }
                // Type names must match
                if (arg.typeFqName != slot.typeFqName) {
                    return ShapeCheck.TypeMismatch(i, slot, arg)
                }
                // Non-null arg into non-null slot OK; nullable arg into non-null slot is an error.
                if (arg.isNullable && !slot.isNullable) {
                    return ShapeCheck.TypeMismatch(i, slot, arg)
                }
            }
            return ShapeCheck.Ok
        }

        /** Pretty-render a slot list for diagnostic messages. */
        fun renderSlots(slots: List<InjectedParamSlot>): List<String> =
            slots.map { "${it.name}: ${it.typeFqName}${if (it.isNullable) "?" else ""}" }

        /** Pretty-render an args list for diagnostic messages. */
        fun renderArgs(args: List<ParametersOfArg>): List<String> =
            args.map {
                val type = it.typeFqName ?: "<unknown>"
                "$type${if (it.isNullable) "?" else ""}"
            }
    }

    /**
     * Validate a module's definitions: check that all required dependencies are provided
     * within the set of definitions visible to this module.
     *
     * @param moduleName Name of the module (for error messages)
     * @param definitions All definitions collected for this module (used to build provided types)
     * @param qualifierExtractor Extractor for reading qualifier annotations from definitions
     * @param definitionsToValidate Subset of definitions whose requirements should be checked.
     *   If null, all definitions are validated.
     * @return Number of errors found
     *
     * A3 is the sole verifier (A2's per-module pass was removed in 1.1.0 — see
     * docs/COMPILE_SAFETY_A3_PLAN.md): [definitions] is the complete closed closure assembled at a
     * `@KoinApplication` / `startKoin` entry point, so an unresolved binding is a genuine missing
     * dependency → hard KOIN-D001 — unless [topologyUnknown], in which case it's withheld instead.
     */
    fun validateModule(
        moduleName: String,
        definitions: List<Definition>,
        qualifierExtractor: QualifierExtractor,
        definitionsToValidate: List<Definition>? = null,
        reportedCycles: MutableSet<String>? = null,
        // Dedup for KOIN-D001, analogous to [reportedCycles] for KOIN-D004: a shared definition
        // reachable from multiple entry points (test-apps has ~9 per compile) gets fully
        // re-validated once per entry point — without this, the SAME missing dependency would be
        // reported once per root that reaches it. Null (the default) means no dedup.
        reportedMissingDeps: MutableSet<String>? = null,
        // Set when [definitions] is a known-incomplete provider set (KOIN-W003 already reported) —
        // withholds KOIN-D001 instead of hard-failing. Cycle/@Property checks stay live.
        topologyUnknown: Boolean = false,
        // How the entry point loads a module, for a KOIN-D001 on a definition with no source location.
        loadTrace: (moduleId: String) -> LoadTrace? = { null },
    ): Int {
        // Build the set of provided types from ALL definitions
        val providedTypes = mutableSetOf<ProviderKey>()

        for (def in definitions) {
            val typeKey = typeKeyFromDefinition(def)
            val qualifier = extractQualifierFromDefinition(def, qualifierExtractor)
            val scopeClass = def.scopeClass

            // The definition provides its own type
            providedTypes.add(ProviderKey(typeKey, qualifier, scopeClass))
            val scopeStr = scopeClass?.fqNameWhenAvailable?.asString()?.let { " (scope=$it)" } ?: ""
            val qualifierStr = when (qualifier) {
                is QualifierValue.StringQualifier -> " @Named(\"${qualifier.name}\")"
                is QualifierValue.TypeQualifier -> " @Qualifier(${qualifier.irClass.name}::class)"
                null -> ""
            }
            KoinPluginLogger.debug { "    provides: ${typeKey.render()}$qualifierStr$scopeStr" }

            // It also provides its bound interfaces
            for (binding in def.bindings) {
                val bindingTypeKey = TypeKey(
                    classId = ParameterAnalyzer.classIdFromIrClass(binding),
                    fqName = binding.fqNameWhenAvailable
                )
                providedTypes.add(ProviderKey(bindingTypeKey, qualifier, scopeClass))
                KoinPluginLogger.debug { "    provides (binding): ${bindingTypeKey.render()}$qualifierStr$scopeStr" }
            }
        }

        val providerIndex = ProviderIndex(providedTypes)

        // Only validate requirements from the specified subset (or all if not specified)
        val toValidate = definitionsToValidate ?: definitions

        KoinPluginLogger.debug { "  provided types registry: ${providedTypes.size} entries" }
        KoinPluginLogger.debug { "  definitions to check: ${toValidate.size}/${definitions.size}" }

        // Validate each definition's requirements
        var errorCount = 0
        for (def in toValidate) {
            val requirements = extractRequirements(def)
            val defName = definitionDisplayName(def)
            val defScopeClass = def.scopeClass
            KoinPluginLogger.debug {
                val o = def.origin
                val originStr = if (o != null) " [${o.moduleFqName ?: "?"}${o.filePath?.let { " ${it.substringAfterLast('/')}:${o.line ?: "?"}" } ?: ""}]" else ""
                val reqStr = requirements.joinToString(", ") { r -> r.typeKey.render() + if (r.requiresValidation()) "" else "(skip)" }
                val note = when {
                    def !is Definition.ExternalFunctionDef -> ""
                    // A3 Gate-3: an external provider now carries its requirements via the funcreqs
                    // hint; empty still means provider-only (nothing carried, or a qualified req cut-1
                    // can't encode yet).
                    requirements.isEmpty() -> " (provider-only; no cross-module reqs carried)"
                    else -> " (cross-module reqs carried via funcreqs)"
                }
                "    validating: $defName$originStr — ${requirements.size} req(s): [$reqStr]$note"
            }

            for (req in requirements) {
                if (!req.requiresValidation()) {
                    val reason = when {
                        req.isInjectedParam -> "@InjectedParam"
                        req.isProvided -> "@Provided"
                        req.isScopeId -> "@ScopeId(\"${req.scopeIdName}\")"
                        req.isNullable -> "nullable"
                        req.isList -> "List (getAll)"
                        req.isProperty -> "@Property"
                        KoinPluginLogger.skipDefaultValuesEnabled && req.hasDefault && req.qualifier == null -> "hasDefault (skipDefaultValues)"
                        else -> "unknown"
                    }
                    KoinPluginLogger.debug { "      skip '${req.paramName}': ${req.typeKey.render()} ($reason)" }

                    // Validate @Property/@PropertyValue matching inline (no second pass)
                    if (req.isProperty && req.propertyKey != null && !PropertyValueRegistry.hasDefault(req.propertyKey)) {
                        KoinPluginLogger.report(
                            KoinDiagnostic.MissingPropertyValue(
                                key = req.propertyKey,
                                def = defName,
                                module = moduleName,
                            )
                        )
                    }

                    continue
                }

                // Skip @Provided types and framework-provided types (always available at runtime)
                val reqFqName = req.typeKey.fqName?.asString() ?: req.typeKey.classId?.asFqNameString()
                if (reqFqName != null && ProvidedTypeRegistry.isProvided(reqFqName)) {
                    KoinPluginLogger.debug { "      skip '${req.paramName}': ${req.typeKey.render()} (@Provided)" }
                    continue
                }
                if (reqFqName != null && isWhitelistedType(reqFqName)) {
                    KoinPluginLogger.debug { "      skip '${req.paramName}': ${req.typeKey.render()} (framework whitelist)" }
                    continue
                }

                // Look for a matching provider
                val found = findProvider(req, providerIndex, defScopeClass)
                if (found) {
                    KoinPluginLogger.debug { "      OK '${req.paramName}': ${req.typeKey.render()}" }
                } else if (topologyUnknown) {
                    // Incomplete provider set — not found here doesn't mean not provided anywhere.
                    KoinPluginLogger.debug { "      WITHHELD '${req.paramName}': ${req.typeKey.render()} — topology unknown, not reported as KOIN-D001" }
                } else {
                    KoinPluginLogger.debug { "      MISSING '${req.paramName}': ${req.typeKey.render()}  [culprit ${def.origin?.let { "${it.filePath?.substringAfterLast('/') ?: it.moduleFqName ?: "?"}:${it.line ?: "?"}" } ?: definitionDisplayName(def)}]" }
                    // Attribute to the definition's OWN owner, not the generic moduleName — otherwise
                    // every missing-dependency error in a multi-module app would misattribute to the
                    // app root instead of the actual culprit's module.
                    val owningModule = when {
                        def is Definition.DslDef && def.modulePropertyId != null -> def.modulePropertyId
                        def is Definition.FunctionDef -> def.moduleInstance.fqNameWhenAvailable?.asString() ?: moduleName
                        // Root-package files (common in tests) yield an EMPTY moduleFqName, not null —
                        // `?:` alone only catches null, so a blank result needs takeIf to fall back.
                        else -> def.origin?.moduleFqName?.takeIf { it.isNotBlank() } ?: moduleName
                    }
                    // Dedup key omits moduleName/owningModule: the same miss reached from a different
                    // root is still one underlying miss, not one report per root.
                    val dedupKey = "$defName|${req.paramName}|${req.typeKey.render()}|${qualifierDisplay(req.qualifier)}"
                    if (reportedMissingDeps == null || reportedMissingDeps.add(dedupKey)) {
                        reportMissingDependency(req, defName, owningModule, providerIndex, def.origin, loadTrace)
                        errorCount++
                    }
                }
            }
        }

        // Cycle detection runs over the full provider set (not just toValidate). Dedup via
        // [reportedCycles] so the same cycle isn't reported once per entry point that reaches it.
        val cycleErrors = detectCycles(definitions, qualifierExtractor, reportedCycles)
        errorCount += cycleErrors

        if (errorCount == 0) {
            KoinPluginLogger.debug { "  result: OK - all dependencies satisfied for $moduleName" }
        } else {
            KoinPluginLogger.debug { "  result: FAILED - $errorCount missing dependencies in $moduleName" }
        }

        return errorCount
    }

    /**
     * Detect constructor-injection cycles in the assembled graph and report KOIN-D004 per cycle.
     *
     * Nodes are each definition's "primary" ProviderKey (typeKey of its own return type + qualifier
     * + scope). Bindings (interface ProviderKeys) collapse to their owning definition's primary key,
     * so two providers sharing an interface don't appear as separate nodes.
     *
     * Edges come from constructor/function parameters whose requirement resolves to another
     * provider. Non-edges (do not contribute to cycles):
     *  - `Lazy<T>` — canonical runtime cycle breaker
     *  - `@InjectedParam`, `@Provided`, `@ScopeId` — not constructor-time DI edges
     *  - nullable / `List<T>` / `@Property` / default-valued — already non-fatal at runtime
     *  - `@Provided` types and framework-whitelisted types
     *
     * Algorithm: iterative DFS with three-color marking. On a back-edge to a GRAY ancestor,
     * walk the parent chain to reconstruct the cycle path, canonicalize (rotate to start at the
     * lexicographically smallest node) and dedup via [reportedCycles].
     *
     * @return number of NEW cycles reported (after dedup).
     */
    private fun detectCycles(
        definitions: List<Definition>,
        qualifierExtractor: QualifierExtractor,
        reportedCycles: MutableSet<String>?,
    ): Int {
        if (definitions.isEmpty()) return 0

        // primary key (own type) -> definition; binding keys -> primary (so a binding requirement
        // routes to the owning definition).
        val primaryToDef = mutableMapOf<ProviderKey, Definition>()
        val keyToPrimary = mutableMapOf<ProviderKey, ProviderKey>()

        for (def in definitions) {
            val typeKey = typeKeyFromDefinition(def)
            val qualifier = extractQualifierFromDefinition(def, qualifierExtractor)
            val scopeClass = def.scopeClass
            val primary = ProviderKey(typeKey, qualifier, scopeClass)
            if (primaryToDef.putIfAbsent(primary, def) == null) {
                keyToPrimary[primary] = primary
                for (binding in def.bindings) {
                    val bindingKey = ProviderKey(
                        TypeKey(
                            classId = ParameterAnalyzer.classIdFromIrClass(binding),
                            fqName = binding.fqNameWhenAvailable,
                        ),
                        qualifier,
                        scopeClass,
                    )
                    keyToPrimary.putIfAbsent(bindingKey, primary)
                }
            }
        }

        if (primaryToDef.size < 1) return 0

        // Adjacency: primary -> set of primary keys reachable in one step.
        val providerIndex = ProviderIndex(keyToPrimary.keys)
        val adj = HashMap<ProviderKey, List<ProviderKey>>(primaryToDef.size)
        for ((primary, def) in primaryToDef) {
            val edges = LinkedHashSet<ProviderKey>()
            for (req in extractRequirements(def)) {
                if (!req.requiresValidation()) continue
                if (req.isLazy) continue
                val reqFqName = req.typeKey.fqName?.asString() ?: req.typeKey.classId?.asFqNameString()
                if (reqFqName != null && ProvidedTypeRegistry.isProvided(reqFqName)) continue
                if (reqFqName != null && isWhitelistedType(reqFqName)) continue
                val matchedKey = findMatchingProvider(req, providerIndex, def.scopeClass) ?: continue
                val target = keyToPrimary[matchedKey] ?: continue
                edges += target
            }
            adj[primary] = edges.toList()
        }

        val cycles = findCyclesInGraph(primaryToDef.keys, adj)
        var newCycles = 0
        for (cycle in cycles) {
            val rendered = cycle.map { key ->
                primaryToDef[key]?.let { definitionDisplayName(it) } ?: key.typeKey.render()
            }
            val canonical = canonicalizeCycle(rendered)
            if (reportedCycles == null || reportedCycles.add(canonical)) {
                KoinPluginLogger.report(KoinDiagnostic.CircularDependency(rendered))
                newCycles++
            }
        }

        if (newCycles > 0) {
            KoinPluginLogger.debug { "  cycle detection: $newCycles new cycle(s) reported" }
        }
        return newCycles
    }


    /**
     * Search for a provider matching the requirement.
     * Checks both same-scope and root-scope providers.
     */
    private fun findProvider(
        req: Requirement,
        providers: ProviderIndex,
        consumerScopeClass: IrClass?,
    ): Boolean {
        for (provider in providers.candidates(req.typeKey)) {
            // Qualifier must match
            if (!qualifiersMatch(req.qualifier, provider.qualifier)) {
                KoinPluginLogger.debug { "        type match ${req.typeKey.render()} but qualifier mismatch: required=${req.qualifier?.debugString()} vs provided=${provider.qualifier?.debugString()}" }
                continue
            }

            // Scope visibility: root-scope providers are visible everywhere,
            // same-scope providers are visible within the scope
            val providerScope = provider.scopeClass
            if (providerScope == null) {
                // Root scope — visible to all
                return true
            }
            if (consumerScopeClass != null && providerScope.fqNameWhenAvailable == consumerScopeClass.fqNameWhenAvailable) {
                // Same scope
                return true
            }
            // Different scope — not visible, keep searching
            KoinPluginLogger.debug { "        type match ${req.typeKey.render()} but scope mismatch: consumer=${consumerScopeClass?.fqNameWhenAvailable} vs provider=${providerScope.fqNameWhenAvailable}" }
        }

        return false
    }

    /**
     * Search for a provider matching the requirement and return the matched [ProviderKey], or
     * `null` if none matches. Used by cycle detection to map a requirement to its resolving node
     * in the graph. Mirrors [findProvider] but without debug logging (cycle scan walks every
     * edge — extra spam would drown the build log).
     */
    private fun findMatchingProvider(
        req: Requirement,
        providers: ProviderIndex,
        consumerScopeClass: IrClass?,
    ): ProviderKey? {
        for (provider in providers.candidates(req.typeKey)) {
            if (!qualifiersMatch(req.qualifier, provider.qualifier)) continue
            val providerScope = provider.scopeClass
            if (providerScope == null) return provider
            if (consumerScopeClass != null && providerScope.fqNameWhenAvailable == consumerScopeClass.fqNameWhenAvailable) {
                return provider
            }
        }
        return null
    }

    /** Type identity by FqName if both sides have one, else by ClassId. */
    private fun typeKeysMatch(required: TypeKey, provided: TypeKey): Boolean = when {
        required.fqName != null && provided.fqName != null -> required.fqName == provided.fqName
        required.classId != null && provided.classId != null -> required.classId == provided.classId
        else -> false
    }

    private fun qualifiersMatch(required: QualifierValue?, provided: QualifierValue?): Boolean {
        if (required == null && provided == null) return true
        if (required == null || provided == null) return false
        return when {
            required is QualifierValue.StringQualifier && provided is QualifierValue.StringQualifier ->
                required.name == provided.name
            required is QualifierValue.TypeQualifier && provided is QualifierValue.TypeQualifier ->
                required.irClass.fqNameWhenAvailable == provided.irClass.fqNameWhenAvailable
            else -> false
        }
    }

    private fun reportMissingDependency(
        req: Requirement,
        defName: String,
        moduleName: String,
        providers: ProviderIndex,
        origin: SourceOrigin?,
        loadTrace: (moduleId: String) -> LoadTrace?,
    ) {
        // A definition from another Gradle module has no file here: anchor at the modules() call loading it.
        val trace = if (origin?.filePath == null) loadTrace(moduleName) else null
        val anchor = trace?.entry ?: origin
        val typeName = req.typeKey.render()
        val qualifierStr = qualifierDisplay(req.qualifier)

        // Hint: find similar bindings (same type, different qualifier)
        val similarBindings = providers.candidates(req.typeKey).filter { provider ->
            !qualifiersMatch(req.qualifier, provider.qualifier)
        }
        val hint: String? = if (similarBindings.isNotEmpty()) {
            buildString {
                append("Found similar binding: $typeName")
                when (val q = similarBindings.first().qualifier) {
                    is QualifierValue.StringQualifier -> append(" with qualifier @Named(\"${q.name}\")")
                    is QualifierValue.TypeQualifier -> append(" with qualifier @Qualifier(${q.irClass.name}::class)")
                    null -> append(" (no qualifier)")
                }
            }
        } else null

        KoinPluginLogger.report(
            KoinDiagnostic.MissingBinding(
                type = typeName,
                qualifier = qualifierStr,
                def = defName,
                param = req.paramName,
                module = trace?.let { "$moduleName\n  loaded by: ${it.render()}" } ?: moduleName,
                hint = hint,
            ),
            filePath = anchor?.filePath,
            line = anchor?.line ?: -1,
            column = anchor?.column ?: -1,
        )
    }

    // ================================================================================
    // Helpers
    // ================================================================================

    /** Render a qualifier for diagnostic messages, or null when unqualified. */
    private fun qualifierDisplay(qualifier: QualifierValue?): String? = when (qualifier) {
        is QualifierValue.StringQualifier -> "@Named(\"${qualifier.name}\")"
        is QualifierValue.TypeQualifier -> "@Qualifier(${qualifier.irClass.name}::class)"
        null -> null
    }

    private fun typeKeyFromDefinition(def: Definition): TypeKey {
        val irClass = def.returnTypeClass
        return TypeKey(
            classId = ParameterAnalyzer.classIdFromIrClass(irClass),
            fqName = irClass.fqNameWhenAvailable
        )
    }

    private fun extractQualifierFromDefinition(def: Definition, qualifierExtractor: QualifierExtractor): QualifierValue? {
        // Extract qualifier from the IR element (class or function) using the shared extractor.
        return when (def) {
            is Definition.ClassDef -> def.qualifier ?: qualifierExtractor.extractFromClass(def.irClass)
            is Definition.FunctionDef -> qualifierExtractor.extractFromDeclaration(def.irFunction)
            is Definition.TopLevelFunctionDef ->
                def.qualifier ?: qualifierExtractor.extractFromDeclaration(def.irFunction)
            is Definition.DslDef -> def.qualifier ?: qualifierExtractor.extractFromClass(def.irClass)
            is Definition.ExternalFunctionDef -> def.qualifier
        }
    }

    // Requirements are attached at collection time (A3 §2), never re-derived here — a single
    // source of truth. ExternalFunctionDef carries an empty list until the Gate-2 carrier fills it.
    //
    // Regression: `single<X>() bind Y::class` rebuilds its definition via copy(), which used to
    // reset requirements to empty, silently breaking KOIN-D001/D004 for that definition. Fixed by
    // Definition.retainA3Metadata; covered by testData/diagnostics/dsl_bind_missing_dependency_d001.kt.
    // Treat an unpopulated `requirements` as a collection-site bug, never as "no requirements".
    private fun extractRequirements(def: Definition): List<Requirement> = def.requirements

    private fun definitionDisplayName(def: Definition): String {
        return when (def) {
            is Definition.ClassDef -> def.irClass.fqNameWhenAvailable?.asString() ?: def.irClass.name.asString()
            // Fully-qualified moduleInstance, not just its simple name: two @Module classes with
            // the same simple name in different packages (a realistic pattern — feature modules
            // commonly reuse names like "NetworkModule") would otherwise render identically here.
            // This string is now also a dedup-key input (KOIN-D001 across entry points), which
            // raises the bar from "human-readable" to "collision-safe identity".
            is Definition.FunctionDef -> "${def.moduleInstance.fqNameWhenAvailable?.asString() ?: def.moduleInstance.name.asString()}.${def.irFunction.name}()"
            is Definition.TopLevelFunctionDef -> def.irFunction.fqNameWhenAvailable?.asString()
                ?: def.irFunction.name.asString()
            is Definition.DslDef -> "dsl:${def.irClass.fqNameWhenAvailable?.asString() ?: def.irClass.name.asString()}"
            is Definition.ExternalFunctionDef -> def.returnTypeClass.fqNameWhenAvailable?.asString()
                ?: def.returnTypeClass.name.asString()
        }
    }

    /**
     * Key for tracking what's provided.
     */
    internal data class ProviderKey(
        val typeKey: TypeKey,
        val qualifier: QualifierValue?,
        val scopeClass: IrClass?
    ) {
        /** Scope FqName for comparison (null = root scope). */
        val scopeFqName: String? get() = scopeClass?.fqNameWhenAvailable?.asString()
    }

    /**
     * Providers grouped by type, so a lookup does not scan every provider.
     * [candidates] returns exactly the providers [typeKeysMatch] accepts, in registration order.
     */
    internal class ProviderIndex(providers: Collection<ProviderKey>) {
        private val all = providers.toList()
        private val byFqName = HashMap<FqName, MutableList<Int>>()
        private val byClassId = HashMap<ClassId, MutableList<Int>>()
        private val byClassIdWithoutFqName = HashMap<ClassId, MutableList<Int>>()

        init {
            all.forEachIndexed { position, provider ->
                val fqName = provider.typeKey.fqName
                val classId = provider.typeKey.classId
                if (fqName != null) byFqName.getOrPut(fqName) { mutableListOf() }.add(position)
                if (classId != null) {
                    byClassId.getOrPut(classId) { mutableListOf() }.add(position)
                    if (fqName == null) byClassIdWithoutFqName.getOrPut(classId) { mutableListOf() }.add(position)
                }
            }
        }

        fun candidates(required: TypeKey): List<ProviderKey> {
            val fqName = required.fqName
            val classId = required.classId
            val positions = if (fqName == null) {
                classId?.let { byClassId[it] }
            } else {
                val sameFqName = byFqName[fqName]
                val sameClassId = classId?.let { byClassIdWithoutFqName[it] }
                if (sameFqName != null && sameClassId != null) {
                    (sameFqName + sameClassId).sorted()
                } else {
                    sameFqName ?: sameClassId
                }
            }
            return positions?.map { all[it] }.orEmpty()
        }
    }

    // ================================================================================
    // Unit-testable validation (no IR dependencies)
    // ================================================================================

    /**
     * Validate requirements against a provided set using only data types.
     * Used by unit tests to verify matching logic without IR.
     *
     * @param requirements List of (defName, scopeFqName, requirement) triples
     * @param provided Set of (TypeKey, qualifier, scopeFqName) triples representing providers
     * @param moduleName For error messages
     * @return List of (defName, requirement) pairs that are missing
     */
    fun validateRequirementsData(
        requirements: List<Triple<String, String?, Requirement>>,
        provided: Set<Triple<TypeKey, QualifierValue?, String?>>,
        moduleName: String = "TestModule"
    ): List<Pair<String, Requirement>> {
        val missing = mutableListOf<Pair<String, Requirement>>()

        for ((defName, consumerScopeFqName, req) in requirements) {
            if (!req.requiresValidation()) continue
            if (req.isProperty) continue

            // Skip @Provided types and framework-provided types (same as real validation path)
            val reqFqName = req.typeKey.fqName?.asString() ?: req.typeKey.classId?.asFqNameString()
            if (reqFqName != null && ProvidedTypeRegistry.isProvided(reqFqName)) continue
            if (reqFqName != null && isWhitelistedType(reqFqName)) continue

            val found = findProviderData(req, provided, consumerScopeFqName)
            if (!found) {
                missing.add(defName to req)
            }
        }

        return missing
    }

    /**
     * Search for a provider matching the requirement using plain data.
     */
    internal fun findProviderData(
        req: Requirement,
        provided: Set<Triple<TypeKey, QualifierValue?, String?>>,
        consumerScopeFqName: String?
    ): Boolean {
        for ((providerTypeKey, providerQualifier, providerScopeFqName) in provided) {
            if (!typeKeysMatch(req.typeKey, providerTypeKey)) continue

            if (!qualifiersMatch(req.qualifier, providerQualifier)) continue

            // Scope visibility
            if (providerScopeFqName == null) return true  // Root scope visible to all
            if (consumerScopeFqName != null && providerScopeFqName == consumerScopeFqName) return true
        }

        return false
    }

    internal fun qualifiersMatchPublic(a: QualifierValue?, b: QualifierValue?): Boolean = qualifiersMatch(a, b)
}
