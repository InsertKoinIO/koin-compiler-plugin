package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.DeprecatedForRemovalCompilerApi
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.fir.backend.FirMetadataSource
import org.jetbrains.kotlin.ir.UNDEFINED_OFFSET
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.symbols.IrClassSymbol
import org.jetbrains.kotlin.ir.symbols.impl.IrValueParameterSymbolImpl
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.types.classFqName
import org.jetbrains.kotlin.ir.types.classifierOrNull
import org.jetbrains.kotlin.ir.util.*
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginConstants
import org.koin.compiler.plugin.KoinPluginLogger
import org.koin.compiler.plugin.ProvidedTypeRegistry
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

/** FqNames a definition provides — its own type plus every explicit binding. */
private fun Definition.providedTypeNames(): List<String> = buildList {
    returnTypeClass.fqNameWhenAvailable?.asString()?.let { add(it) }
    for (binding in bindings) {
        binding.fqNameWhenAvailable?.asString()?.let { add(it) }
    }
}

// Root providers for a typed entry point: kinds a `scope { }` block cannot hold, plus a factory whose
// hint says it was declared outside one (#143). viewModel waits for harness coverage; scoped never.
private val ROOT_SCOPE_ONLY_TYPES = setOf(DefinitionType.SINGLE, DefinitionType.WORKER)
private val ROOT_WHEN_DECLARED_SO_TYPES = setOf(DefinitionType.FACTORY)

private fun Definition.DslDef.isRootProvider(): Boolean =
    definitionType in ROOT_SCOPE_ONLY_TYPES || (definitionType in ROOT_WHEN_DECLARED_SO_TYPES && declaredAtRoot == true)

@OptIn(DeprecatedForRemovalCompilerApi::class)
class CallSiteValidator(private val context: IrPluginContext) {

    /**
     * Types that ONLY an unreachable DSL module provides, published by the DSL-graph pass
     * (Phase 3.1) for the call-site pass (Phase 3.5) that runs after it.
     *
     * Without this, call-site validation built its universe from every definition DECLARED in the
     * compilation, so `get<T>()` could resolve against a module nobody loads — KOIN-W001 says
     * unreachable, the call site says OK, build green, crash at runtime.
     *
     * Only types with NO reachable provider land here, so subtracting them can never hide a type
     * something else supplies. Stays empty whenever reachability is unknown (leaf module, no entry
     * point), keeping those compiles exactly as permissive as before.
     */
    private var unreachableOnlyTypes: Set<String> = emptySet()

    /** The module whose partial edge set made the loaded set unknown, for KOIN-W003's label. */
    private var incompleteModuleReached: String? = null

    /** The module whose includes() first reached each non-root loaded module, for KOIN-D001's "loaded by:". */
    private val includedBy = mutableMapOf<String, String>()

    /** Set by [validateDslDefinitionGraph] on KOIN-W003; makes [validatePendingCallSites] defer instead of hard KOIN-D002. */
    private var topologyUnverifiable: Boolean = false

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
     * A4: Validate pending call-site resolutions against the assembled graph.
     * Simple loop -- no tree walk needed.
     *
     * When a call site can't be resolved locally and no full graph is available,
     * a call-site hint is generated instead of an error. The app module (which has
     * the full graph) will discover and validate these hints in Phase 3.6.
     */
    fun validatePendingCallSites(
        moduleFragment: IrModuleFragment,
        callSites: List<PendingCallSiteValidation>,
        assembledGraphTypes: Set<String>,
        dslDefinitions: List<Definition>,
        annotationProcessor: KoinAnnotationProcessor?,
        dslHintGenerator: DslHintGenerator,
        injectedParamHints: InjectedParamHintGenerator? = null,
        // No Koin entry point anywhere in this compilation ⇒ no assembled graph exists to judge an
        // unresolved call site against — KOIN-D002 requires one (generation only otherwise, see
        // CompileSafetyValidator's class doc). Defaults to true so existing callers/tests that
        // don't pass it keep today's behavior.
        hasKoinEntryPoint: Boolean = true,
        globalContextBuiltHere: Boolean = true,
        loadedAnnotationModules: LoadedAnnotationModules = LoadedAnnotationModules.none(),
    ) {
        val hasFullGraph = assembledGraphTypes.isNotEmpty()

        // #58: a call site whose Koin doesn't come from a graph this compilation builds is never
        // judged here. Those that would have been KOIN-D002 are disclosed by one KOIN-W009 instead.
        // Known limit: a judged call site is still checked against every graph of the compilation.
        fun judgedHere(callSite: PendingCallSiteValidation) = !hasKoinEntryPoint || when (callSite.receiver) {
            CallSiteReceiver.GRAPH_BOUND -> true
            CallSiteReceiver.GLOBAL -> globalContextBuiltHere
            CallSiteReceiver.FOREIGN -> false
        }
        val notValidatedHere = mutableListOf<PendingCallSiteValidation>()
        // #121: an activity-scoped ViewModel is only reused if some call site created it with parametersOf.
        val createdWithParameters = callSites.filter { it.hasParametersLambda }.mapTo(mutableSetOf()) { it.targetFqName }

        // Discover DSL definitions from dependency hints (cross-module DSL discovery).
        // Always merge: A3's assembled graph only contains @Module classes' definitions, not
        // DSL definitions loaded via `modules(dslModule)` from upstream modules. The hints
        // generated at Phase 2.5 in upstream compiles cover that gap (e.g. typed
        // `startKoin<MyApp>() { modules(dslModule) }` where dslModule lives in another source set).
        val dslHintTypes = dslHintGenerator.discoverDslDefinitionTypes()

        // A type nobody provides may come from a loaded @Module this classpath can't see (KOIN-W008).
        val hiddenDefinitions = hasKoinEntryPoint && !loadedAnnotationModules.isComplete
        val graphUnverifiable = topologyUnverifiable || hiddenDefinitions

        // Build the set of all known provided types
        val allKnownTypes = buildSet {
            addAll(assembledGraphTypes)
            addAll(dslHintTypes)
            // Add DSL definition types + bindings
            for (def in dslDefinitions) addAll(def.providedTypeNames())
            // With no entry point here nothing is loaded yet: the module that starts Koin judges.
            if (hasKoinEntryPoint) {
                for (def in loadedAnnotationModules.definitions) addAll(def.providedTypeNames())
            }
            // When no startKoin/koinConfiguration in this compilation unit,
            // fall back to annotation definitions as known types
            if (!hasFullGraph && annotationProcessor != null) {
                for (def in annotationProcessor.getAllKnownDefinitions()) addAll(def.providedTypeNames())
            }
            // Declared is not the same as loaded. Drop the types only an UNREACHABLE module provides
            // (see [unreachableOnlyTypes]) — otherwise a `get<T>()` resolves against a module that
            // never reaches the entry point and the failure is deferred to runtime. Empty whenever
            // reachability is unknown, so leaf compiles keep resolving exactly as before.
            removeAll(unreachableOnlyTypes)
        }

        // Also check for definition annotations on the target class (heuristic when no graph)
        val definitionAnnotationFqNames: Set<String> by lazy {
            (org.koin.compiler.plugin.KoinAnnotationFqNames.KOIN_DEFINITION_ANNOTATIONS.map { it.asString() } +
                org.koin.compiler.plugin.KoinAnnotationFqNames.JAKARTA_SINGLETON.asString() +
                org.koin.compiler.plugin.KoinAnnotationFqNames.JAVAX_SINGLETON.asString()).toSet()
        }

        // Collect unresolved call sites for deferred validation via hints
        val unresolvedCallSites = mutableListOf<PendingCallSiteValidation>()

        for (callSite in callSites) {
            // Skip @Provided types
            if (ProvidedTypeRegistry.isProvided(callSite.targetFqName)) {
                KoinPluginLogger.debug { "A4: Skip ${callSite.targetFqName} (@Provided)" }
                continue
            }

            // Skip whitelisted framework types
            if (BindingRegistry.isWhitelistedType(callSite.targetFqName)) {
                KoinPluginLogger.debug { "A4: Skip ${callSite.targetFqName} (framework whitelist)" }
                continue
            }

            val judged = judgedHere(callSite)

            // Check assembled graph + DSL definitions + DSL hints
            if (callSite.targetFqName in allKnownTypes) {
                KoinPluginLogger.debug { "A4: OK ${callSite.callFunctionName}<${callSite.targetFqName}>() — found in graph" }
                if (injectedParamHints != null) validateInjectedParamShapeAtCallSite(callSite, injectedParamHints, createdWithParameters)
                continue
            }

            // Heuristic: check if the class has a definition annotation (for cross-module scenarios)
            if (!hasFullGraph) {
                val hasAnnotation = callSite.targetClass.annotations.any { annotation ->
                    @Suppress("DEPRECATION")
                    annotation.type.classFqName?.asString() in definitionAnnotationFqNames
                }
                if (hasAnnotation) {
                    KoinPluginLogger.debug { "A4: OK ${callSite.callFunctionName}<${callSite.targetFqName}>() — has definition annotation" }
                    if (injectedParamHints != null) validateInjectedParamShapeAtCallSite(callSite, injectedParamHints, createdWithParameters)
                    continue
                }
            }

            // Not resolved locally
            if (!hasFullGraph || graphUnverifiable || !judged) {
                // Defer external types (from dependency JARs) — they may be defined in a downstream
                // module. Also defer when this compilation has no Koin entry point at all: a leaf
                // has no assembled graph to judge a local type against either, so treat it the same
                // as external (generation only — see CompileSafetyValidator's class doc). Only a
                // local type in a compilation that DOES own an entry point (dynamic modules, an
                // incomplete graph, etc.) still errors immediately below.
                // A local class / anonymous object is never deferred: no other module can provide it,
                // and it can't be written into a hint (#101) — KOIN-D002 right here instead.
                val isExternalType = callSite.targetClass.origin == IrDeclarationOrigin.IR_EXTERNAL_DECLARATION_STUB
                val isNameable = callSite.targetClass.isNameableCrossModule()
                val isDeferrable = isNameable && (!hasFullGraph || graphUnverifiable) &&
                    (isExternalType || dslDefinitions.isEmpty() || !hasKoinEntryPoint || graphUnverifiable)
                if (isDeferrable) {
                    // An unreadable topology already has its own disclosure (KOIN-W003).
                    if (hiddenDefinitions && judged && !topologyUnverifiable) loadedAnnotationModules.discloseHidden()
                    unresolvedCallSites.add(callSite)
                    if (injectedParamHints != null) validateInjectedParamShapeAtCallSite(callSite, injectedParamHints, createdWithParameters)
                    KoinPluginLogger.debug { "A4: Deferred ${callSite.callFunctionName}<${callSite.targetFqName}>() — will generate call-site hint (external=$isExternalType, hasEntryPoint=$hasKoinEntryPoint, topologyUnverifiable=$topologyUnverifiable)" }
                    continue
                }
                if (isNameable && !judged) {
                    notValidatedHere.add(callSite)
                    if (injectedParamHints != null) validateInjectedParamShapeAtCallSite(callSite, injectedParamHints, createdWithParameters)
                    KoinPluginLogger.debug { "A4: Not validated ${callSite.callFunctionName}<${callSite.targetFqName}>() — receiver ${callSite.receiver}, graph not visible here" }
                    continue
                }
            }

            // Report error — full graph available (or local type with local definitions), and this
            // compilation owns a Koin entry point to judge against. No shape check here — a call
            // site already getting KOIN-D002 doesn't need a second, compounding diagnostic.
            KoinPluginLogger.report(
                KoinDiagnostic.MissingCallSite(
                    type = callSite.targetFqName,
                    callFn = callSite.callFunctionName,
                ),
                callSite.filePath, callSite.line, callSite.column
            )
        }

        val untraced = notValidatedHere.distinctBy { Triple(it.filePath, it.line, it.column) }
        untraced.firstOrNull()?.let { first ->
            KoinPluginLogger.report(
                KoinDiagnostic.UntracedCallSites(
                    count = untraced.size,
                    first = "${first.callFunctionName}<${first.targetFqName.substringAfterLast('.')}>()",
                ),
                first.filePath, first.line, first.column
            )
        }

        // Generate call-site hints for unresolved types (deferred validation)
        if (unresolvedCallSites.isNotEmpty()) {
            KoinPluginLogger.debug { "Phase 3.5: Generating ${unresolvedCallSites.size} call-site hints for deferred validation" }
            generateCallSiteHints(moduleFragment, unresolvedCallSites)
        }
    }

    /**
     * Generate call-site hint functions for deferred cross-module validation.
     * Each unresolved call site type gets a `callsite(required: TargetType)` hint function
     * in org.koin.plugin.hints. The app module discovers and validates these in Phase 3.6.
     */
    fun generateCallSiteHints(
        moduleFragment: IrModuleFragment,
        unresolvedCallSites: List<PendingCallSiteValidation>
    ) {
        val hintName = Name.identifier(KoinPluginConstants.CALLSITE_HINT_NAME)

        // Get FIR module data from current module (not from target class which may be external)
        val firModuleData = moduleFragment.files.firstNotNullOfOrNull { file ->
            when (val meta = file.metadata) {
                is FirMetadataSource.File -> meta.fir.moduleData
                is FirMetadataSource.Class -> meta.fir.moduleData
                else -> null
            }
        }
        if (firModuleData == null) {
            KoinPluginLogger.debug { "  WARN: No FIR module data available, skipping call-site hint generation" }
            return
        }

        // Deduplicate by target FQ name
        val uniqueCallSites = unresolvedCallSites.distinctBy { it.targetFqName }

        for (callSite in uniqueCallSites) {
            val targetClass = callSite.targetClass

            // Build the IR function
            val function = context.irFactory.createKoinHintFunction(
                name = hintName,
                returnType = context.irBuiltIns.unitType,
            )

            // Add parameter with the required type (erased to raw form for generics — see #18)
            val requiredParam = newValueParameter(function, Name.identifier("required"), targetClass.hintParameterType(context))

            // Carry enough for a clear KOIN-D003 at the consumer (this call site is in a dependency
            // module, so the app can't see its IR expression — only this hint). Encoded as Unit-typed
            // marker params, name-encoded like the DSL module / qualifier markers:
            //   fn_<callFunctionName>       — the resolver (e.g. koinViewModel) → "resolved by: koinViewModel<T>()"
            //   mod_<sanitized-moduleId>    — the dependency's Gradle module id (:feature:home), when known
            fun marker(markerName: String) = newValueParameter(function, Name.identifier(markerName), context.irBuiltIns.unitType)

            // Everything below is emitted ONLY in a real Gradle build (koin.moduleId set); golden/CLI
            // compiles have no moduleId, so the `callsite` hint keeps just `required` there — nothing
            // machine-specific reaches an IR-dump golden. In a real build we carry:
            //   mod_<moduleId>          → names the dependency module in the D003 message.
            //   abs_<path>/line_/col_   → the call site's absolute location, passed to report() so
            //                             Android Studio renders a clickable prefix like the local
            //                             KOIN-D002 (the app can't see the dependency's call site
            //                             otherwise — only this hint; the abs path is valid on disk
            //                             here, same machine).
            val markerParams = buildList {
                add(requiredParam)
                KoinPluginLogger.moduleId?.takeIf { it.isNotBlank() }?.let { moduleId ->
                    add(marker("mod_${KoinPluginConstants.sanitizeQualifierName(moduleId)}"))
                    callSite.filePath?.takeIf { it.isNotBlank() }?.let { fullPath ->
                        add(marker("abs_${KoinPluginConstants.sanitizeQualifierName(fullPath)}"))
                        add(marker("line_${callSite.line}"))
                        add(marker("col_${callSite.column}"))
                    }
                }
            }
            function.parameters = markerParams

            // Empty body (stub — hint functions are never called)
            function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())

            // Mark as @Deprecated(HIDDEN) to prevent ObjC export crashes on Native targets
            function.addDeprecatedHiddenAnnotation(context)

            // Deterministic file name, module-disambiguated (issue #20) and Gradle-module +
            // KMP-target + target-FQN collision-resistant (#75) — see HintFileNaming.
            val fileName = HintFileNaming.fileName(
                "callsite_", KoinPluginLogger.moduleId, firModuleData.name.asString(), callSite.targetFqName,
            )

            // Stable path next to the call site (issue #32). Not source-backed: one target's call
            // sites can span several files, so no single file produces this hint.
            val basePath = callSite.filePath
                ?: moduleFragment.files.minByOrNull { it.fileEntry.name }?.fileEntry?.name
                ?: "/synthetic"
            addHintFunctions(
                context,
                moduleFragment,
                listOf(function),
                firModuleData,
                basePath,
                fileName,
                sourceBacked = false,
            )

            KoinPluginLogger.debug { "  Generated call-site hint: callsite(${callSite.targetFqName})" }
        }
    }

    /**
     * Phase 3.6: Discover call-site hints from dependency modules and validate them
     * against all known definitions (assembled graph + local DSL + dependency DSL hints).
     *
     * Call-site hints are generated by feature modules that couldn't resolve call sites locally.
     * The module with the full graph (or with all definitions visible) validates them here.
     */
    fun validateCallSiteHintsFromDependencies(
        assembledGraphTypes: Set<String>,
        dslDefinitions: List<Definition>,
        annotationProcessor: KoinAnnotationProcessor?,
        dslHintGenerator: DslHintGenerator,
        loadedAnnotationModules: LoadedAnnotationModules = LoadedAnnotationModules.none(),
    ) {
        val hintsPackage = KoinModuleFirGenerator.HINTS_PACKAGE
        val hintFunctionName = Name.identifier(KoinPluginConstants.CALLSITE_HINT_NAME)

        val hintFunctions = context.referenceFunctions(CallableId(hintsPackage, hintFunctionName))
        if (hintFunctions.isEmpty()) return

        // Build the set of all known provided types
        val allKnownTypes = buildSet {
            addAll(assembledGraphTypes)
            // Add DSL definition hints from dependencies
            addAll(dslHintGenerator.discoverDslDefinitionTypes())
            // Add local DSL definitions and annotation definitions
            val annotationDefinitions = annotationProcessor?.getAllKnownDefinitions().orEmpty()
            for (def in dslDefinitions + loadedAnnotationModules.definitions + annotationDefinitions) {
                addAll(def.providedTypeNames())
            }
        }

        KoinPluginLogger.debug { "Phase 3.6: Validating ${hintFunctions.count()} call-site hints from dependencies (known types: ${allKnownTypes.size})" }

        for (hintFuncSymbol in hintFunctions) {
            val hintFunc = hintFuncSymbol.owner
            val param = hintFunc.regularParameters.firstOrNull() ?: continue
            val targetClass = (param.type.classifierOrNull as? IrClassSymbol)?.owner ?: continue
            val targetFqName = targetClass.fqNameWhenAvailable?.asString() ?: continue

            // Skip @Provided types
            if (ProvidedTypeRegistry.isProvided(targetFqName)) {
                KoinPluginLogger.debug { "A4-deferred: Skip $targetFqName (@Provided)" }
                continue
            }

            // Skip whitelisted framework types
            if (BindingRegistry.isWhitelistedType(targetFqName)) {
                KoinPluginLogger.debug { "A4-deferred: Skip $targetFqName (framework whitelist)" }
                continue
            }

            if (targetFqName in allKnownTypes) {
                KoinPluginLogger.debug { "A4-deferred: OK callsite<$targetFqName> — found in known definitions" }
                continue
            }

            // It may come from a loaded @Module this classpath can't see.
            if (loadedAnnotationModules.discloseHidden()) continue

            // Try to extract file info from the hint function's parent IrFile
            val hintFilePath = (hintFunc.parent as? IrFile)?.fileEntry?.name
            val hintLine = if (hintFunc.startOffset != UNDEFINED_OFFSET) {
                (hintFunc.parent as? IrFile)?.fileEntry?.getLineNumber(hintFunc.startOffset)?.plus(1) ?: 0
            } else 0
            val hintColumn = if (hintFunc.startOffset != UNDEFINED_OFFSET) {
                (hintFunc.parent as? IrFile)?.fileEntry?.getColumnNumber(hintFunc.startOffset)?.plus(1) ?: 0
            } else 0

            // Decode the markers the producer encoded (see generateCallSiteHints) so the cross-module
            // D003 is as actionable as the local D002: resolver fn, dependency module, and the ORIGINAL
            // call-site location (for the clickable file:line:col prefix).
            var callModule: String? = null
            var origAbsPath: String? = null
            var origLine: Int? = null
            var origCol: Int? = null
            for (p in hintFunc.regularParameters) {
                val n = p.name.asString()
                when {
                    n.startsWith("mod_") -> callModule = KoinPluginConstants.unsanitizeQualifierName(n.removePrefix("mod_"))
                    n.startsWith("abs_") -> origAbsPath = KoinPluginConstants.unsanitizeQualifierName(n.removePrefix("abs_"))
                    n.startsWith("line_") -> origLine = n.removePrefix("line_").toIntOrNull()
                    n.startsWith("col_") -> origCol = n.removePrefix("col_").toIntOrNull()
                }
            }

            // Real Gradle build carried the call site's absolute path → pass it as the source location
            // so Android Studio renders a clickable `file://…:line:col` prefix at the real call site,
            // like the local KOIN-D002. Otherwise fall back to the hint file's location.
            KoinPluginLogger.report(
                KoinDiagnostic.MissingCallSiteDeferred(type = targetFqName, module = callModule),
                origAbsPath ?: hintFilePath,
                if (origAbsPath != null) (origLine ?: hintLine) else hintLine,
                if (origAbsPath != null) (origCol ?: hintColumn) else hintColumn,
            )
        }
    }

    /**
     * Phase 3.1: DSL-only A3 validation.
     * Validates constructor parameters of local DSL definitions against all known definitions
     * (local DSL + dependency DSL hints + annotation definitions).
     * This runs when there's no startKoin<T>() / @KoinApplication (which would trigger the full A3).
     */
    fun validateDslDefinitionGraph(
        dslDefinitions: List<Definition.DslDef>,
        annotationProcessor: KoinAnnotationProcessor?,
        safetyValidator: CompileSafetyValidator,
        dslHintGenerator: DslHintGenerator,
        startKoinModules: List<String> = emptyList(),
        moduleIncludes: Map<String, List<String>> = emptyMap(),
        entryModulesIncomplete: Boolean = false,
        entryModulesIncompleteOrigin: SourceOrigin? = null,
        modulesWithIncompleteIncludes: Set<String> = emptySet(),
        ownsAuthoritativeGraph: Boolean = true,
        entryModuleOrigins: Map<String, SourceOrigin> = emptyMap(),
        entryModulesUnreadable: UnreadableModuleArgument? = null,
        incompleteIncludesArguments: Map<String, UnreadableModuleArgument> = emptyMap(),
        moduleDeclarationOrigins: Map<String, SourceOrigin> = emptyMap(),
        loadedAnnotationModules: LoadedAnnotationModules = LoadedAnnotationModules.none(),
    ) {
        val allDefinitions = mutableListOf<Definition>()
        allDefinitions.addAll(dslDefinitions)
        val dependencyDslDefs = dslHintGenerator.discoverDslDefinitionsFromHints()
        allDefinitions.addAll(dependencyDslDefs)
        if (annotationProcessor != null) {
            allDefinitions.addAll(annotationProcessor.getAllKnownDefinitions())
        }

        KoinPluginLogger.debug { "  providers: ${allDefinitions.size} (local DSL=${dslDefinitions.size}, dependency DSL=${dependencyDslDefs.size}, annotations=${allDefinitions.size - dslDefinitions.size - dependencyDslDefs.size})" }

        if (allDefinitions.isEmpty()) return

        // null = loaded set unknowable → fail OPEN: no KOIN-W001, nothing withheld from call sites,
        // and (topologyUnknown/topologyUnverifiable below) KOIN-D001/D002 withheld too — an
        // incomplete provider set can't be trusted for a hard "not found". Disclosed via KOIN-W003.
        val resolvedReachable = computeReachableModules(
            startKoinModules, moduleIncludes, dslHintGenerator,
            entryModulesIncomplete, modulesWithIncompleteIncludes
        )
        if (resolvedReachable == null) {
            topologyUnverifiable = true
            UnverifiableGraphDisclosure(
                entryModulesUnreadable,
                entryModulesIncompleteOrigin,
                includedBy,
                incompleteIncludesArguments,
                entryModuleOrigins,
                moduleDeclarationOrigins,
            ).report(incompleteModuleReached)
        }
        val reachableModuleIds = resolvedReachable ?: emptySet()
        val allDslDefs = dslDefinitions + dependencyDslDefs.filterIsInstance<Definition.DslDef>()
        val (reachableDefs, unreachableDefs) = partitionByReachability(allDslDefs, reachableModuleIds)

        val providerDefinitions = mutableListOf<Definition>()
        providerDefinitions.addAll(reachableDefs)
        providerDefinitions.addAll(loadedAnnotationModules.definitions)
        if (annotationProcessor != null) {
            providerDefinitions.addAll(annotationProcessor.getAllKnownDefinitions())
        }

        KoinPluginLogger.debug { "  reachable providers: ${providerDefinitions.size} (reachable DSL=${reachableDefs.size}, unreachable DSL=${unreachableDefs.size})" }

        // Locality anchor for KOIN-W001 (below): `dslDefinitions` is this compilation's own list,
        // while the rest of `allDslDefs` was reconstructed from dependency hints — see the
        // KOIN-W001 comment below for why locality matters.
        val localModuleIds = dslDefinitions.mapNotNullTo(mutableSetOf()) { it.modulePropertyId }

        // Provider-only DSL definitions (singleOf/factoryOf/scopedOf/viewModelOf, or an opaque
        // hand-written lambda body) have no structured requirement list to validate — excluded
        // here, not reported. Their OWN literal get()/inject()/getOrNull() calls are still
        // checked independently as ordinary call sites (Phase 3.5/A4); what's NOT covered is
        // cycle detection (KOIN-D004) through such a definition, since it contributes no edges to
        // the requirement graph — a known, documented limitation of hand-written DSL, not
        // something to disclose per-definition (see docs/COMPILE_TIME_SAFETY.md).
        val defsToValidate = reachableDefs.filter { !(it is Definition.DslDef && it.providerOnly) }
        val registry = BindingRegistry()
        val qualifierExtractor = safetyValidator.qualifierExtractor
        val errorCount = registry.validateModule(
            "DSL graph",
            providerDefinitions,
            qualifierExtractor,
            defsToValidate,
            topologyUnknown = resolvedReachable == null || !loadedAnnotationModules.isComplete,
            // An unreadable topology already has its own disclosure (KOIN-W003, above).
            onWithheld = { if (resolvedReachable != null) loadedAnnotationModules.discloseHidden() },
            loadTrace = { moduleId -> LoadTrace.of(moduleId, includedBy, entryModuleOrigins) },
        )

        // KOIN-W001 means "you declared this module and never loaded it". Whose module it is decides
        // whether that is actionable:
        //
        //  - declared in THIS compilation → always report. Leaving a module you just wrote unloaded
        //    is a genuine mistake whatever the entry-point kind, and the fix is local.
        //  - declared in a DEPENDENCY → report only where this compilation owns the authoritative
        //    application graph. An isolated `koinApplication { }` (Compose preview, test fixture)
        //    legitimately loads a subset; telling it a dependency's module is unloaded is noise, and
        //    following the advice would defeat the isolation. The real application root still sees it.
        //
        // Locality comes free: `dslDefinitions` is this compilation's own list, while the rest were
        // reconstructed from dependency hints above (localModuleIds computed above).
        val reportableUnreachable =
            if (ownsAuthoritativeGraph) unreachableDefs
            else unreachableDefs.filter { it.modulePropertyId in localModuleIds }
        if (reportableUnreachable.isNotEmpty()) {
            reportUnreachableModules(reportableUnreachable, reachableModuleIds, moduleDeclarationOrigins)
        }
        val withheld = unreachableDefs.size - reportableUnreachable.size
        if (withheld > 0) {
            KoinPluginLogger.debug {
                "  $withheld unreachable DEPENDENCY def(s) not reported — this compilation does not " +
                    "own an authoritative graph (isolated koinApplication/koinConfiguration)"
            }
        }

        // Publish the unreachable-only types for the call-site pass (Phase 3.5), which runs next and
        // would otherwise resolve `get<T>()` against a module nobody loads. Subtracting the reachable
        // providers first means a type supplied from anywhere else is never withheld.
        unreachableOnlyTypes = buildSet {
            for (def in unreachableDefs) addAll(def.providedTypeNames())
            for (def in providerDefinitions) removeAll(def.providedTypeNames())
        }

        if (unreachableOnlyTypes.isNotEmpty()) {
            KoinPluginLogger.debug { "  unreachable-only types (withheld from call sites): $unreachableOnlyTypes" }
        }

        for (def in providerDefinitions) {
            def.providedTypeNames().forEach { safetyValidator.addAssembledGraphType(it) }
        }

        if (errorCount > 0) {
            KoinPluginLogger.debug { "  -> DONE: $errorCount errors found" }
        } else {
            KoinPluginLogger.debug { "  -> DONE: all dependencies satisfied" }
        }
    }

    /**
     * Breadth-first walk of the loaded-module closure, from the entry point's `modules(...)` down
     * through every `includes()` edge.
     *
     * Two edge sources, because a DSL module's membership lives in a lambda body and so only half of
     * it is locally visible:
     *  - [moduleIncludes] — edges walked from THIS compilation's IR (same-compile modules);
     *  - the includes-edge hint — edges a DEPENDENCY module declared, which have no other way to
     *    cross the module boundary.
     *
     * Both are consulted at every hop, so a chain that alternates between local and dependency
     * modules still resolves, as does a relay module that includes others but defines nothing.
     * When a dependency predates the carrier its hint is simply absent and the walk falls back to
     * local edges only — the pre-carrier behavior.
     */
    private fun computeReachableModules(
        startKoinModules: List<String>,
        moduleIncludes: Map<String, List<String>>,
        dslHintGenerator: DslHintGenerator?,
        entryModulesIncomplete: Boolean = false,
        modulesWithIncompleteIncludes: Set<String> = emptySet()
    ): Set<String>? {
        // An unresolvable argument at the entry point means the loaded set itself is unknown.
        if (entryModulesIncomplete) return null
        if (startKoinModules.isEmpty()) return emptySet()
        val reachable = mutableSetOf<String>()
        val roots = startKoinModules.toSet()
        includedBy.clear()
        val queue = ArrayDeque(startKoinModules)
        while (queue.isNotEmpty()) {
            val moduleId = queue.removeFirst()
            // Reaching a module whose own includes() were only partly readable means everything
            // below it is unknown. Scoped this way, an unresolvable includes() in a module the entry
            // point never loads costs nothing.
            if (moduleId in modulesWithIncompleteIncludes) {
                incompleteModuleReached = moduleId
                return null
            }
            if (reachable.add(moduleId)) {
                val localEdges = moduleIncludes[moduleId].orEmpty()
                val crossModule = dslHintGenerator?.discoverModuleIncludesFromHints(moduleId)
                // A dependency that could not read all of its own includes() carries a marker saying
                // so. Its edge list is partial, so anything below it is unknown — same conclusion as
                // for a local module with unreadable includes.
                if (crossModule?.incomplete == true) {
                    incompleteModuleReached = moduleId
                    return null
                }
                val edges = localEdges + crossModule?.edges.orEmpty()
                // A tree: each module is recorded once, from one already reached.
                edges.filterNot { it in reachable || it in roots }.forEach { includedBy.putIfAbsent(it, moduleId) }
                for (included in edges) {
                    if (included !in reachable) queue.add(included)
                }
            }
        }
        KoinPluginLogger.debug { "  Reachable modules: $reachable (from entry: $startKoinModules)" }
        return reachable
    }

    /** Dependency DSL definitions that this compilation's `modules(...)` loads, as providers only (GH #124). */
    fun loadedDependencyDslProviders(
        dslHintGenerator: DslHintGenerator,
        startKoinModules: List<String>,
        moduleIncludes: Map<String, List<String>>,
        entryModulesIncomplete: Boolean,
        modulesWithIncompleteIncludes: Set<String>,
    ): List<Definition.DslDef> {
        val loadedModuleIds = computeReachableModules(
            startKoinModules, moduleIncludes, dslHintGenerator, entryModulesIncomplete, modulesWithIncompleteIncludes
        )
        // Unknown or empty loaded set: add nothing, as before.
        if (loadedModuleIds.isNullOrEmpty()) return emptyList()
        return dslHintGenerator.discoverDslDefinitionsFromHints()
            .filter { it.modulePropertyId in loadedModuleIds && it.isRootProvider() }
            // No requirements: no consumer check, no cycle edge.
            .map { definition -> definition.copy().also { it.requirements = emptyList() } }
    }

    private fun partitionByReachability(
        dslDefinitions: List<Definition.DslDef>,
        reachableModuleIds: Set<String>
    ): Pair<List<Definition.DslDef>, List<Definition.DslDef>> {
        if (reachableModuleIds.isEmpty()) return dslDefinitions to emptyList()
        val reachable = mutableListOf<Definition.DslDef>()
        val unreachable = mutableListOf<Definition.DslDef>()
        for (def in dslDefinitions) {
            val moduleId = def.modulePropertyId
            if (moduleId == null || moduleId in reachableModuleIds) {
                reachable.add(def)
            } else {
                unreachable.add(def)
            }
        }
        return reachable to unreachable
    }

    /**
     * KOIN-W011, once per module function loaded from [entryModules] whose returned module is chosen at
     * runtime. Independent of which validation path the entry point takes: the choice is
     * disclosed wherever compile safety counted every branch as loaded.
     */
    fun discloseRuntimeModuleChoices(
        entryModules: List<String>,
        moduleIncludes: Map<String, List<String>>,
        localModuleAlternatives: Map<String, ModuleChoice>,
        dslHintGenerator: DslHintGenerator,
    ) {
        for (owner in loadedModules(entryModules, moduleIncludes, dslHintGenerator)) {
            val choice = localModuleAlternatives[owner]
                ?: dslHintGenerator.discoverModuleIncludesFromHints(owner).alternatives
                ?: continue
            val labels = choice.moduleIds.map { it.substringAfterLast('.') } +
                List(choice.inlineModules) { "an inline module { }" }
            KoinPluginLogger.report(KoinDiagnostic.RuntimeModuleChoice("${owner.substringAfterLast('.')}()", labels))
        }
    }

    private fun reportUnreachableModules(
        unreachableDefs: List<Definition.DslDef>,
        reachableModuleIds: Set<String>,
        moduleDeclarationOrigins: Map<String, SourceOrigin>,
    ) {
        val byModule = unreachableDefs.groupBy { it.modulePropertyId ?: "<unknown>" }
        for ((moduleId, defs) in byModule) {
            val typeNames = defs.mapNotNull { it.returnTypeClass.fqNameWhenAvailable?.shortName()?.asString() }
            val shortModuleName = moduleId.substringAfterLast('.')
            // A dependency's module has no declaration here: its KOIN-W001 stays unanchored.
            val origin = moduleDeclarationOrigins[moduleId]
            KoinPluginLogger.report(
                KoinDiagnostic.UnreachableModule(
                    module = shortModuleName,
                    types = typeNames,
                ),
                origin?.filePath,
                origin?.line ?: -1,
                origin?.column ?: -1,
            )
        }
    }

    /**
     * KOIN-D005 / KOIN-D006 — validate `parametersOf(...)` shape at this call site against the
     * target def's `@InjectedParam` slots (looked up locally first, then via the
     * `injectedparams_*` cross-module hint).
     *
     * Decision matrix:
     *   slots == null              → def doesn't need params (or unknown) → no report
     *   !hasParametersLambda       → user forgot `parametersOf` entirely → KOIN-D006
     *                                 (`activityViewModel` reuses an instance, #121: nothing if a call
     *                                 site creates it with parametersOf, else KOIN-W010)
     *   parametersOfArgs == null   → trailing lambda was non-trivial → ambiguous, no report
     *   shape != Ok                → KOIN-D005 with reason ARITY or TYPE
     */
    private fun validateInjectedParamShapeAtCallSite(
        callSite: PendingCallSiteValidation,
        hints: InjectedParamHintGenerator,
        createdWithParameters: Set<String>,
    ) {
        val slots = hints.getSlots(callSite.targetFqName) ?: return

        if (!callSite.hasParametersLambda) {
            if (callSite.reusesInstance) {
                if (callSite.targetFqName !in createdWithParameters) {
                    KoinPluginLogger.report(
                        KoinDiagnostic.UnverifiedReusedInstanceParams(callSite.targetFqName, callSite.callFunctionName),
                        callSite.filePath, callSite.line, callSite.column,
                    )
                }
                return
            }
            KoinPluginLogger.report(
                KoinDiagnostic.MissingInjectedParams(
                    target = callSite.targetFqName,
                    expected = BindingRegistry.renderSlots(slots),
                    callFn = callSite.callFunctionName,
                ),
                callSite.filePath, callSite.line, callSite.column,
            )
            return
        }

        val args = callSite.parametersOfArgs
            ?: return // ambiguous lambda (e.g. `{ buildHolder() }`) — skip

        when (val check = BindingRegistry.validateInjectedParamShape(slots, args)) {
            is BindingRegistry.Companion.ShapeCheck.Ok -> { /* validated */ }
            is BindingRegistry.Companion.ShapeCheck.Ambiguous -> {
                KoinPluginLogger.debug { "A4: skip shape check for ${callSite.targetFqName} (ambiguous parametersOf arg)" }
            }
            is BindingRegistry.Companion.ShapeCheck.ArityMismatch -> {
                KoinPluginLogger.report(
                    KoinDiagnostic.MismatchedInjectedParams(
                        target = callSite.targetFqName,
                        expected = BindingRegistry.renderSlots(slots),
                        actual = BindingRegistry.renderArgs(args),
                        reason = KoinDiagnostic.MismatchedInjectedParams.Reason.ARITY,
                    ),
                    callSite.filePath, callSite.line, callSite.column,
                )
            }
            is BindingRegistry.Companion.ShapeCheck.TypeMismatch -> {
                KoinPluginLogger.report(
                    KoinDiagnostic.MismatchedInjectedParams(
                        target = callSite.targetFqName,
                        expected = BindingRegistry.renderSlots(slots),
                        actual = BindingRegistry.renderArgs(args),
                        reason = KoinDiagnostic.MismatchedInjectedParams.Reason.TYPE,
                    ),
                    callSite.filePath, callSite.line, callSite.column,
                )
            }
        }
    }
}
