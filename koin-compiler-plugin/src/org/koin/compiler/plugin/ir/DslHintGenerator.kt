package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.DeprecatedForRemovalCompilerApi
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.fir.backend.FirMetadataSource
import org.jetbrains.kotlin.ir.UNDEFINED_OFFSET
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.symbols.impl.IrValueParameterSymbolImpl
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.util.*
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginConstants
import org.koin.compiler.plugin.KoinPluginLogger
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

// DSL hint marker: declared outside any `scope { }` block (Definition.DslDef.declaredAtRoot).
private const val ROOT_MARKER = "root"

// Kinds a `scope { }` block can hold too: only the marker tells root from scoped.
private val SCOPE_CAPABLE_TYPES = setOf(DefinitionType.FACTORY, DefinitionType.VIEW_MODEL)

@OptIn(DeprecatedForRemovalCompilerApi::class)
class DslHintGenerator(
    private val context: IrPluginContext,
    // Used to re-derive a cross-module DSL provider's requirements from its provided class's
    // constructor (A3 — see discoverDslDefinitionsFromHints). Optional so bare-CLI/test paths that
    // don't need requirement carrying can still construct the generator; when null, cross-module
    // DslDefs keep empty requirements (pre-fix behavior).
    private val parameterAnalyzer: ParameterAnalyzer? = null,
    private val hintClasses: HintClassResolver,
) {

    // Requirement hint param names — see [buildRequirementParams].
    private val REQ_PARAM_NAME = Regex("^req(\\d+)_(.+)$")
    private val REQ_STRING_QUALIFIER = Regex("^req(\\d+)qn_(.+)$")
    private val REQ_TYPE_QUALIFIER = Regex("^req(\\d+)qt$")
    private val REQ_FLAG = Regex("^req(\\d+)f_(.+)$")
    private val REQ_SCOPE_ID = Regex("^req(\\d+)sid_(.+)$")

    /** Build one value parameter, parented to [function]. Shared boilerplate for synthetic hint functions. */
    private fun newValueParameter(function: IrSimpleFunction, name: Name, type: IrType): IrValueParameter =
        context.irFactory.createValueParameter(
            startOffset = UNDEFINED_OFFSET,
            endOffset = UNDEFINED_OFFSET,
            origin = IrDeclarationOrigin.DEFINED,
            name = name,
            type = type,
            isAssignable = false,
            symbol = IrValueParameterSymbolImpl(),
            kind = IrParameterKind.Regular,
            varargElementType = null,
            isCrossinline = false,
            isNoinline = false,
            isHidden = false
        ).also { it.parent = function }

    /**
     * Emit DSL definition hints for cross-module discovery, batched ONE FILE PER MODULE (keyed by
     * [Definition.DslDef.modulePropertyId], falling back to the source file). Downstream modules
     * discover these via `context.referenceFunctions(dsl_<type>)`.
     *
     * Orphan-hint fix: this used to emit one file PER DEFINITION, so removing a `single<T>()` left
     * its `.class` behind — IC never deleted it, a silent false green on an incremental rebuild.
     * Batching into one file per module, regenerated wholesale each compile, means a removed
     * definition is simply absent from the regenerated file — mirrors how the annotation
     * module-scan hints (`koin_hints_<moduleId>.kt`) already work.
     */
    fun generateDslDefinitionHints(
        moduleFragment: IrModuleFragment,
        dslDefinitions: List<Definition.DslDef>,
        topology: ModuleTopology = ModuleTopology(),
    ) {
        val moduleIncludes = topology.moduleIncludes
        val allModuleIds = topology.allModuleIds
        val modulesWithIncompleteIncludes = topology.modulesWithIncompleteIncludes
        val moduleAlternatives = topology.moduleAlternatives
        // Group by owning module (its `module { }` val), so each module's hints live in one file.
        // Fallback for a definition with no modulePropertyId: its registration source file's SIMPLE
        // name (path-free → deterministic across machines/CI; the full path is a temp dir under test).
        // Either way it lands in a stable, overwrite-per-compile file — never a per-def file.
        val byModule = dslDefinitions.groupBy { def ->
            def.modulePropertyId
                ?: def.registrationSourceFile?.fileEntry?.name?.substringAfterLast('/')?.substringAfterLast('\\')
                ?: "anonymous"
        }

        // A module that only relays (`module { includes(a, b) }` with no definitions of its own) has
        // no group above, but its edges still have to reach consumers — otherwise a relay breaks the
        // transitive walk. Union the include owners in so those get a file too.
        val groupKeys = LinkedHashSet<String>().apply {
            addAll(byModule.keys)
            addAll(moduleIncludes.keys)
            addAll(allModuleIds)
            addAll(moduleAlternatives.keys)
        }

        // KOIN-D008 (#75, Tier 1): two distinct module ids that flatten to the same identifier
        // would collide in every hint function name keyed by flattenFqNameForHint (dslincludes_*
        // today). Detect same-compilation collisions before generating anything for the
        // colliding ids, so the build fails with a clear diagnostic instead of a silently-wrong
        // hint (JVM) or a location-less KLIB SignatureClashDetector crash (native/wasm).
        val collidingGroupKeys: Set<String> = run {
            val byEncoded = groupKeys.groupBy { KoinPluginConstants.flattenFqNameForHint(it) }
            val colliding = mutableSetOf<String>()
            for ((encoded, rawIds) in byEncoded) {
                if (rawIds.size <= 1) continue
                for (i in 1 until rawIds.size) {
                    KoinPluginLogger.report(KoinDiagnostic.DuplicateModuleHintIdentity(rawIds[0], rawIds[i], encoded))
                }
                colliding.addAll(rawIds)
            }
            colliding
        }

        for (groupKey in groupKeys) {
            if (groupKey in collidingGroupKeys) continue
            val groupDefs = byModule[groupKey].orEmpty()
            // Requirement types off this classpath come back as stand-ins: never name those here.
            val functions = groupDefs.mapNotNull { buildDslHintFunction(it)?.eraseTypesThisModuleCannotName(context) }
                .toMutableList()
            // Topology carrier: this module's own `includes()` edges, in the same per-module file so
            // they are regenerated wholesale and can never orphan (same reason as the defs above).
            val includes = ModuleIncludes(
                edges = moduleIncludes[groupKey].orEmpty(),
                incomplete = groupKey in modulesWithIncompleteIncludes,
                alternatives = moduleAlternatives[groupKey],
                annotationModules = topology.annotationModuleLoads[groupKey].orEmpty(),
            )
            buildDslIncludesHintFunction(groupKey, includes)?.let { functions.add(it) }

            // Keep-alive marker. A module that currently contributes NOTHING — last definition or
            // last `includes()` deleted — would otherwise produce no file, leaving the previous
            // compile's class on disk for IC to find: the module still looks populated and the
            // removal goes undetected (verified on app-dsl — incremental AND `:module:clean` both
            // false-greened; only a full clean caught it). Emitting a zero-parameter includes hint
            // keeps the file written and regenerated wholesale, so the stale class is overwritten.
            // Decoding reads zero `module_` params → no edges, which is the truth.
            if (functions.isEmpty() && groupKey in allModuleIds) {
                buildDslIncludesHintFunction(groupKey, includes, emitWhenEmpty = true)
                    ?.let { functions.add(it) }
            }
            if (functions.isEmpty()) continue

            // FIR module data + source anchor from the group (all defs share the module val's file).
            val firModuleData = groupDefs.firstNotNullOfOrNull { extractFirModuleData(it.returnTypeClass) }
                ?: extractFirModuleDataFromModule(moduleFragment)
            if (firModuleData == null) {
                KoinPluginLogger.debug { "  WARN: No FIR module data for DSL module '$groupKey', skipping ${functions.size} hint(s)" }
                continue
            }

            // Anchor on the one source that produces this group (issue #32): the module's
            // declaring file, which recompiles whenever its definitions or includes() change. Any other
            // file only gives a stable path, never the hint's IC identity: editing it would delete the
            // hint without regenerating it.
            val producerFile = topology.moduleDeclarationFiles[groupKey]
                ?: groupDefs.firstNotNullOfOrNull { it.registrationSourceFile?.fileEntry?.name }
            val targetClassFile = groupDefs.firstNotNullOfOrNull { def ->
                try {
                    val entry = def.returnTypeClass.fileEntry
                    if (entry.name.contains("/") || entry.name.contains("\\")) entry.name else null
                } catch (_: NotImplementedError) { null }
            }
            val basePath = producerFile
                ?: targetClassFile
                ?: moduleFragment.files.minByOrNull { it.fileEntry.name }?.fileEntry?.name
                ?: "/synthetic"

            val fileName = HintFileNaming.fileName(
                "koin_dsl_hints_", KoinPluginLogger.moduleId, firModuleData.name.asString(), groupKey,
            )
            addHintFunctions(
                context,
                moduleFragment,
                functions,
                firModuleData,
                basePath,
                fileName,
                sourceBacked = producerFile != null,
            )
            val includeCount = moduleIncludes[groupKey].orEmpty().size
            KoinPluginLogger.debug {
                "  Generated DSL module hints: $fileName (${groupDefs.size} definition(s)" +
                    if (includeCount > 0) ", $includeCount includes edge(s))" else ")"
            }
        }
    }

    /**
     * Build one DSL hint function encoding a definition (contributed type + bindings + moduleId +
     * providerOnly + qualifier).
     *
     * Returns null when the contributed type or a type qualifier has no ClassId (local class,
     * anonymous object): it cannot be serialized as a hint parameter, and no other module can name
     * it anyway. Bindings without a ClassId are dropped for the same reason.
     */
    private fun buildDslHintFunction(def: Definition.DslDef): IrSimpleFunction? {
        val targetClass = def.returnTypeClass
        val typeQualifierClass = (def.qualifier as? QualifierValue.TypeQualifier)?.irClass
        if (!targetClass.isNameableCrossModule() || typeQualifierClass?.isNameableCrossModule() == false) {
            KoinPluginLogger.debug { "  Skipping DSL hint for local type ${targetClass.name}: not nameable from another module" }
            return null
        }

        val defTypeString = when (def.definitionType) {
            DefinitionType.SINGLE -> KoinPluginConstants.DEF_TYPE_SINGLE
            DefinitionType.FACTORY -> KoinPluginConstants.DEF_TYPE_FACTORY
            DefinitionType.SCOPED -> KoinPluginConstants.DEF_TYPE_SCOPED
            DefinitionType.VIEW_MODEL -> KoinPluginConstants.DEF_TYPE_VIEWMODEL
            DefinitionType.WORKER -> KoinPluginConstants.DEF_TYPE_WORKER
        }
        val hintName = KoinModuleFirGenerator.dslDefinitionHintFunctionName(defTypeString)

        val function = context.irFactory.createKoinHintFunction(
            name = hintName,
            returnType = context.irBuiltIns.unitType,
        )

        // Target class type erased to raw form for generics — see #18.
        val contributedParam = newValueParameter(function, Name.identifier("contributed"), targetClass.hintParameterType(context))

        val params = mutableListOf(contributedParam)
        params += buildBindingParams(function, def.bindings)
        // The definition's own REAL requirement types (req$i), not a guess re-derived from
        // targetClass's constructor — see [buildRequirementParams].
        params += buildRequirementParams(function, def.requirements)
        // Cross-module reachability marker.
        def.modulePropertyId?.let { params += buildModuleIdParam(function, it) }
        // create(::function) definitions.
        if (def.providerOnly) params += newValueParameter(function, Name.identifier("providerOnly"), context.irBuiltIns.unitType)
        // A kind a `scope { }` block can also hold, declared outside one: a root provider for other
        // modules' typed entry points (#143). single/worker are root by construction, scoped never is.
        if (def.declaredAtRoot == true && def.definitionType in SCOPE_CAPABLE_TYPES) {
            params += newValueParameter(function, Name.identifier(ROOT_MARKER), context.irBuiltIns.unitType)
        }
        buildQualifierParam(function, def.qualifier)?.let { params += it }

        function.parameters = params

        // Empty body (stub — hint functions are never called)
        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())

        // Mark as @Deprecated(HIDDEN) to prevent ObjC export crashes on Native targets
        function.addDeprecatedHiddenAnnotation(context)

        return function
    }

    private fun buildBindingParams(function: IrSimpleFunction, bindings: List<IrClass>): List<IrValueParameter> =
        bindings.filter { it.isNameableCrossModule() }.mapIndexed { index, binding ->
            newValueParameter(function, Name.identifier("binding$index"), binding.hintParameterType(context))
        }

    /**
     * Encode a definition's own requirement types (req0, req1, …) behind a `reqsEncoded` marker,
     * so a consumer discovers the REAL dependencies instead of re-deriving them by guessing from
     * the provided class's constructor — wrong for providerOnly and for create(::function), where
     * the referenced function's params (not the return type's constructor) are the real deps.
     * `reqsEncoded` distinguishes "zero requirements, correctly encoded" from an old hint with no
     * requirement info at all — see [discoverDslDefinitionsFromHints].
     *
     * Each `req<i>_<paramName>` is immediately followed by AT MOST ONE qualifier companion, tied to
     * it by index (mirrors KoinAnnotationProcessor's funcreqs carrier's `r_`/`qn_`/`qt` convention):
     *   req<i>qn_<sanitized-value> : Unit                    — @Named / string qualifier
     *   req<i>qt                   : <qualifier annotation>  — typed @Qualifier(T::class)
     * Dropping a requirement's qualifier here previously matched it against the wrong (or no)
     * cross-module provider — e.g. an unqualified guess for a `@Named(...) CoroutineDispatcher`.
     *
     * Per-parameter flags (GH #115), Unit-typed, also tied by index:
     *   req<i>f_<flag>       — one per set flag: nullable, default, lazy, list, injected, provided,
     *                          scopeid, property
     *   req<i>sid_<name>     — @ScopeId name
     * Without them the consumer rebuilt every requirement with all flags false, so a parameter that
     * needs no provider (default, nullable, List, @InjectedParam, ...) became a hard one — false
     * KOIN-D001 — and a Lazy edge became a hard cycle edge — false KOIN-D004. A hint from an older
     * producer has none and decodes with all flags false, as before.
     * The @Property KEY is deliberately not carried: KOIN-P001 (@PropertyValue default) is a
     * same-module check and the consumer can't see the producer's @PropertyValue declarations, so
     * carrying it would turn a skip into a false P001 warning.
     *
     * All-or-nothing: if ANY requirement's type has no resolvable ClassId, this returns empty
     * (no `reqsEncoded` marker either) rather than encoding a partial list — a partial list marked
     * "encoded" would tell the consumer the requirements are complete when one is silently missing,
     * permanently hiding that dependency from cross-module validation. Mirrors how
     * KoinAnnotationProcessor's analogous funcreqs carrier aborts the whole hint on the same case.
     */
    private fun buildRequirementParams(function: IrSimpleFunction, requirements: List<Requirement>): List<IrValueParameter> {
        val resolved = mutableListOf<Pair<Requirement, IrClass>>()
        for (req in requirements) {
            val reqClassId = req.typeKey.classId ?: return emptyList()
            // A class off this classpath (re-relayed from 2+ hops) still has its id: keep it.
            val reqClass = hintClasses.classOrStub(reqClassId)
            resolved += req to reqClass
        }
        val unit = context.irBuiltIns.unitType
        val params = mutableListOf(newValueParameter(function, Name.identifier("reqsEncoded"), unit))
        resolved.forEachIndexed { index, (req, reqClass) ->
            params += newValueParameter(function, Name.identifier("req${index}_${req.paramName}"), reqClass.hintParameterType(context))
            for (flag in encodeRequirementFlags(req)) {
                params += newValueParameter(function, Name.identifier("req${index}f_$flag"), unit)
            }
            req.scopeIdName?.let {
                params += newValueParameter(function, Name.identifier("req${index}sid_${KoinPluginConstants.sanitizeQualifierName(it)}"), unit)
            }
            when (val qualifier = req.qualifier) {
                is QualifierValue.StringQualifier -> params += newValueParameter(
                    function,
                    Name.identifier("req${index}qn_${KoinPluginConstants.sanitizeQualifierName(qualifier.name)}"),
                    context.irBuiltIns.unitType
                )
                is QualifierValue.TypeQualifier -> params += newValueParameter(
                    function, Name.identifier("req${index}qt"), qualifier.irClass.hintParameterType(context)
                )
                null -> {}
            }
        }
        return params
    }

    private fun encodeRequirementFlags(req: Requirement): List<String> = buildList {
        if (req.isNullable) add("nullable")
        if (req.hasDefault) add("default")
        if (req.isLazy) add("lazy")
        if (req.isList) add("list")
        if (req.isInjectedParam) add("injected")
        if (req.isProvided) add("provided")
        if (req.isScopeId) add("scopeid")
        if (req.isProperty) add("property")
    }

    /** Unit-typed marker `module_<id with . → $>` — cross-module reachability, shared with [buildDslIncludesHintFunction]. */
    private fun buildModuleIdParam(function: IrSimpleFunction, moduleId: String): IrValueParameter =
        newValueParameter(
            function,
            Name.identifier("${KoinPluginConstants.DSL_MODULE_PARAM_PREFIX}${moduleId.replace('.', '$')}"),
            context.irBuiltIns.unitType
        )

    /** Encode qualifier the same way the annotation hints do: string qualifier as a Unit-typed
     *  marker name, type qualifier as a param typed with the qualifier class itself. */
    private fun buildQualifierParam(function: IrSimpleFunction, qualifier: QualifierValue?): IrValueParameter? = when (qualifier) {
        is QualifierValue.StringQualifier -> newValueParameter(
            function,
            Name.identifier("qualifier_${KoinPluginConstants.sanitizeQualifierName(qualifier.name)}"),
            context.irBuiltIns.unitType
        )
        is QualifierValue.TypeQualifier -> newValueParameter(
            function,
            Name.identifier("qualifierType"),
            qualifier.irClass.defaultType
        )
        null -> null
    }

    /**
     * Build the includes-edge hint for one module val — the DSL topology carrier.
     *
     * `module { includes(a, b) }` records its membership in a LAMBDA BODY, which never reaches the
     * ABI, so this re-exposes it as a declaration: `dslincludes_<flattened-owner-id>(module_<a>: Unit,
     * module_<b>: Unit)`. The owner id lives in the function NAME rather than a parameter — every
     * parameter here is `Unit`-typed, so two module vals with the same include count would otherwise
     * get an identical descriptor and clash on JVM, and hard-fail KLIB (native/wasm) serialization.
     *
     * Returns null when the module includes nothing — unless [emitWhenEmpty], the zero-parameter
     * keep-alive form that stops a now-empty module's hint file from orphaning (see the call site).
     */
    private fun buildDslIncludesHintFunction(
        ownerModuleId: String,
        includes: ModuleIncludes,
        emitWhenEmpty: Boolean = false,
    ): IrSimpleFunction? {
        val included = includes.edges.distinct()
        val annotationModules = includes.annotationModules.distinct()
        val alternatives = includes.alternatives
        // An incomplete module or a runtime choice MUST emit even with no edge — the markers are the payload.
        val hasEdges = included.isNotEmpty() || annotationModules.isNotEmpty()
        val hasPayload = hasEdges || includes.incomplete || alternatives != null
        if (!hasPayload && !emitWhenEmpty) return null

        val function = context.irFactory.createKoinHintFunction(
            name = Name.identifier(KoinPluginConstants.dslIncludesHintFunctionName(ownerModuleId)),
            returnType = context.irBuiltIns.unitType,
        )

        // One marker per included module, using the same `module_<id with . → $>` encoding the
        // definition hints use for modulePropertyId, so decoding is symmetric (buildModuleIdParam).
        // The incomplete marker means this module's own includes() had an unreadable argument, so
        // the edge list below is PARTIAL — without it the consumer would treat it as authoritative
        // and report everything beyond it unreachable (a false KOIN-D001/D002/W001).
        val markerNames = buildList {
            if (includes.incomplete) add(KoinPluginConstants.DSL_INCLUDES_INCOMPLETE_MARKER)
            for (module in annotationModules) {
                add(KoinPluginConstants.DSL_INCLUDES_ANNOTATION_MODULE_PREFIX + module.replace('.', '$'))
            }
            if (alternatives != null) {
                add(KoinPluginConstants.DSL_INCLUDES_ALTERNATIVES_MARKER)
                for (moduleId in alternatives.moduleIds) {
                    add(KoinPluginConstants.DSL_INCLUDES_ALTERNATIVE_PREFIX + moduleId.replace('.', '$'))
                }
                repeat(alternatives.inlineModules) { index ->
                    add(KoinPluginConstants.DSL_INCLUDES_INLINE_ALTERNATIVE_PREFIX + index)
                }
            }
        }
        val markerParams = markerNames.map { name ->
            newValueParameter(function, Name.identifier(name), context.irBuiltIns.unitType)
        }

        function.parameters = markerParams + included.map { includedId -> buildModuleIdParam(function, includedId) }

        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())
        // @Deprecated(HIDDEN) — same reason as the definition hints: keeps these out of ObjC export.
        function.addDeprecatedHiddenAnnotation(context)
        return function
    }

    /** Extract FIR module data from an IR class's metadata. */
    fun extractFirModuleData(irClass: IrClass): org.jetbrains.kotlin.fir.FirModuleData? {
        return when (val src = irClass.metadata) {
            is FirMetadataSource.Class -> src.fir.moduleData
            is FirMetadataSource.Function -> src.fir.moduleData
            is FirMetadataSource.File -> src.fir.moduleData
            else -> null
        }
    }

    private fun extractFirModuleDataFromModule(moduleFragment: IrModuleFragment): org.jetbrains.kotlin.fir.FirModuleData? {
        return moduleFragment.files.firstNotNullOfOrNull { file ->
            when (val meta = file.metadata) {
                is FirMetadataSource.File -> meta.fir.moduleData
                is FirMetadataSource.Class -> meta.fir.moduleData
                else -> null
            }
        }
    }

    /** Build a deterministic file name for a DSL hint function. */
    fun buildDslHintFileName(targetClassId: ClassId, hintName: Name): String {
        val parts = sequence {
            yieldAll(targetClassId.packageFqName.pathSegments().map { it.asString() })
            yield(targetClassId.shortClassName.asString())
            yield(hintName.asString())
        }
        val fileName = parts
            .map { segment -> segment.replaceFirstChar { it.uppercaseChar() } }
            .joinToString(separator = "")
            .replaceFirstChar { it.lowercaseChar() }
        return "$fileName.kt"
    }

    /**
     * Discover DSL definition types from hint functions in dependencies.
     * Queries dsl_single, dsl_factory, etc. hint functions and extracts
     * all provided types (concrete + bindings).
     *
     * Memoized: the underlying `referenceFunctions` scan is invariant within a single
     * compile, and both `validatePendingCallSites` (A4) and `validateCallSiteHintsFromDependencies`
     * (3.6) call this in the aggregator.
     */
    fun discoverDslDefinitionTypes(): Set<String> = cachedDslDefinitionTypes

    private val cachedDslDefinitionTypes: Set<String> by lazy {
        val types = mutableSetOf<String>()
        val hintsPackage = KoinModuleFirGenerator.HINTS_PACKAGE

        for (defType in KoinPluginConstants.ALL_DEFINITION_TYPES) {
            val functionName = KoinModuleFirGenerator.dslDefinitionHintFunctionName(defType)
            val hintFunctions = context.referenceFunctions(CallableId(hintsPackage, functionName))

            for (hintFuncSymbol in hintFunctions) {
                val hintFunc = hintFuncSymbol.owner
                if (hintFunc.isOwnRelay()) continue
                val params = hintFunc.regularParameters
                for (param in params) {
                    val paramClass = hintClasses.parameterClass(params, param) ?: continue
                    paramClass.fqNameWhenAvailable?.asString()?.let { types.add(it) }
                }
            }
        }

        if (types.isNotEmpty()) {
            KoinPluginLogger.debug { "  Discovered ${types.size} DSL definition types from dependency hints" }
        }

        types
    }

    /** This compilation's module graph, as published in the includes-edge hints. */
    data class ModuleTopology(
        val moduleIncludes: Map<String, List<String>> = emptyMap(),
        val allModuleIds: Set<String> = emptySet(),
        val modulesWithIncompleteIncludes: Set<String> = emptySet(),
        val moduleAlternatives: Map<String, ModuleChoice> = emptyMap(),
        val moduleDeclarationFiles: Map<String, String> = emptyMap(),
        val annotationModuleLoads: Map<String, List<String>> = emptyMap(),
    )

    /**
     * Edges a module declares, plus whether that list is known to be PARTIAL. [alternatives]: set
     * when the owner is a module function returning one of several modules chosen at runtime.
     * [annotationModules]: the `@Module` classes it loads through `X().module()`.
     */
    data class ModuleIncludes(
        val edges: List<String>,
        val incomplete: Boolean,
        val alternatives: ModuleChoice? = null,
        val annotationModules: List<String> = emptyList(),
    )

    /**
     * Read the `includes()` edges a module val declares, from its cross-module includes hint —
     * the decode half of the DSL topology carrier. [ownerModuleId] is already known to the caller
     * (from `modules(...)` at the entry point, or a previously-decoded edge), so the hint name is
     * reconstructed rather than enumerated.
     *
     * Returns empty when there is no hint (older producer, or a module that includes nothing) —
     * degrades to the pre-carrier behavior, so a missing hint can only cost reachability, never invent it.
     */
    fun discoverModuleIncludesFromHints(ownerModuleId: String): ModuleIncludes =
        cachedModuleIncludes.getOrPut(ownerModuleId) {
            val hintName = Name.identifier(KoinPluginConstants.dslIncludesHintFunctionName(ownerModuleId))
            val callableId = CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName)
            val prefix = KoinPluginConstants.DSL_MODULE_PARAM_PREFIX
            val params = context.referenceFunctions(callableId).map { it.owner }.filterNot { it.isOwnRelay() }
                .flatMap { it.regularParameters }
                .map { it.name.asString() }
            val edges = params.filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix).replace('$', '.') }
                .distinct()
            val incomplete = params.any { it == KoinPluginConstants.DSL_INCLUDES_INCOMPLETE_MARKER }
            val alternatives = if (KoinPluginConstants.DSL_INCLUDES_ALTERNATIVES_MARKER in params) {
                ModuleChoice(
                    moduleIds = params.filter { it.startsWith(KoinPluginConstants.DSL_INCLUDES_ALTERNATIVE_PREFIX) }
                        .map { it.removePrefix(KoinPluginConstants.DSL_INCLUDES_ALTERNATIVE_PREFIX).replace('$', '.') }
                        .distinct(),
                    // The same hint can be visible twice on a classpath: count distinct markers.
                    inlineModules = params
                        .filter { it.startsWith(KoinPluginConstants.DSL_INCLUDES_INLINE_ALTERNATIVE_PREFIX) }
                        .distinct().size,
                )
            } else {
                null
            }
            val annotationPrefix = KoinPluginConstants.DSL_INCLUDES_ANNOTATION_MODULE_PREFIX
            val annotationModules = params.filter { it.startsWith(annotationPrefix) }
                .map { it.removePrefix(annotationPrefix).replace('$', '.') }
                .distinct()
            if (edges.isNotEmpty() || incomplete) {
                KoinPluginLogger.debug {
                    "  includes (cross-module hint): $ownerModuleId -> $edges" +
                        if (incomplete) " (PARTIAL — producer could not read all arguments)" else ""
                }
            }
            ModuleIncludes(edges, incomplete, alternatives, annotationModules)
        }

    /** Memoized per owner id — `referenceFunctions` is invariant within a compile and the
     *  reachability walk can revisit the same module through several paths. */
    private val cachedModuleIncludes = mutableMapOf<String, ModuleIncludes>()

    /**
     * Discover DSL definitions from dependency hints as Definition objects.
     * Returns synthetic DslDef objects that serve as providers in graph validation.
     */
    fun discoverDslDefinitionsFromHints(): List<Definition.DslDef> {
        val definitions = mutableListOf<Definition.DslDef>()
        val hintsPackage = KoinModuleFirGenerator.HINTS_PACKAGE
        val defTypeMapping = mapOf(
            KoinPluginConstants.DEF_TYPE_SINGLE to DefinitionType.SINGLE,
            KoinPluginConstants.DEF_TYPE_FACTORY to DefinitionType.FACTORY,
            KoinPluginConstants.DEF_TYPE_SCOPED to DefinitionType.SCOPED,
            KoinPluginConstants.DEF_TYPE_VIEWMODEL to DefinitionType.VIEW_MODEL,
            KoinPluginConstants.DEF_TYPE_WORKER to DefinitionType.WORKER
        )

        for ((defTypeStr, defType) in defTypeMapping) {
            val functionName = KoinModuleFirGenerator.dslDefinitionHintFunctionName(defTypeStr)
            val hintFunctions = context.referenceFunctions(CallableId(hintsPackage, functionName))

            for (hintFuncSymbol in hintFunctions) {
                val hintFunc = hintFuncSymbol.owner
                if (hintFunc.isOwnRelay()) continue
                val params = hintFunc.regularParameters
                if (params.isEmpty()) continue

                // First param is the concrete type, remaining are bindings (name-prefixed
                // "binding$i" — see buildBindingParams). Deliberately an ALLOW-list, not a deny-list
                // of the other known param kinds: a consumer built before some future param kind is
                // added must still parse correctly, treating anything it doesn't recognize as "not a
                // binding" rather than misreading it as one. This bit a real case once already: a
                // consumer on a plugin older than the req$i requirement params (below) had no reason
                // to exclude them, so it silently misread each dependency as an extra binding —
                // definitions appeared to PROVIDE their own dependencies, masking a real missing one.
                val targetClass = hintClasses.parameterClass(params, params[0]) ?: continue
                val modulePrefix = KoinPluginConstants.DSL_MODULE_PARAM_PREFIX
                val qualifierPrefix = "qualifier_"
                val bindings = params.drop(1)
                    .filter { it.name.asString().startsWith("binding") }
                    .mapNotNull { param -> hintClasses.parameterClass(params, param) }
                val modulePropertyId = params
                    .firstOrNull { it.name.asString().startsWith(modulePrefix) }
                    ?.name?.asString()
                    ?.removePrefix(modulePrefix)
                    ?.replace('$', '.')
                val providerOnly = params.any { it.name.asString() == "providerOnly" }
                // Absent: in a scope block, or a producer older than the marker. Both mean "not known root".
                val declaredAtRoot = if (params.any { it.name.asString() == ROOT_MARKER }) true else null
                // Decode qualifier: string qualifier (qualifier_<name>) or type qualifier (qualifierType with class type)
                val stringQualifierParam = params.firstOrNull { it.name.asString().startsWith(qualifierPrefix) }
                val typeQualifierParam = params.firstOrNull { it.name.asString() == "qualifierType" }
                val qualifier = when {
                    stringQualifierParam != null -> QualifierValue.StringQualifier(
                        KoinPluginConstants.unsanitizeQualifierName(stringQualifierParam.name.asString().removePrefix(qualifierPrefix))
                    )
                    typeQualifierParam != null -> {
                        val qualifierClass = hintClasses.parameterClass(params, typeQualifierParam)
                        qualifierClass?.let { QualifierValue.TypeQualifier(it) }
                    }
                    else -> null
                }

                // Prefer the REAL requirement types the producer encoded (see buildRequirementParams)
                // over guessing from targetClass's constructor. Falls back to the guess only for a
                // hint from a producer module not yet rebuilt with this fix.
                val reqsEncoded = params.any { it.name.asString() == "reqsEncoded" }
                val requirements = if (reqsEncoded) {
                    // Qualifier companions, keyed by the index of the req<i>_ param they belong to.
                    val stringReqQualifiers: Map<Int, QualifierValue> = params.mapNotNull { param ->
                        val m = REQ_STRING_QUALIFIER.matchEntire(param.name.asString()) ?: return@mapNotNull null
                        m.groupValues[1].toInt() to QualifierValue.StringQualifier(
                            KoinPluginConstants.unsanitizeQualifierName(m.groupValues[2])
                        )
                    }.toMap()
                    val typeReqQualifiers: Map<Int, QualifierValue> = params.mapNotNull { param ->
                        val m = REQ_TYPE_QUALIFIER.matchEntire(param.name.asString()) ?: return@mapNotNull null
                        val qClass = hintClasses.parameterClass(params, param) ?: return@mapNotNull null
                        m.groupValues[1].toInt() to QualifierValue.TypeQualifier(qClass)
                    }.toMap()
                    val reqQualifiers = stringReqQualifiers + typeReqQualifiers
                    // Per-parameter flags (absent on a hint from an older producer → all false).
                    val reqFlags: Map<Int, Set<String>> = params.mapNotNull { param ->
                        val m = REQ_FLAG.matchEntire(param.name.asString()) ?: return@mapNotNull null
                        m.groupValues[1].toInt() to m.groupValues[2]
                    }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
                    val scopeIdNames: Map<Int, String> = params.mapNotNull { param ->
                        val m = REQ_SCOPE_ID.matchEntire(param.name.asString()) ?: return@mapNotNull null
                        m.groupValues[1].toInt() to KoinPluginConstants.unsanitizeQualifierName(m.groupValues[2])
                    }.toMap()

                    params.mapNotNull { param ->
                        val m = REQ_PARAM_NAME.matchEntire(param.name.asString()) ?: return@mapNotNull null
                        val index = m.groupValues[1].toInt()
                        val paramName = m.groupValues[2]
                        val reqClass = hintClasses.parameterClass(params, param) ?: return@mapNotNull null
                        val flags = reqFlags[index].orEmpty()
                        Requirement(
                            typeKey = TypeKey(ParameterAnalyzer.classIdFromIrClass(reqClass), reqClass.fqNameWhenAvailable),
                            paramName = paramName,
                            isNullable = "nullable" in flags,
                            hasDefault = "default" in flags,
                            isInjectedParam = "injected" in flags,
                            isProvided = "provided" in flags,
                            isScopeId = "scopeid" in flags,
                            scopeIdName = scopeIdNames[index],
                            isLazy = "lazy" in flags,
                            isList = "list" in flags,
                            isProperty = "property" in flags,
                            propertyKey = null, // not carried — see buildRequirementParams
                            qualifier = reqQualifiers[index]
                        )
                    }
                } else {
                    parameterAnalyzer?.requirementsForDslDefinition(targetClass, providerOnly).orEmpty()
                }

                definitions.add(Definition.DslDef(
                    irClass = targetClass,
                    definitionType = defType,
                    bindings = bindings,
                    modulePropertyId = modulePropertyId,
                    providerOnly = providerOnly,
                    qualifier = qualifier,
                    declaredAtRoot = declaredAtRoot,
                ).also { def ->
                    def.requirements = requirements
                    def.origin = SourceOrigin.of(targetClass)
                })
            }
        }

        // Dedupe: [relayIncludedDefinitionHints] re-publishes a far module's own hints under THIS
        // compilation's output so a reader one hop further away can see them — but when the far
        // module is ALSO directly classpath-visible (e.g. it's a direct Gradle dependency, not
        // genuinely 2+ hops from here), both the original hint AND the relay resolve in this same
        // scan, surfacing the identical definition twice and double-reporting every diagnostic
        // against it. Keyed on (module, type, definition kind, qualifier, bindings, providerOnly, root) —
        // an exact match on all of these can only be the same source definition seen twice, never two
        // distinct real definitions.
        val deduped = definitions.distinctBy { def ->
            val bindingsKey = def.bindings.mapNotNull { it.fqNameWhenAvailable?.asString() }.sorted()
            listOf(
                def.modulePropertyId ?: "",
                def.irClass.fqNameWhenAvailable?.asString() ?: "",
                def.definitionType,
                def.providerOnly,
                def.declaredAtRoot,
                def.qualifier,
                bindingsKey,
            )
        }

        if (deduped.isNotEmpty()) {
            KoinPluginLogger.debug { "  Discovered ${deduped.size} DSL definitions from dependency hints" }
        }

        return deduped
    }

    /** Compilation-wide dedupe for [relayDslDefinitionHints] — see its kdoc. */
    private val relayedDslModuleIds = mutableSetOf<String>()

    /** Decoded once per compilation: the relay walk reads it once per far module. */
    private val dependencyDslDefinitions: List<Definition.DslDef> by lazy { discoverDslDefinitionsFromHints() }

    /** Null without a Gradle module id (tests, bare CLI): no incremental output to read back there. */
    private val ownRelayMarkerName: Name? by lazy {
        KoinPluginLogger.moduleId?.let {
            Name.identifier(KoinPluginConstants.RELAYED_BY_PREFIX + KoinPluginConstants.sanitizeQualifierName(it))
        }
    }

    /** A hint this module relayed in an earlier incremental round: stale input, never a source. */
    private fun IrSimpleFunction.isOwnRelay(): Boolean =
        ownRelayMarkerName?.let { marker -> regularParameters.any { it.name == marker } } ?: false

    /**
     * Relay a DEPENDENCY module's own hints — its `dsl_single`/`dsl_factory`/etc. definitions and its
     * `dslincludes_*` edges, visible only via THIS compilation's OWN classpath — under
     * [includedModuleId], so a reader one hop further away (whose classpath doesn't reach
     * [includedModuleId] directly) can still discover them.
     *
     * Both kinds are ordinary declarations compiled into `a`'s OWN output: a reader 2+ implementation
     * hops from `a` never has it on its classpath. Without the definitions it finds nothing there;
     * without the edges it sees the definitions of modules `a` includes but can't reach them, and
     * reports them unloaded. Every relayed hint is marked `relayedby_<module>`, so this
     * module ignores its own earlier relays that incremental compilation keeps on its classpath. Same
     * root cause and fix shape as
     * `KoinAnnotationProcessor.relayIncludedModuleHints` / `relayConfigurationHints`: an intermediate
     * module that CAN see `a` directly (it's on ITS classpath) re-publishes `a`'s hints under its own
     * compiled output.
     *
     * Deduped compilation-wide by [includedModuleId] — two local modules both including the same far
     * module only relay it once. Returns the built hint functions unparented; the caller batches them
     * into one file (see [relayIncludedDefinitionHints]).
     */
    private fun relayDslDefinitionHints(includedModuleId: String): List<IrSimpleFunction> {
        if (!relayedDslModuleIds.add(includedModuleId)) return emptyList()
        val defs = dependencyDslDefinitions.filter { it.modulePropertyId == includedModuleId }
        val hints = defs.mapNotNull { buildDslHintFunction(it)?.eraseTypesThisModuleCannotName(context) }
            .toMutableList()
        // Its includes() edges too: without them a reader 2+ hops away sees the definitions of the
        // modules it includes but can't reach them, and reports them unloaded.
        buildDslIncludesHintFunction(includedModuleId, discoverModuleIncludesFromHints(includedModuleId))
            ?.let { hints += it }
        ownRelayMarkerName?.let { marker ->
            for (hint in hints) hint.parameters += newValueParameter(hint, marker, context.irBuiltIns.unitType)
        }
        if (hints.isNotEmpty()) {
            KoinPluginLogger.debug {
                "  + relayed ${hints.size} DSL hint(s) (definitions + includes edges) from classpath-invisible " +
                    "include $includedModuleId"
            }
        }
        return hints
    }

    /**
     * Relay DSL definition hints for every module — LOCAL or not — reachable from a local `includes()`
     * edge through a chain of non-local (dependency) modules. See [relayDslDefinitionHints] for why a
     * single non-local module needs relaying at all.
     *
     * Walks the FULL transitive closure, not just the immediate edge: a pure aggregator module (e.g.
     * `fun repositoryModule() = module { includes(a); includes(b) }`, zero definitions of its own) is
     * itself a genuine non-local include, so relaying only ITS OWN (empty) defs is a no-op — the real
     * providers sit one level further inside `a`/`b`, invisible to a one-hop relay. Real-world example
     * that motivated this: `batchKoinModule() -> repositoryModule() -> sharedRepositoriesModule()`,
     * three Gradle modules, the middle one a bare relay with no definitions of its own. Mirrors
     * [org.koin.compiler.plugin.ir.CallSiteValidator.computeReachableModules]'s BFS, using the same
     * cross-module includes-edge hint ([discoverModuleIncludesFromHints]) to walk past modules this
     * compilation cannot see the source of.
     *
     * A no-op when every included module is local (its own hints are already generated by
     * [generateDslDefinitionHints]) or when nothing relays.
     */
    fun relayIncludedDefinitionHints(
        moduleFragment: IrModuleFragment,
        moduleIncludes: Map<String, List<String>>,
        localModuleIds: Set<String>,
    ) {
        val farIncludedIds = mutableSetOf<String>()
        val queue = ArrayDeque(moduleIncludes.values.flatten().distinct())
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id in localModuleIds) continue
            if (!farIncludedIds.add(id)) continue
            val edges = discoverModuleIncludesFromHints(id).edges
            for (edge in edges) if (edge !in farIncludedIds) queue.add(edge)
        }
        if (farIncludedIds.isEmpty()) return
        val hints = farIncludedIds.flatMap { relayDslDefinitionHints(it) }.toMutableList()
        if (hints.isEmpty()) return

        val firModuleData = extractFirModuleDataFromModule(moduleFragment)
        if (firModuleData == null) {
            KoinPluginLogger.debug { "  WARN: relayIncludedDefinitionHints: no FIR module data, skipping ${hints.size} hint(s)" }
            return
        }
        val basePath = moduleFragment.files.minByOrNull { it.fileEntry.name }?.fileEntry?.name ?: "/synthetic"
        val fileName = HintFileNaming.fileName("koin_dsl_hints_relay_", KoinPluginLogger.moduleId)
        // Relayed from dependencies, not from basePath's source: not source-backed (see addHintFunctions).
        addHintFunctions(context, moduleFragment, hints, firModuleData, basePath, fileName, sourceBacked = false)
        KoinPluginLogger.debug {
            "  Relayed ${hints.size} DSL definition hint(s) from classpath-invisible includes: $farIncludedIds"
        }
    }
}
