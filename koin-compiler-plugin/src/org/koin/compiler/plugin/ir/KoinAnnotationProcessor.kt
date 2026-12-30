package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.DeprecatedForRemovalCompilerApi
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.fir.FirModuleData
import org.jetbrains.kotlin.fir.backend.FirMetadataSource
import org.jetbrains.kotlin.incremental.components.ExpectActualTracker
import org.jetbrains.kotlin.incremental.components.LookupTracker
import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.UNDEFINED_OFFSET
import org.jetbrains.kotlin.ir.builders.*
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.expressions.*
import org.jetbrains.kotlin.ir.expressions.impl.IrClassReferenceImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrFunctionExpressionImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrGetEnumValueImpl
import org.jetbrains.kotlin.ir.symbols.IrClassSymbol
import org.jetbrains.kotlin.ir.symbols.impl.IrValueParameterSymbolImpl
import org.jetbrains.kotlin.ir.types.*
import org.jetbrains.kotlin.ir.util.*
import org.jetbrains.kotlin.ir.visitors.IrVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.platform.jvm.isJvm
import org.koin.compiler.plugin.GeneratedResolutionCallRegistry
import org.koin.compiler.plugin.KoinAnnotationFqNames
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginConstants
import org.koin.compiler.plugin.KoinPluginLogger
import org.koin.compiler.plugin.PropertyValueRegistry
import org.koin.compiler.plugin.ProvidedTypeRegistry
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

/**
 * Processes Koin annotations and generates module extension properties with definitions.
 *
 * Supports:
 * - @Singleton/@Single/@Factory/@Scoped on classes
 * - @KoinViewModel/@KoinWorker on classes
 * - Definition functions inside @Module classes
 * - Auto-binding for interfaces + explicit binds parameter
 * - createdAtStart parameter
 * - @Named/@Qualifier qualifiers
 * - @InjectedParam for parametersOf() injection
 * - @Property/@PropertyValue for property injection
 * - List<T> dependencies via getAll()
 * - Scope archetypes (@ViewModelScope, @ActivityScope, etc.)
 * - JSR-330 compatibility (jakarta.inject.* and javax.inject.*)
 */
@OptIn(DeprecatedForRemovalCompilerApi::class)
@Suppress("DEPRECATION", "DEPRECATION_ERROR")
class KoinAnnotationProcessor(
    private val context: IrPluginContext,
    private val qualifierExtractor: QualifierExtractor,
    /** Shared with the other phases of this compilation, so one off-classpath class has one stand-in. */
    val hintClasses: HintClassResolver,
    private val lookupTracker: LookupTracker? = null,
    private val expectActualTracker: ExpectActualTracker? = null,
    moduleOptions: ModuleCodegenOptions = ModuleCodegenOptions(),
) {
    private val flattenModules = moduleOptions.flattenModules && context.platform.isJvm()

    // Parameter analyzer — used to attach requirements to definitions at collection time (A3
    // durable model, PR1). Same config (shared qualifierExtractor) as the validation-time analyzer,
    // so the metadata cannot diverge from what BindingRegistry re-derives today.
    private val parameterAnalyzer = ParameterAnalyzer(qualifierExtractor)

    // Argument generator for lambda parameters
    private val argumentGenerator = KoinArgumentGenerator(context, qualifierExtractor)

    // Lambda builder helper
    private val lambdaBuilder = LambdaBuilder(context, qualifierExtractor, argumentGenerator)

    // Scope block builder helper
    private val scopeBlockBuilder = ScopeBlockBuilder(context)

    // Definition call builder helper
    private val definitionCallBuilder = DefinitionCallBuilder(context, qualifierExtractor, lambdaBuilder, argumentGenerator)

    // Cached class lookups (avoid repeated context.referenceClass calls)
    private val kClassClass by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.KCLASS))?.owner }
    private val function1Class by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.FUNCTION1))?.owner }
    private val function2Class by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.FUNCTION2))?.owner }
    private val scopeDslClass by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.SCOPE_DSL))?.owner }
    private val koinModuleClass by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.KOIN_MODULE))?.owner }
    private val scopeClassCached by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.SCOPE_CLASS))?.owner }
    private val parametersHolderClass by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.PARAMETERS_HOLDER))?.owner }
    private val lazyModeClass by lazy { context.referenceClass(ClassId.topLevel(FqName("kotlin.LazyThreadSafetyMode"))) }
    private val koinModuleClassSymbol by lazy { context.referenceClass(ClassId.topLevel(KoinAnnotationFqNames.KOIN_MODULE)) }

    // Collected data (types defined in AnnotationModels.kt)
    private val moduleClasses = mutableListOf<ModuleClass>()
    private val definitionClasses = mutableListOf<DefinitionClass>()
    private val definitionTopLevelFunctions = mutableListOf<DefinitionTopLevelFunction>()

    // Cache for referenceFunctions results to avoid repeated expensive lookups
    // Inspired by @JellyBrick (PR #5 — https://github.com/InsertKoinIO/koin-compiler-plugin/pull/5)
    private val referenceFunctionsCache = mutableMapOf<CallableId, Collection<org.jetbrains.kotlin.ir.symbols.IrSimpleFunctionSymbol>>()

    // Indexes derived from `definitionClasses` / `definitionTopLevelFunctions`. Lazily initialized
    // because both lists are mutated during Phase 1 (collectAnnotations) and only read in Phase 2/3.
    // `findMatchingDefinitions` and `discoverDefinitionsFromHints` would otherwise rescan or
    // O(n²)-check these per @Module — see lines 1541, 1574, 1617.
    private val localDefinitionFqNames: Set<String> by lazy {
        definitionClasses.mapNotNullTo(hashSetOf()) { it.irClass.fqNameWhenAvailable?.asString() }
    }
    private val definitionsByPackage: Map<String, List<DefinitionClass>> by lazy {
        definitionClasses.groupBy { it.packageFqName.asString() }
    }
    private val topLevelFunctionsByPackage: Map<String, List<DefinitionTopLevelFunction>> by lazy {
        definitionTopLevelFunctions.groupBy { it.packageFqName.asString() }
    }

    // A3 Gate-3: (return-type FqName, qualifier) keys for which a `funcreqs_*` carrier hint has already
    // been emitted in THIS compilation. Shared by the scan-path emission (generateModuleScanHints) and the
    // orphan-path emission (emitOrphanFuncReqsHints) so each key gets exactly one hint — an unscoped hint
    // emitted twice is a hard KLIB SignatureClash on native/wasm. Fresh per compilation (this processor
    // is instantiated per IR generation).
    private val emittedFuncReqsReturnFqns = mutableSetOf<String>()

    /**
     * Cached wrapper around context.referenceFunctions() to avoid repeated expensive lookups.
     * The same CallableId is often queried multiple times across different modules during
     * A2 validation and definition discovery.
     */
    private fun cachedReferenceFunctions(callableId: CallableId): Collection<org.jetbrains.kotlin.ir.symbols.IrSimpleFunctionSymbol> {
        return referenceFunctionsCache.getOrPut(callableId) {
            context.referenceFunctions(callableId).toList()
        }
    }

    /** Exposed for cross-phase validation (A3: startKoin full-graph). */
    val collectedModuleClasses: List<ModuleClass> get() = moduleClasses

    /**
     * Get all definitions for a module (local + cross-module via hints + included modules).
     * Returns a DependencyModuleResult with isComplete=false when any included dependency module's
     * definitions couldn't be fully resolved (e.g., when hint functions are unavailable).
     */
    fun getDefinitionsForModule(moduleClass: ModuleClass): DependencyModuleResult {
        val definitions = (cachedModuleDefinitions?.get(moduleClass) ?: collectAllDefinitions(moduleClass)).toMutableList()
        val unresolvedModules = mutableListOf<String>()

        // Track visited modules to prevent infinite recursion on circular includes
        val visited = mutableSetOf<String>()
        moduleClass.irClass.fqNameWhenAvailable?.asString()?.let { visited.add(it) }

        // Follow @Module(includes = [...]) to collect included module definitions.
        // Included modules may not be @Configuration, so they won't appear in the top-level
        // module list. We must collect their definitions here for A3 full-graph validation.
        //
        // Keyed by (type, qualifier) — NOT type alone (issue #94). Two included modules can
        // legitimately provide the same return type under different qualifiers (or one qualified,
        // one not); a type-only key collapsed the second provider into "already known" and dropped
        // it, even though a consumer required specifically that (distinctly qualified) one.
        val knownKeys = definitions.mapTo(mutableSetOf()) { definitionDedupeKey(it) }
        for (included in moduleClass.includedModules) {
            val includedFqName = included.fqNameWhenAvailable?.asString() ?: continue
            val localIncluded = collectedModuleClasses.find {
                it.irClass.fqNameWhenAvailable == included.fqNameWhenAvailable
            }
            if (localIncluded != null) {
                val newDefs = collectAllDefinitions(localIncluded).filter { knownKeys.add(definitionDedupeKey(it)) }
                definitions.addAll(newDefs)
            } else {
                val result = collectDefinitionsFromDependencyModule(includedFqName, visited)
                unresolvedModules += result.unresolvedModules
                val newDefs = result.definitions.filter { knownKeys.add(definitionDedupeKey(it)) }
                definitions.addAll(newDefs)
            }
        }

        return DependencyModuleResult(definitions, unresolvedModules)
    }

    /** Get all definitions across all modules (for A4 call-site validation). */
    fun getAllKnownDefinitions(): List<Definition> {
        return collectedModuleClasses.flatMap { moduleClass ->
            getDefinitionsForModule(moduleClass).definitions
        }
    }

    /** Get definitions from a dependency JAR module (for cross-module validation). */
    internal fun getDefinitionsForDependencyModule(moduleFqName: String): DependencyModuleResult {
        return collectDefinitionsFromDependencyModule(moduleFqName)
    }

    /**
     * Phase 1: Collect all annotated classes, functions, and property values
     */
    fun collectAnnotations(moduleFragment: IrModuleFragment) {
        // Clear registries for fresh compilation
        PropertyValueRegistry.clear()
        ProvidedTypeRegistry.clear()
        GeneratedResolutionCallRegistry.clear()

        moduleFragment.acceptChildrenVoid(object : IrVisitorVoid() {
            override fun visitElement(element: IrElement) {
                element.acceptChildrenVoid(this)
            }

            override fun visitClass(declaration: IrClass) {
                processClass(declaration)
                super.visitClass(declaration)
            }

            override fun visitProperty(declaration: IrProperty) {
                processPropertyValue(declaration)
                super.visitProperty(declaration)
            }

            override fun visitSimpleFunction(declaration: IrSimpleFunction) {
                // Only process top-level functions (parent is IrFile, not IrClass)
                if (declaration.parent is IrFile) {
                    processTopLevelFunction(declaration)
                }
                super.visitSimpleFunction(declaration)
            }
        })
    }

    /**
     * Process @PropertyValue annotations on properties.
     * Registers the property as a default value provider for the given key.
     *
     * Note: In Kotlin IR, annotations can be on the property, backing field, or getter.
     * We check all locations for the @PropertyValue annotation.
     */
    private fun processPropertyValue(declaration: IrProperty) {
        // Check property annotations
        var propertyValueAnnotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.PROPERTY_VALUE.asString()
        }

        // Also check backing field annotations (annotations might be stored there)
        if (propertyValueAnnotation == null) {
            propertyValueAnnotation = declaration.backingField?.annotations?.firstOrNull { annotation ->
                annotation.type.classFqName?.asString() == KoinAnnotationFqNames.PROPERTY_VALUE.asString()
            }
        }

        // Also check getter annotations
        if (propertyValueAnnotation == null) {
            propertyValueAnnotation = declaration.getter?.annotations?.firstOrNull { annotation ->
                annotation.type.classFqName?.asString() == KoinAnnotationFqNames.PROPERTY_VALUE.asString()
            }
        }

        if (propertyValueAnnotation == null) return

        // Extract the property key from @PropertyValue("key")
        val valueArg = propertyValueAnnotation.getRegularArgument(0)
        val propertyKey = (valueArg as? IrConst)?.value as? String ?: return

        // Register this property as the default value provider
        PropertyValueRegistry.register(propertyKey, declaration)

        if (KoinPluginLogger.userLogsEnabled) {
            KoinPluginLogger.user { "@PropertyValue(\"$propertyKey\") on property ${declaration.name}" }
        }
    }

    private fun processClass(declaration: IrClass) {
        val hasModule = declaration.hasAnnotation(KoinAnnotationFqNames.MODULE)
        val hasComponentScan = declaration.hasAnnotation(KoinAnnotationFqNames.COMPONENT_SCAN)

        if (hasModule) {
            // @Module with or without @ComponentScan
            val scanPackages = if (hasComponentScan) getComponentScanPackages(declaration) else emptyList()
            val definitionFunctions = collectDefinitionFunctions(declaration)
            if (!declaration.isExpect) {
                val (inherited, declared) = declaration.declarations.filterIsInstance<IrSimpleFunction>()
                    .partition { it.isFakeOverride }
                declared.forEach(::warnOnScopeAnnotationMisuse)
                // An inherited function has no source in this class: its KOIN-W016 points at the module
                inherited.filter { getDefinitionType(it) == null }
                    .forEach { function -> scopeWithoutDefinition(function)?.let { reportAt(it, declaration) } }
            }
            val includedModules = getModuleIncludes(declaration)
            val moduleCreatedAtStart = getModuleCreatedAtStart(declaration)
            moduleClasses.add(ModuleClass(declaration, hasComponentScan, scanPackages, definitionFunctions, includedModules, moduleCreatedAtStart))

            // Log module discovery (guard to avoid precomputation when logging is disabled)
            if (KoinPluginLogger.userLogsEnabled) {
                if (hasComponentScan) {
                    if (scanPackages.isNotEmpty()) {
                        // Specified packages: @ComponentScan("pkg1", "pkg2")
                        KoinPluginLogger.user { "@Module/@ComponentScan(\"${scanPackages.joinToString("\", \"")}\") on class ${declaration.name}" }
                    } else {
                        // No args: @ComponentScan - will use current package
                        KoinPluginLogger.user { "@Module/@ComponentScan on class ${declaration.name}" }
                    }
                } else {
                    KoinPluginLogger.user { "@Module on class ${declaration.name}" }
                }
                if (includedModules.isNotEmpty()) {
                    KoinPluginLogger.user { "  Includes: ${includedModules.joinToString(", ") { it.name.asString() }}" }
                }
                if (definitionFunctions.isNotEmpty()) {
                    definitionFunctions.forEach { defFunc ->
                        val annotationName = getDefinitionAnnotationName(defFunc.irFunction) ?: defFunc.definitionType.name
                        KoinPluginLogger.user { "  @$annotationName on function ${defFunc.irFunction.name}() -> ${defFunc.returnTypeClass.name}" }
                    }
                }
            }
        }

        // Check for @Provided annotation — marks a type as externally available
        if (declaration.hasAnnotation(KoinAnnotationFqNames.PROVIDED)) {
            val fqName = declaration.fqNameWhenAvailable?.asString()
            if (fqName != null) {
                ProvidedTypeRegistry.register(fqName)
                if (KoinPluginLogger.userLogsEnabled) {
                    KoinPluginLogger.user { "@Provided on class ${declaration.name}" }
                }
            }
        }

        // Check for definition annotations on class
        val definitionType = getDefinitionType(declaration)
        // Check for scope archetype annotations (@ViewModelScope, @ActivityScope, etc.)
        val scopeArchetype = getScopeArchetype(declaration)

        // Skip expect classes - only process actual classes (expect classes can't be instantiated)
        if (declaration.isExpect) {
            return
        }

        if (!hasModule && isInstantiableClass(declaration)) {
            warnOnScopeAnnotationMisuse(declaration)
        }

        if (definitionType != null || scopeArchetype != null) {
            val packageFqName = declaration.packageFqName ?: FqName.ROOT
            // If binds is explicitly set (even empty), use only explicit bindings; otherwise auto-detect
            val explicitBindings = getExplicitBindings(declaration)
            val bindings = if (explicitBindings != null) {
                explicitBindings
            } else {
                detectBindings(declaration)
            }
            val scopeClass = getScopeClass(declaration)
            val scopeName = getScopeName(declaration)
            val createdAtStart = getCreatedAtStart(declaration)
            // If scope archetype is present but no definition type, default to SCOPED
            val finalDefinitionType = definitionType ?: DefinitionType.SCOPED
            definitionClasses.add(DefinitionClass(
                declaration, finalDefinitionType, packageFqName, bindings,
                scopeClass, scopeName, scopeArchetype, createdAtStart
            ))

            logDefinitionDiscovery(declaration, finalDefinitionType, scopeArchetype, scopeClass, scopeName, bindings, createdAtStart, "class ${declaration.name}")
        }
    }

    /**
     * Process top-level functions with definition annotations (@Singleton, @Factory, etc.)
     * These are treated like annotated classes and can be discovered by @ComponentScan.
     */
    private fun processTopLevelFunction(declaration: IrSimpleFunction) {
        if (!declaration.isExpect) warnOnScopeAnnotationMisuse(declaration)
        val definitionType = getDefinitionType(declaration) ?: return
        val returnType = declaration.returnType
        val returnTypeClass = (returnType.classifierOrNull?.owner as? IrClass) ?: return

        val packageFqName = (declaration.parent as? IrFile)?.packageFqName ?: FqName.ROOT
        val bindings = getExplicitBindings(declaration) ?: emptyList()
        val scopeClass = getScopeClass(declaration)
        val scopeName = getScopeName(declaration)
        val scopeArchetype = getScopeArchetype(declaration)
        val createdAtStart = getCreatedAtStart(declaration)

        definitionTopLevelFunctions.add(DefinitionTopLevelFunction(
            declaration, definitionType, packageFqName, returnTypeClass,
            bindings, scopeClass, scopeName, scopeArchetype, createdAtStart
        ))

        logDefinitionDiscovery(declaration, definitionType, scopeArchetype, scopeClass, scopeName, bindings, createdAtStart, "function ${declaration.name}() -> ${returnTypeClass.name}")
    }

    // A scope annotation that yields no definition must say so: otherwise it fails only at runtime.
    private fun warnOnScopeAnnotationMisuse(declaration: IrDeclaration) {
        val definitionType = getDefinitionType(declaration)
        val diagnostic = when {
            definitionType == null -> scopeWithoutDefinition(declaration)
            definitionType == DefinitionType.SCOPED && hasNoScope(declaration) ->
                KoinDiagnostic.ScopedWithoutScope(describeForDiagnostic(declaration))
            else -> null
        } ?: return
        reportAt(diagnostic, declaration)
    }

    /** KOIN-W016 when `@Scope` alone does not define [declaration]. A scope marker gets a `userLogs` line instead. */
    private fun scopeWithoutDefinition(declaration: IrDeclaration): KoinDiagnostic? {
        val described = describeForDiagnostic(declaration)
        val scopeOnly = scopeOnlyKind(declaration)
        if (scopeOnly == ScopeOnly.MARKER) {
            KoinPluginLogger.user { "@Scope on $described: scope marker, no definition" }
        }
        return scopeOnly?.cause?.let { KoinDiagnostic.ScopeWithoutDefinition(described, it) }
    }

    private fun reportAt(diagnostic: KoinDiagnostic, declaration: IrDeclaration) {
        val origin = SourceOrigin.of(declaration)
        KoinPluginLogger.report(diagnostic, origin.filePath, origin.line ?: -1, origin.column ?: -1)
    }

    private fun hasNoScope(declaration: IrDeclaration): Boolean =
        getScopeClass(declaration) == null && getScopeName(declaration) == null &&
            getScopeArchetype(declaration) == null

    private fun describeForDiagnostic(declaration: IrDeclaration): String = when (declaration) {
        is IrSimpleFunction -> "${declaration.fqNameWhenAvailable ?: declaration.name}()"
        is IrClass -> "${declaration.fqNameWhenAvailable ?: declaration.name}"
        else -> declaration.toString()
    }

    /**
     * Get the actual annotation name used on the declaration
     */
    private fun getDefinitionAnnotationName(declaration: IrDeclaration): String? = when {
        declaration.hasAnnotation(KoinAnnotationFqNames.SINGLETON) -> "Singleton"
        declaration.hasAnnotation(KoinAnnotationFqNames.SINGLE) -> "Single"
        declaration.hasAnnotation(KoinAnnotationFqNames.FACTORY) -> "Factory"
        declaration.hasAnnotation(KoinAnnotationFqNames.SCOPED) -> "Scoped"
        declaration.hasAnnotation(KoinAnnotationFqNames.KOIN_VIEW_MODEL) -> "KoinViewModel"
        declaration.hasAnnotation(KoinAnnotationFqNames.KOIN_WORKER) -> "KoinWorker"
        // Scope archetype annotations
        declaration.hasAnnotation(KoinAnnotationFqNames.VIEW_MODEL_SCOPE) -> "ViewModelScope"
        declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_SCOPE) -> "ActivityScope"
        declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_RETAINED_SCOPE) -> "ActivityRetainedScope"
        declaration.hasAnnotation(KoinAnnotationFqNames.FRAGMENT_SCOPE) -> "FragmentScope"
        declaration.hasAnnotation(KoinAnnotationFqNames.JAKARTA_SINGLETON) -> "jakarta.inject.Singleton"
        declaration.hasAnnotation(KoinAnnotationFqNames.JAKARTA_INJECT) -> "jakarta.inject.Inject"
        declaration.hasAnnotation(KoinAnnotationFqNames.JAVAX_SINGLETON) -> "javax.inject.Singleton"
        declaration.hasAnnotation(KoinAnnotationFqNames.JAVAX_INJECT) -> "javax.inject.Inject"
        // JSR-330: @Inject on constructor
        declaration is IrClass && hasInjectConstructor(declaration) -> "Inject constructor"
        // `@Scope` alone, last as in getDefinitionType
        declaration.hasAnnotation(KoinAnnotationFqNames.SCOPE) -> "Scope"
        else -> null
    }

    /** Log definition annotation discovery details at user log level. */
    private fun logDefinitionDiscovery(
        declaration: IrDeclaration,
        definitionType: DefinitionType,
        scopeArchetype: ScopeArchetype?,
        scopeClass: IrClass?,
        scopeName: String?,
        bindings: List<IrClass>,
        createdAtStart: Boolean,
        targetName: String? = null
    ) {
        if (!KoinPluginLogger.userLogsEnabled) return
        val annotationName = getDefinitionAnnotationName(declaration) ?: definitionType.name
        val name = targetName ?: (declaration as? IrDeclarationWithName)?.name?.asString() ?: "unknown"
        KoinPluginLogger.user { "@$annotationName on $name" }
        if (scopeArchetype != null) {
            KoinPluginLogger.user { "  Scope archetype: @${scopeArchetype.name}" }
        }
        if (scopeClass != null) {
            KoinPluginLogger.user { "  @Scope(${scopeClass.name}::class)" }
        }
        if (scopeName != null) {
            KoinPluginLogger.user { "  @Scope(name = \"$scopeName\")" }
        }
        if (bindings.isNotEmpty()) {
            KoinPluginLogger.user { "  Binds: ${bindings.joinToString(", ") { it.name.asString() }}" }
        }
        if (createdAtStart) {
            KoinPluginLogger.user { "  createdAtStart = true" }
        }
        val qualifier = try { qualifierExtractor.extractFromDeclaration(declaration) } catch (e: Throwable) {
            KoinPluginLogger.debug { "  Could not extract qualifier from declaration: ${e.message}" }
            null
        }
        when (qualifier) {
            is QualifierValue.StringQualifier -> KoinPluginLogger.user { "  @Named(\"${qualifier.name}\")" }
            is QualifierValue.TypeQualifier -> KoinPluginLogger.user { "  @Qualifier(${qualifier.irClass.name}::class)" }
            null -> {}
        }
    }

    /**
     * Get the scope class from `@Scope(MyScope::class)` (typed scope).
     * Returns null for the string-named variant `@Scope(name = "session")` — use [getScopeName] for that.
     * Works on both classes and functions.
     */
    private fun getScopeClass(declaration: IrDeclaration): IrClass? {
        val scopeAnnotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.SCOPE.asString()
        } ?: return null

        val valueArg = scopeAnnotation.getRegularArgument(0)
        return when (valueArg) {
            is IrClassReferenceImpl -> valueArg.classType.classifierOrNull?.owner as? IrClass
            else -> null
        }
    }

    /**
     * Get the scope qualifier name from `@Scope(name = "session")` (string-named scope).
     * Returns null when the annotation only has the typed `value` argument — use [getScopeClass] for that.
     *
     * Bug it fixes (#34): without this, both `@Scope(name = ...)` variants were silently
     * dropped — the typed-scope partition in `buildModuleBody` saw `scopeClass == null` and routed the
     * definition through `buildScoped` on a `Module` receiver, where no such overload exists, producing
     * no bean definition at all.
     */
    private fun getScopeName(declaration: IrDeclaration): String? {
        val scopeAnnotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.SCOPE.asString()
        } ?: return null

        // @Scope is declared as `(value: KClass = Unit::class, name: String = "")` — name is positional
        // arg index 1 when supplied. IrCall stores explicit named-args at their declared parameter
        // index, so getRegularArgument(1) returns the user's `name = "..."` whether they wrote it
        // positionally or as a named argument.
        val nameArg = scopeAnnotation.getRegularArgument(1) as? org.jetbrains.kotlin.ir.expressions.IrConst
        val value = nameArg?.value as? String
        return value?.takeIf { it.isNotEmpty() }
    }

    private fun getDefinitionType(declaration: IrDeclaration): DefinitionType? = when {
        // Koin annotations
        declaration.hasAnnotation(KoinAnnotationFqNames.SINGLETON) -> DefinitionType.SINGLE
        declaration.hasAnnotation(KoinAnnotationFqNames.SINGLE) -> DefinitionType.SINGLE
        declaration.hasAnnotation(KoinAnnotationFqNames.FACTORY) -> DefinitionType.FACTORY
        declaration.hasAnnotation(KoinAnnotationFqNames.SCOPED) -> DefinitionType.SCOPED
        declaration.hasAnnotation(KoinAnnotationFqNames.KOIN_VIEW_MODEL) -> DefinitionType.VIEW_MODEL
        declaration.hasAnnotation(KoinAnnotationFqNames.KOIN_WORKER) -> DefinitionType.WORKER
        // Scope archetype annotations imply SCOPED definition
        declaration.hasAnnotation(KoinAnnotationFqNames.VIEW_MODEL_SCOPE) -> DefinitionType.SCOPED
        declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_SCOPE) -> DefinitionType.SCOPED
        declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_RETAINED_SCOPE) -> DefinitionType.SCOPED
        declaration.hasAnnotation(KoinAnnotationFqNames.FRAGMENT_SCOPE) -> DefinitionType.SCOPED
        // JSR-330 annotations (jakarta.inject)
        declaration.hasAnnotation(KoinAnnotationFqNames.JAKARTA_SINGLETON) -> DefinitionType.SINGLE
        declaration.hasAnnotation(KoinAnnotationFqNames.JAKARTA_INJECT) -> DefinitionType.FACTORY // @Inject on class generates factory
        // JSR-330 annotations (javax.inject) - legacy package
        declaration.hasAnnotation(KoinAnnotationFqNames.JAVAX_SINGLETON) -> DefinitionType.SINGLE
        declaration.hasAnnotation(KoinAnnotationFqNames.JAVAX_INJECT) -> DefinitionType.FACTORY // @Inject on class generates factory
        // JSR-330: @Inject on constructor also generates factory
        declaration is IrClass && hasInjectConstructor(declaration) -> DefinitionType.FACTORY
        // `@Scope` alone is a scoped definition. Last: any annotation above decides first.
        scopeOnlyKind(declaration) == ScopeOnly.DEFINITION -> DefinitionType.SCOPED
        else -> null
    }

    /**
     * What `@Scope` with no definition annotation means on a declaration: see [scopeOnlyKind].
     * [cause] is the KOIN-W016 it gets when it is neither a definition nor a scope marker.
     */
    private enum class ScopeOnly(val cause: KoinDiagnostic.ScopeWithoutDefinition.Cause? = null) {
        DEFINITION,
        MARKER,
        VIEW_MODEL(KoinDiagnostic.ScopeWithoutDefinition.Cause.VIEW_MODEL),
        WORKER(KoinDiagnostic.ScopeWithoutDefinition.Cause.WORKER),
        NOT_BUILDABLE(KoinDiagnostic.ScopeWithoutDefinition.Cause.NOT_BUILDABLE),
        NO_SCOPE(KoinDiagnostic.ScopeWithoutDefinition.Cause.NO_SCOPE),
        UNDECLARED_RETURN_TYPE(KoinDiagnostic.ScopeWithoutDefinition.Cause.UNDECLARED_RETURN_TYPE),
        INHERITED(KoinDiagnostic.ScopeWithoutDefinition.Cause.INHERITED),
    }

    /**
     * What `@Scope` means on [declaration] once no definition annotation decided. It declares a scoped
     * definition, as `@Scope` + `@Scoped` does, unless the declaration only marks a scope or cannot be
     * one. Null without `@Scope`, and for what `@Scope` never defines: an interface, an abstract class,
     * an object, a `@Module` class.
     *
     * A ViewModel and a Worker are left out on purpose: a scoped ViewModel is kept by its scope after
     * `onCleared`, and WorkManager never resolves a Worker from a scope. Both keep KOIN-W016.
     *
     * The FIR hint producer applies the same rule to what it can read: keep
     * `KoinModuleFirGenerator.isScopeOnlyDefinitionClass` in step with it.
     */
    private fun scopeOnlyKind(declaration: IrDeclaration): ScopeOnly? {
        if (!declaration.hasAnnotation(KoinAnnotationFqNames.SCOPE)) return null
        val scopeClass = getScopeClass(declaration)
        val namesScope = scopeClass != null || getScopeName(declaration) != null
        return when (declaration) {
            is IrClass -> classScopeOnlyKind(declaration, scopeClass, namesScope)
            is IrSimpleFunction -> functionScopeOnlyKind(declaration, scopeClass, namesScope)
            else -> null
        }
    }

    private fun classScopeOnlyKind(irClass: IrClass, scopeClass: IrClass?, namesScope: Boolean): ScopeOnly? {
        val constructor = irClass.primaryConstructor
        val buildable = !irClass.isInner && !irClass.isLocal && !isOutOfReach(irClass.visibility) &&
            constructor != null && !isOutOfReach(constructor.visibility)
        return when {
            !isInstantiableClass(irClass) || irClass.hasAnnotation(KoinAnnotationFqNames.MODULE) -> null
            // No scope named, or its own scope: the class marks a scope, it is not defined in one
            !namesScope || isSameClass(scopeClass, irClass) -> ScopeOnly.MARKER
            else -> viewModelOrWorker(irClass) ?: if (buildable) ScopeOnly.DEFINITION else ScopeOnly.NOT_BUILDABLE
        }
    }

    private fun functionScopeOnlyKind(
        function: IrSimpleFunction,
        scopeClass: IrClass?,
        namesScope: Boolean,
    ): ScopeOnly {
        val returnClass = function.returnType.classifierOrNull?.owner as? IrClass
        // A definition calls the function with what Koin resolves: no receiver, no coroutine
        val callable = !function.isSuspend && !isOutOfReach(function.visibility) && function.parameters.none {
            it.kind == org.jetbrains.kotlin.ir.declarations.IrParameterKind.ExtensionReceiver ||
                it.kind == org.jetbrains.kotlin.ir.declarations.IrParameterKind.Context
        }
        return when {
            // A function cannot mark a scope: `@Scope` with no argument on it is a mistake
            !namesScope -> ScopeOnly.NO_SCOPE
            returnClass == null || function.returnType.isUnit() || !callable -> ScopeOnly.NOT_BUILDABLE
            isSameClass(scopeClass, returnClass) -> ScopeOnly.MARKER
            else -> viewModelOrWorker(returnClass) ?: unseenModuleFunction(function) ?: ScopeOnly.DEFINITION
        }
    }

    /**
     * Why a `@Scope`-only function of a `@Module` class is not a definition, or null when it is one.
     * A module that includes this one counts the function only when its `moduledef_*` hint exists: it
     * cannot tell otherwise (the return type may be a ViewModel through a class it does not see, or
     * the module's plugin may predate the rule). FIR declares no hint for a return type that is not
     * declared, nor for an inherited function, so the module's own compilation leaves them out too:
     * both sides read the same hint and agree. Not asked of an annotation that decides the type
     * (`@Scope` + `@Scoped`), which needs no proof.
     */
    private fun unseenModuleFunction(function: IrSimpleFunction): ScopeOnly? {
        val moduleClass = function.parentClassOrNull
            ?.takeIf { it.hasAnnotation(KoinAnnotationFqNames.MODULE) && !it.isExpect } ?: return null
        return when {
            hasModuleDefinitionHint(moduleClass, function) -> null
            function.isFakeOverride -> ScopeOnly.INHERITED
            else -> ScopeOnly.UNDECLARED_RETURN_TYPE
        }
    }

    /** [ScopeOnly.VIEW_MODEL] or [ScopeOnly.WORKER] when [provided] is one, by any supertype. */
    private fun viewModelOrWorker(provided: IrClass): ScopeOnly? = when {
        hasSupertype(provided, KoinPluginConstants.VIEW_MODEL_FQ_NAME) -> ScopeOnly.VIEW_MODEL
        hasSupertype(provided, KoinPluginConstants.WORKER_FQ_NAME) -> ScopeOnly.WORKER
        else -> null
    }

    /** Private or protected: the generated module, in a file of its own, cannot call it. */
    private fun isOutOfReach(visibility: org.jetbrains.kotlin.descriptors.DescriptorVisibility): Boolean =
        visibility == org.jetbrains.kotlin.descriptors.DescriptorVisibilities.PRIVATE ||
            visibility == org.jetbrains.kotlin.descriptors.DescriptorVisibilities.PROTECTED

    private fun isSameClass(a: IrClass?, b: IrClass): Boolean =
        a != null && (a == b || (a.fqNameWhenAvailable != null && a.fqNameWhenAvailable == b.fqNameWhenAvailable))

    private fun isInstantiableClass(declaration: IrClass): Boolean = declaration.isClass &&
        declaration.modality != Modality.ABSTRACT && declaration.modality != Modality.SEALED

    /** True when [irClass] is [fqName] or inherits it, however far up. */
    private fun hasSupertype(irClass: IrClass, fqName: String): Boolean {
        val seen = mutableSetOf<IrClass>()
        val pending = ArrayDeque(listOf(irClass))
        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            if (!seen.add(current)) continue
            if (current.fqNameWhenAvailable?.asString() == fqName) return true
            current.superTypes.mapNotNullTo(pending) { it.classOrNull?.owner }
        }
        return false
    }

    /**
     * Check if the class has a constructor annotated with @Inject (jakarta.inject or javax.inject)
     */
    private fun hasInjectConstructor(irClass: IrClass): Boolean {
        return irClass.declarations
            .filterIsInstance<IrConstructor>()
            .any { constructor ->
                constructor.annotations.any { annotation ->
                    val fqName = annotation.type.classFqName?.asString()
                    fqName == KoinAnnotationFqNames.JAKARTA_INJECT.asString() || fqName == KoinAnnotationFqNames.JAVAX_INJECT.asString()
                }
            }
    }

    /**
     * Get scope archetype from annotations like @ViewModelScope, @ActivityScope, etc.
     * Works on both classes and functions.
     */
    private fun getScopeArchetype(declaration: IrDeclaration): ScopeArchetype? {
        return when {
            declaration.hasAnnotation(KoinAnnotationFqNames.VIEW_MODEL_SCOPE) -> ScopeArchetype.VIEW_MODEL_SCOPE
            declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_SCOPE) -> ScopeArchetype.ACTIVITY_SCOPE
            declaration.hasAnnotation(KoinAnnotationFqNames.ACTIVITY_RETAINED_SCOPE) -> ScopeArchetype.ACTIVITY_RETAINED_SCOPE
            declaration.hasAnnotation(KoinAnnotationFqNames.FRAGMENT_SCOPE) -> ScopeArchetype.FRAGMENT_SCOPE
            else -> null
        }
    }

    /**
     * Get createdAtStart parameter from @Single or @Singleton annotation
     */
    private fun getCreatedAtStart(declaration: IrDeclaration): Boolean {
        val annotation = declaration.annotations.firstOrNull { annotation ->
            val fqName = annotation.type.classFqName?.asString()
            fqName == KoinAnnotationFqNames.SINGLETON.asString() || fqName == KoinAnnotationFqNames.SINGLE.asString()
        } ?: return false

        // createdAtStart: look up by name first, then fall back to positional index 1.
        // Signature: `@Single(binds: Array<KClass<*>> = [], createdAtStart: Boolean = false)`.
        return extractBooleanArg(annotation, Name.identifier("createdAtStart"), positionalFallbackIndex = 1)
    }

    /**
     * Get `createdAtStart` from `@Module(createdAtStart = true)`. Drives whether the generated
     * `module(...)` DSL call passes `createdAtStart = true` to eagerly instantiate every
     * `@Single` / `@Singleton` in the module at `startKoin`. koin#2415.
     *
     * Signature: `@Module(includes: Array<KClass<*>> = [], createdAtStart: Boolean = false)`.
     */
    private fun getModuleCreatedAtStart(declaration: IrClass): Boolean {
        val annotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.MODULE.asString()
        } ?: return false
        return extractBooleanArg(annotation, Name.identifier("createdAtStart"), positionalFallbackIndex = 1)
    }

    private fun extractBooleanArg(
        annotation: org.jetbrains.kotlin.ir.expressions.IrConstructorCall,
        name: Name,
        positionalFallbackIndex: Int
    ): Boolean {
        val arg = annotation.getRegularArgument(name) ?: annotation.getRegularArgument(positionalFallbackIndex)
        return when (arg) {
            is IrConst -> arg.value as? Boolean ?: false
            else -> false
        }
    }

    /**
     * Get explicit bindings from @Single(binds = [...]) or @Factory(binds = [...])
     */
    /**
     * Result of checking the explicit `binds` parameter on a definition annotation.
     * - `null` means no `binds` parameter was specified → auto-binding should apply
     * - empty list means `binds = []` was explicitly set → no bindings (auto-binding suppressed)
     * - non-empty list means explicit bindings were provided
     */
    private fun getExplicitBindings(declaration: IrDeclaration): List<IrClass>? {
        val definitionAnnotations = listOf(KoinAnnotationFqNames.SINGLETON, KoinAnnotationFqNames.SINGLE, KoinAnnotationFqNames.FACTORY, KoinAnnotationFqNames.SCOPED, KoinAnnotationFqNames.KOIN_VIEW_MODEL, KoinAnnotationFqNames.KOIN_WORKER)

        val annotation = declaration.annotations.firstOrNull { annotation ->
            definitionAnnotations.any { it.asString() == annotation.type.classFqName?.asString() }
        } ?: return null

        // binds: look up by name first, then fall back to positional index 0
        val bindsArg = annotation.getRegularArgument(Name.identifier("binds"))
            ?: annotation.getRegularArgument(0)

        if (bindsArg is IrVararg) {
            val bindings = bindsArg.elements.mapNotNull { element ->
                when (element) {
                    is IrClassReference -> element.classType.classifierOrNull?.owner as? IrClass
                    else -> null
                }
            }.filter {
                // Filter out Unit::class which is the default value
                it.fqNameWhenAvailable?.asString() != "kotlin.Unit"
            }
            // If binds parameter was present but resolved to empty (binds = [] or binds = [Unit::class]),
            // return empty list to signal "explicitly no bindings"
            return bindings
        }

        return null // No binds parameter specified
    }

    /**
     * Custom hasAnnotation that resolves via [IrType.classFqName] (string comparison).
     * The stdlib [org.jetbrains.kotlin.ir.util.hasAnnotation] uses `symbol.owner.classId`
     * which may not resolve correctly for all IR constructs when deprecated-for-removal APIs
     * are involved. This version is safer for our annotation matching needs.
     */
    private fun IrDeclaration.hasAnnotation(fqName: FqName): Boolean {
        return annotations.any { annotation ->
            annotation.type.classFqName?.asString() == fqName.asString()
        }
    }

    /**
     * Collect functions inside @Module class that have definition annotations
     */
    private fun collectDefinitionFunctions(moduleClass: IrClass): List<DefinitionFunction> {
        return moduleClass.declarations
            .filterIsInstance<IrSimpleFunction>()
            .mapNotNull { function ->
                val defType = getDefinitionType(function) ?: return@mapNotNull null
                val returnType = function.returnType
                val returnTypeClass = (returnType.classifierOrNull?.owner as? IrClass) ?: return@mapNotNull null
                val bindings = getExplicitBindings(function) ?: emptyList()
                val scopeClass = getScopeClass(function)
                val scopeName = getScopeName(function)
                val scopeArchetype = getScopeArchetype(function)
                val createdAtStart = getCreatedAtStart(function)
                DefinitionFunction(function, defType, returnTypeClass, bindings, scopeClass, scopeName, scopeArchetype, createdAtStart)
            }
    }

    /**
     * Detect interfaces/superclasses that should be auto-bound
     */
    private fun detectBindings(declaration: IrClass): List<IrClass> = detectAutoBindings(declaration)

    private fun getComponentScanPackages(declaration: IrClass): List<String> {
        val annotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.COMPONENT_SCAN.asString()
        } ?: return emptyList()

        val valueArg = annotation.getRegularArgument(0)
        if (valueArg is IrVararg) {
            return valueArg.elements.mapNotNull { element ->
                when (element) {
                    is IrConst -> element.value as? String
                    else -> null
                }
            }
        }

        return emptyList()
    }

    /**
     * Parse @Module(includes = [ModuleA::class, ModuleB::class])
     */
    private fun getModuleIncludes(declaration: IrClass): List<IrClass> {
        val annotation = declaration.annotations.firstOrNull { annotation ->
            annotation.type.classFqName?.asString() == KoinAnnotationFqNames.MODULE.asString()
        } ?: return emptyList()

        // Find the "includes" parameter (usually index 0 for @Module)
        val includesArg = annotation.getRegularArgument(0)
        if (includesArg is IrVararg) {
            return includesArg.elements.mapNotNull { element ->
                when (element) {
                    is IrClassReferenceImpl -> element.classType.classifierOrNull?.owner as? IrClass
                    else -> null
                }
            }
        }

        return emptyList()
    }

    // Store module fragment for later use in buildIncludesCall
    private var currentModuleFragment: IrModuleFragment? = null

    // Cache for collectAllDefinitions results (populated in generateModuleExtensions, reused in getDefinitionsForModule)
    private var cachedModuleDefinitions: Map<ModuleClass, List<Definition>>? = null

    /**
     * Phase 2: Generate module extension functions in IR
     *
     * Two-pass approach:
     * 1. First pass: Find FIR-generated functions or create new ones (so they can be found by includes())
     * 2. Second pass: Fill all function bodies (now that all functions exist)
     *
     * Note: FIR generates function declarations for cross-module visibility (so startKoin<T> can find modules
     * from dependencies), and IR fills their bodies with actual module definitions.
     */
    /**
     * Entry point for the IR phase's module-generation pass, in order:
     *  1. Collect every module's definitions ([collectAllDefinitions]) — cached for the rest of
     *     this pass and reused by call-site validation.
     *  1b/1c/1d. Emit the cross-module hints that depend on that definition set
     *     ([generateModuleScanHints], [emitOrphanFuncReqsHints], [relayConfigurationHints]).
     *  2. Resolve or create each module's `fun T.module()` ([resolveModuleFunction]), logging its
     *     content first ([logModuleContents]).
     *  3. Fill every resolved function's body — a second pass, run only once ALL functions exist,
     *     so an `includes()` call can reference a sibling module's function regardless of
     *     iteration order.
     */
    fun generateModuleExtensions(moduleFragment: IrModuleFragment) {
        currentModuleFragment = moduleFragment
        KoinPluginLogger.debug { "generateModuleExtensions: ${moduleClasses.size} module classes" }

        // Step 1: Pre-collect definitions for every module
        val moduleDefinitions = moduleClasses.associateWith { collectAllDefinitions(it) }
        cachedModuleDefinitions = moduleDefinitions

        // Step 1b: Generate module-scoped component scan hints for downstream visibility.
        // This replaces the FIR-time generation: IR has complete knowledge of all definitions
        // (including @Inject constructor classes in subpackages that FIR couldn't discover).
        // Uses registerFunctionAsMetadataVisible to make hints visible to downstream compilations.
        generateModuleScanHints(moduleFragment, moduleDefinitions)

        // Step 1c (A3 Gate-3, 1b): funcreqs carrier hints for ORPHAN top-level function providers —
        // a top-level @Single fun NOT owned by any local @ComponentScan module here. Its discovery
        // hint (definition_function_*) is FIR-generated, but generateModuleScanHints (scan-path only)
        // never emits its requirements carrier, so a downstream module that scans its package would
        // see a requirements-empty ExternalFunctionDef. Runs AFTER generateModuleScanHints so the
        // shared dedupe set already contains scan-path return types → this only emits true orphans.
        // NOT gated on compileSafetyEnabled: whether this hint is needed depends on whether a
        // DOWNSTREAM consumer module validates through this one, not on whether THIS module does —
        // a producer can't know that. Gating on the local setting made a downstream consumer's
        // discovery indistinguishable between "genuinely zero requirements" and "producer withheld
        // them," silently missing a real KOIN-D001/D002/D003 (see the compile_safety_off_hint_gating
        // regression history — reverted after code review caught this).
        emitOrphanFuncReqsHints(moduleFragment)

        // Step 1d: relay @Configuration(default) modules discoverable only via THIS compilation's OWN
        // classpath — see relayConfigurationHints for why this is needed in addition to the
        // unconditional per-class FIR emission.
        relayConfigurationHints(moduleFragment)

        // Map to track functions for each module class (FIR-generated or newly created)
        val moduleFunctions = mutableMapOf<ModuleClass, IrSimpleFunction>()

        // Step 2: For each module, generate
        for (moduleClass in moduleClasses) {
            val definitions = moduleDefinitions[moduleClass] ?: emptyList()
            logModuleContents(moduleClass, definitions)
            resolveModuleFunction(moduleFragment, moduleClass, definitions)?.let { moduleFunctions[moduleClass] = it }
        }

        // Second pass: Fill all function bodies (now all functions exist for includes())
        if (!flattenModules) {
            for ((module, function) in moduleFunctions) fillFunctionBody(function, module)
            return
        }
        // A producer can emit a collector only after its children have emitted theirs.
        val pending = moduleFunctions.keys.associateBy { it.irClass }.toMutableMap()
        fun fill(type: IrClass) {
            val module = pending.remove(type) ?: return
            module.includedModules.forEach(::fill)
            generateCollector(moduleFunctions.getValue(module), module)
        }
        moduleFunctions.keys.forEach { fill(it.irClass) }
    }

    /**
     * Debug/user-log summary of [moduleClass]'s resolved content: what it includes and what it
     * defines. Guards on `userLogsEnabled` itself (not just the log calls) to avoid building the
     * summary strings when logging is disabled.
     */
    private fun logModuleContents(moduleClass: ModuleClass, definitions: List<Definition>) {
        if (!KoinPluginLogger.userLogsEnabled) return
        if (definitions.isEmpty() && moduleClass.includedModules.isEmpty()) return

        val moduleName = moduleClass.irClass.name.asString()
        KoinPluginLogger.user { "$moduleName.module() content:" }

        if (moduleClass.includedModules.isNotEmpty()) {
            val includes = moduleClass.includedModules.joinToString(", ") { it.name.asString() }
            KoinPluginLogger.user { "  includes: $includes" }
        }

        definitions.forEach { def ->
            val defName = when (def) {
                is Definition.ClassDef -> def.irClass.name.asString()
                is Definition.FunctionDef -> "${def.irFunction.name}() -> ${def.returnTypeClass.name}"
                is Definition.TopLevelFunctionDef -> "${def.irFunction.name}() -> ${def.returnTypeClass.name}"
                is Definition.DslDef -> "(dsl) ${def.irClass.name}"
                is Definition.ExternalFunctionDef -> "(external) -> ${def.returnTypeClass.name}"
            }
            val defType = def.definitionType.name.lowercase()
            val scopeClass = def.scopeClass  // Local vals for smart cast
            val scopeArchetype = def.scopeArchetype
            val extras = buildList {
                if (def.bindings.isNotEmpty()) {
                    add("binds: ${def.bindings.joinToString(", ") { it.name.asString() }}")
                }
                if (scopeClass != null) {
                    add("scope: ${scopeClass.name}")
                }
                if (scopeArchetype != null) {
                    add(scopeArchetype.name.lowercase())
                }
                if (def.createdAtStart) {
                    add("createdAtStart")
                }
            }
            val extraStr = if (extras.isNotEmpty()) " (${extras.joinToString(", ")})" else ""
            KoinPluginLogger.user { "  $defType: $defName$extraStr" }
        }
    }

    /**
     * Resolves the `fun T.module()` [moduleClass] should get — a FIR-generated stub moved/filled
     * in place, a newly created function, or null to skip this module entirely (no content to
     * generate, already provided by a dependency, or an exception during the FIR-function move).
     *
     * No per-module (A2) validation happens here — A3 validates the full assembled graph at
     * whatever entry point reaches this module. See CompileSafetyValidator's class doc.
     */
    private fun resolveModuleFunction(
        moduleFragment: IrModuleFragment, moduleClass: ModuleClass, definitions: List<Definition>
    ): IrSimpleFunction? {
        // Check if FIR generated a function for this module (even if no local definitions)
        // This happens when @Module has @ComponentScan - definitions come from scanned packages
        val hasFirGeneratedFunction = moduleFragment.files.any { file ->
            file.declarations.filterIsInstance<IrSimpleFunction>().any { func ->
                func.name.asString() == "module" &&
                func.extensionReceiverParam?.type?.classFqName?.asString() ==
                    moduleClass.irClass.fqNameWhenAvailable?.asString() &&
                func.body == null  // FIR-generated, needs body
            }
        }

        // Skip if no definitions, no includes, AND no FIR-generated function that needs a body
        if (definitions.isEmpty() && moduleClass.includedModules.isEmpty() && !hasFirGeneratedFunction) {
            return null
        }

        val containingFile = moduleClass.irClass.parent as? IrFile ?: return null

        // Check if this class is from a dependency (main sources visible in test compilation)
        // by looking if a module() function already exists in compiled dependencies
        val existingFunction = findExistingModuleFunctionInDependencies(moduleClass.irClass)
        if (existingFunction != null) {
            KoinPluginLogger.debug { "  Skipping ${moduleClass.irClass.name} - module() already exists in dependency" }
            return null
        }

        // First check if a function was already generated by FIR
        // Try direct file search first, then fallback to context search (for functions in synthetic files)
        val firFunction = findModuleFunction(moduleFragment, moduleClass.irClass)
            ?: findModuleFunctionViaContext(moduleClass.irClass)
        if (firFunction != null) {
            // Any exception during the move below leaves this module WITHOUT a registered
            // function (matches the pre-extraction behavior: the map assignment used to sit
            // inside this same try block).
            return try {
                val parentFile = firFunction.parent as? IrFile
                val parentFileName = parentFile?.name ?: "unknown"
                val containingFileName = containingFile.name
                KoinPluginLogger.debug { "  Found FIR-generated function for ${moduleClass.irClass.name} in file: $parentFileName (containingFile=$containingFileName)" }

                // If the function is in a shared __GENERATED__CALLABLES__.kt file,
                // move it to the module class's file to avoid class name collisions
                KoinPluginLogger.debug { "    -> Checking parentFileName='$parentFileName', condition=${parentFileName == "__GENERATED__CALLABLES__.kt" && parentFile != null}" }
                if (parentFileName == "__GENERATED__CALLABLES__.kt" && parentFile != null) {
                    // Check if function is already in containingFile
                    KoinPluginLogger.debug { "    -> Checking if function exists in containingFile" }
                    val alreadyInFile = try {
                        containingFile.declarations.any {
                            it is IrSimpleFunction && it.name.asString() == "module" &&
                            it.extensionReceiverParam?.type?.classFqName?.asString() == moduleClass.irClass.fqNameWhenAvailable?.asString()
                        }
                    } catch (e: Exception) {
                        KoinPluginLogger.debug { "    -> ERROR in alreadyInFile check: ${e.message}" }
                        false
                    }
                    KoinPluginLogger.debug { "    -> alreadyInFile=$alreadyInFile" }
                    if (alreadyInFile) {
                        KoinPluginLogger.debug { "    -> Function already exists in ${containingFile.name}, skipping move" }
                    } else {
                        KoinPluginLogger.debug { "    -> Moving function from synthetic file to ${containingFile.name}" }
                        // Remove from synthetic file
                        parentFile.declarations.remove(firFunction)
                        // Add to module class's file
                        containingFile.declarations.add(firFunction)
                        firFunction.parent = containingFile
                    }
                } else {
                    KoinPluginLogger.debug { "    -> NOT moving: parentFileName='$parentFileName', parentFile isNull=${parentFile == null}" }
                }

                // FIR-generated functions are already in metadata, no need to re-register
                // (Re-registering can cause duplicates in context.referenceFunctions)
                KoinPluginLogger.debug { "    -> Using FIR-generated function for ${moduleClass.irClass.name}.module()" }
                firFunction
            } catch (e: Exception) {
                KoinPluginLogger.debug { "  ERROR processing ${moduleClass.irClass.name}: ${e.message}" }
                e.printStackTrace()
                null
            }
        }

        // Create a new function (fallback for older code paths)
        KoinPluginLogger.debug { "  Creating function for ${moduleClass.irClass.name}" }
        val function = createModuleFunction(moduleClass, containingFile) ?: return null
        // Add to file declarations for bytecode generation
        containingFile.declarations.add(function)
        function.parent = containingFile
        // Register for downstream visibility
        context.metadataDeclarationRegistrar.registerFunctionAsMetadataVisible(function)
        KoinPluginLogger.debug { "    -> Created and registered ${moduleClass.irClass.name}.module() in ${containingFile.name}" }
        return function
    }

    /**
     * Generate module-scoped component scan hints (`componentscan_*`/`componentscanfunc_*`) at IR
     * time — IR sees @Inject constructor classes in subpackages that FIR predicates/PSI scanning miss.
     *
     * Per @Module-with-scan, in order: collect its definition hints ([collectDefinitionHints]),
     * emit a roster per qualified-entry group, re-publish its `includes=[...]` topology as a
     * hint, relay any included-but-not-local module's own hints, then batch everything collected
     * into one hint file (several early-exit guards below skip a module with nothing to batch).
     */
    private fun generateModuleScanHints(
        moduleFragment: IrModuleFragment,
        moduleDefinitions: Map<ModuleClass, List<Definition>>
    ) {
        // Process all @Module classes that have @ComponentScan.
        // @Configuration is for module grouping/auto-loading labels; it must not gate cross-module
        // hint visibility. Without this, a @Module + @ComponentScan (no @Configuration) in a
        // library module produced zero hints (orphan path skips scan-covered defs, scan path was
        // filtered out), breaking compileSafety validation in consumers.
        // Fix contributed by @wjz2001 (PR #25 — https://github.com/InsertKoinIO/koin-compiler-plugin/pull/25)
        //
        // Also include includes-only relay modules (see ANNOTATION_INCLUDES_HINT_PREFIX) — a chain
        // alternating local/dependency modules breaks one hop past a relay with no published hint.
        val modulesWithScan = moduleClasses.filter { it.hasComponentScan || it.includedModules.isNotEmpty() }
        if (modulesWithScan.isEmpty()) return

        val configCount = modulesWithScan.count { hasConfigurationAnnotation(it.irClass) }
        KoinPluginLogger.debug {
            "generateModuleScanHints: ${modulesWithScan.size} @Module modules with @ComponentScan and/or includes= (config=$configCount)"
        }

        // A3 Gate-3: funcreqs carrier hints are named `funcreqs_<return-fqn>` WITHOUT a module id
        // (so the consumer can resolve them by return type alone). That makes the name unscoped, so a
        // top-level function discovered by TWO @ComponentScan modules in the SAME compilation (e.g.
        // two @Module classes scanning the same package) would emit two identical `funcreqs_*`
        // functions → a hard KLIB SignatureClashDetector failure on native/wasm (invisible on JVM).
        // Dedupe COMPILATION-WIDE — emit each return-fqn once — mirroring InjectedParamHintGenerator's
        // single cross-compilation index. `.add()` returns true only on first encounter. (Cross-*Gradle*-
        // module duplicates are fine: separate klibs.) The set is a field shared with
        // [emitOrphanFuncReqsHints], which runs AFTER this and therefore only emits funcreqs for
        // top-level functions NOT already covered by a @ComponentScan module here (true orphans).
        for (moduleClass in modulesWithScan) {
            // A relay-only module has no moduleDefinitions entry but still needs its includes hint.
            val definitions = moduleDefinitions[moduleClass].orEmpty()
            val nothingToPublish = definitions.isEmpty() && moduleClass.includedModules.isEmpty()
            if (nothingToPublish && !moduleClass.hasComponentScan) continue

            val moduleClassId = moduleClass.irClass.classIdOrFail
            val sanitizedModuleId = KoinModuleFirGenerator.sanitizeModuleIdForHint(moduleClassId)

            KoinPluginLogger.debug { "  Module ${moduleClassId}: generating ${definitions.size} scan hints" }

            // Collect all hint functions for this module, then batch into a single IrFile
            val hintFunctions = mutableListOf<IrSimpleFunction>()

            // Track qualified top-level function entries per defType so we can emit a roster per (moduleId, defType).
            // The roster lets cross-module consumers enumerate qualifiers they'd otherwise have no way to discover.
            // LinkedHashSet: O(1) duplicate check + preserved insertion order for deterministic debug logs.
            val qualifiedEntriesByDefType = mutableMapOf<String, LinkedHashSet<String>>()

            collectDefinitionHints(definitions, sanitizedModuleId, moduleClass, hintFunctions, qualifiedEntriesByDefType)

            // Emit one roster per (moduleId, defType) that had any qualified top-level entries.
            // Roster param names (q_<discriminator>) enumerate the per-qualifier entries for the consumer.
            for ((defTypeStr, discriminators) in qualifiedEntriesByDefType) {
                val rosterName = KoinModuleFirGenerator.moduleScanFunctionRosterHintName(sanitizedModuleId, defTypeStr)
                // Sort discriminators for stable roster param ordering across recompilations
                // (otherwise golden-file tests would be sensitive to source iteration order).
                val rosterFunc = createRosterHintFunction(rosterName, discriminators.sorted())
                hintFunctions.add(rosterFunc)
                KoinPluginLogger.debug { "    + componentscanfunc roster: $defTypeStr lists ${discriminators.size} qualifier(s) -> $rosterName" }
            }

            // Without a marker, a consumer can't tell an empty scan from missing hints and withholds
            // validation for the whole entry point (KOIN-W008).
            // Only when the scan found nothing at all: a found definition whose hint couldn't be built
            // must keep the module incomplete, never pass as empty.
            val scanFoundNothing = definitions.all { it is Definition.FunctionDef || it is Definition.DslDef }
            if (moduleClass.hasComponentScan && scanFoundNothing && KoinPluginLogger.scanCompletionMarkersEnabled) {
                hintFunctions.add(emptyScanMarker(sanitizedModuleId))
            }

            // Topology carrier: this module's own `includes=[...]` edges, re-published as a hint so a
            // reader 2+ hops away (whose classpath doesn't reach the included class directly) can still
            // walk them — see KoinPluginConstants.ANNOTATION_INCLUDES_HINT_PREFIX. Safety-graph-only:
            // real includes() codegen resolves `X::class` directly (buildIncludesCall) and never reads
            // this hint. NOT gated on compileSafetyEnabled despite that, though: a downstream consumer
            // module with compile safety ON may still need to walk this edge to validate ITS OWN
            // graph — this module's own setting says nothing about a consumer's.
            val includedIds = moduleClass.includedModules.mapNotNull { it.fqNameWhenAvailable?.asString() }
            if (includedIds.isNotEmpty()) {
                val includesHintName = Name.identifier(
                    KoinPluginConstants.annotationIncludesHintFunctionName(moduleClassId.asSingleFqName().asString())
                )
                createIncludesHintFunction(includesHintName, includedIds)?.let {
                    hintFunctions.add(it)
                    KoinPluginLogger.debug { "    + annotationincludes hint: $includedIds -> $includesHintName" }
                }
            }

            // Relay: an included module that is NOT declared in THIS compilation is a genuine
            // cross-Gradle-module include. Hints are ordinary compiled declarations — a reader can
            // only find one that lives on ITS OWN classpath, and the includes-edge hint above only
            // fixes discovering the EDGE, not the included module's OWN hints. A reader 2+
            // `implementation` hops away never has the included module itself on its classpath, so
            // it could never see those hints directly however many edges it walks. Since THIS module
            // (the includer) DOES have direct classpath visibility into what it includes, re-publish
            // the included module's definitions under its OWN hint names — physically compiled here,
            // but named so a reader looking up the included module's id by name still finds them.
            for (included in moduleClass.includedModules) {
                val includedFqName = included.fqNameWhenAvailable?.asString() ?: continue
                val isLocalToThisCompilation = collectedModuleClasses.any {
                    it.irClass.fqNameWhenAvailable == included.fqNameWhenAvailable
                }
                if (isLocalToThisCompilation) continue
                relayIncludedModuleHints(includedFqName, hintFunctions)
            }

            if (hintFunctions.isEmpty()) continue

            val firModuleData = extractFirModuleData(moduleClass.irClass)
            if (firModuleData == null) {
                KoinPluginLogger.debug { "    WARN: No FIR module data for ${moduleClass.irClass.name}, skipping hints" }
                continue
            }
            val sourceFileEntry = try {
                moduleClass.irClass.fileEntry
            } catch (_: NotImplementedError) {
                null
            }
            if (sourceFileEntry == null) {
                KoinPluginLogger.debug { "    WARN: No file entry for ${moduleClass.irClass.name}, skipping hints" }
                continue
            }
            val batchFileName = HintFileNaming.fileName(
                "koin_hints_", KoinPluginLogger.moduleId, moduleClassId.asSingleFqName().asString(),
            )
            // One file per module, regenerated wholesale: a removed hint can't orphan a stale class.
            addHintFunctions(
                context,
                moduleFragment,
                hintFunctions,
                firModuleData,
                sourceFileEntry.name,
                batchFileName,
                sourceBacked = true,
            )
            KoinPluginLogger.debug { "    Batched ${hintFunctions.size} hints into single file: $batchFileName" }
        }
    }

    /**
     * Populates [hintFunctions] (and [qualifiedEntriesByDefType], read by the per-qualifier
     * roster step right after this call) from [definitions] — one `componentscan_*`/
     * `componentscanfunc_*` (+ A3 funcreqs carrier) hint per definition kind.
     * [Definition.DslDef] contributes nothing (DSL definitions aren't scan-hint-shaped);
     * [Definition.FunctionDef] is resolved straight from the module class, not via hints.
     */
    private fun collectDefinitionHints(
        definitions: List<Definition>,
        sanitizedModuleId: String,
        moduleClass: ModuleClass,
        hintFunctions: MutableList<IrSimpleFunction>,
        qualifiedEntriesByDefType: MutableMap<String, LinkedHashSet<String>>,
    ) {
        for (definition in definitions) {
            val defTypeStr = definitionTypeToString(definition.definitionType)
            val targetClass = definition.returnTypeClass

            if (definition is Definition.TopLevelFunctionDef && !definition.declaredInDependency) {
                collectTopLevelFunctionHint(
                    definition, defTypeStr, targetClass, sanitizedModuleId, moduleClass, hintFunctions, qualifiedEntriesByDefType
                )
                continue
            }
            when (definition) {
                // A dependency's function: its funcreqs carrier ships with that dependency, a copy here would clash.
                is Definition.ClassDef, is Definition.ExternalFunctionDef, is Definition.TopLevelFunctionDef -> {
                    scanHintFor(definition, sanitizedModuleId, qualifiedEntriesByDefType)?.let {
                        hintFunctions.add(it)
                        KoinPluginLogger.debug { "    + scan hint ${it.name}: ${targetClass.name} ($defTypeStr)" }
                    }
                }
                is Definition.DslDef -> continue
                is Definition.FunctionDef -> {} // Resolved from module class, not via hints
            }
        }
    }

    /**
     * One [Definition.TopLevelFunctionDef]'s hints: its A3 funcreqs carrier (emitted once per
     * compilation-wide (return type, qualifier) via [emittedFuncReqsReturnFqns]) plus its own
     * discovery hint — unqualified providers get the legacy shared per-(module,defType) name;
     * qualified ones get a unique per-qualifier entry name recorded into
     * [qualifiedEntriesByDefType] so the roster step in [generateModuleScanHints] can enumerate
     * them afterward.
     */
    private fun collectTopLevelFunctionHint(
        definition: Definition.TopLevelFunctionDef,
        defTypeStr: String,
        targetClass: IrClass,
        sanitizedModuleId: String,
        moduleClass: ModuleClass,
        hintFunctions: MutableList<IrSimpleFunction>,
        qualifiedEntriesByDefType: MutableMap<String, LinkedHashSet<String>>,
    ) {
        // A3 Gate-3: emit this provider's requirements carrier alongside its discovery
        // hint, once per (return-fqn, qualifier) across the whole compilation (see
        // emittedFuncReqsReturnFqns). The same top-level function discovered by two
        // scan modules carries the same requirements, so emitting once is correct and
        // avoids the native/wasm duplicate-signature clash. NOT gated on
        // compileSafetyEnabled: same reasoning as emitOrphanFuncReqsHints — a downstream
        // consumer's need for this carrier doesn't depend on this module's own setting.
        val returnFqn = targetClass.fqNameWhenAvailable?.asString()
        // Key on (return type, qualifier): two qualified providers of the SAME type
        // are ordinary Koin, and keying on the type alone dropped the second one's
        // carrier while making both decode the first one's requirements.
        val carrierQualifier = qualifierExtractor.extractFromDeclaration(definition.irFunction)
            ?.let { qualifierDiscriminator(it) }
        if (returnFqn != null && emittedFuncReqsReturnFqns.add("$returnFqn|${carrierQualifier ?: ""}")) {
            val reqHint = createFuncReqsHintFunction(targetClass, definition.requirements, carrierQualifier)
            if (reqHint != null) {
                hintFunctions.add(reqHint)
                KoinPluginLogger.debug { "    + funcreqs carrier: $returnFqn${carrierQualifier?.let { " @$it" } ?: ""} (${reqHint.parameters.size} requirement(s))" }
            }
            // No bare "compatibility" carrier for a qualified provider (#96): the bare name
            // belongs to the unqualified provider of this type. Sharing it let a qualified provider's
            // requirements leak onto an unqualified one (false KOIN-D004/D001), or take its slot and
            // hide its real KOIN-D001. On this scan path the discovery hint and this carrier read the
            // qualifier with the same extractor, so the consumer's qualified lookup finds the exact one.
        }

        // Top-level functions extract qualifier from the function declaration
        val funcQualifier = qualifierExtractor.extractFromDeclaration(definition.irFunction)
        if (funcQualifier == null) {
            // Unqualified: legacy shared-name overload keyed on target type (today's behavior)
            val hintName = KoinModuleFirGenerator.moduleScanFunctionHintFunctionName(sanitizedModuleId, defTypeStr)
            val func = createHintFunction(hintName, targetClass, definition.bindings, definition.scopeClass, null)
            if (func != null) hintFunctions.add(func)
            KoinPluginLogger.debug { "    + componentscanfunc hint (unqualified): ${targetClass.name} ($defTypeStr)" }
        } else {
            // Qualified: per-qualifier entry under unique name to avoid signature clashes
            // when multiple functions share the same target type (e.g., Unit-returning initializers).
            val discriminator = qualifierDiscriminator(funcQualifier)
            qualifiedEntriesByDefType.getOrPut(defTypeStr) { LinkedHashSet() }.add(discriminator)
            val entryKey = qualifiedEntryKey(sanitizedModuleId, defTypeStr, targetClass, discriminator)
            if (!emittedQualifiedEntryKeys.add(entryKey)) {
                // Two source funcs with the same (target, qualifier) — Koin-level duplicate binding.
                // Silent-skip here; runtime will still raise if both are actually needed.
                KoinPluginLogger.debug { "    ! duplicate qualifier '$discriminator' for $defTypeStr in ${moduleClass.irClass.name} — skipping second entry" }
            } else {
                val entryName = KoinModuleFirGenerator.moduleScanFunctionEntryHintName(sanitizedModuleId, defTypeStr, discriminator)
                val func = createHintFunction(entryName, targetClass, definition.bindings, definition.scopeClass, funcQualifier)
                if (func != null) hintFunctions.add(func)
                KoinPluginLogger.debug { "    + componentscanfunc entry: ${targetClass.name} ($defTypeStr) qualifier=${funcQualifier.debugString()} -> $entryName" }
            }
        }
    }

    /**
     * Re-published scan hint for a [Definition.ClassDef], [Definition.ExternalFunctionDef] or a
     * dependency's [Definition.TopLevelFunctionDef] under [sanitizedModuleId] — shared by the scan
     * loop below and [relayIncludedModuleHints]. A class
     * goes under the class-scan name; a function provider under the function-scan names (shared name
     * when unqualified, per-qualifier entry recorded in [qualifiedEntriesByDefType] for the roster),
     * or the consumer would rebuild it as a class and validate its return type's constructor (#114).
     * Null for any other definition kind (those aren't scan-hint-shaped).
     */
    private fun scanHintFor(
        definition: Definition,
        sanitizedModuleId: String,
        qualifiedEntriesByDefType: MutableMap<String, LinkedHashSet<String>>,
    ): IrSimpleFunction? {
        val defTypeStr = definitionTypeToString(definition.definitionType)
        return when (definition) {
            is Definition.ClassDef -> createHintFunction(
                KoinModuleFirGenerator.moduleScanHintFunctionName(sanitizedModuleId, defTypeStr),
                definition.returnTypeClass,
                definition.bindings,
                definition.scopeClass,
                definition.qualifier ?: qualifierExtractor.extractFromClass(definition.irClass),
            )
            is Definition.ExternalFunctionDef, is Definition.TopLevelFunctionDef ->
                functionScanHintFor(definition, defTypeStr, sanitizedModuleId, qualifiedEntriesByDefType)
            else -> null
        }?.eraseTypesThisModuleCannotName(context) // relays and scans reaching into a dependency
    }

    private fun functionScanHintFor(
        definition: Definition,
        defTypeStr: String,
        sanitizedModuleId: String,
        qualifiedEntriesByDefType: MutableMap<String, LinkedHashSet<String>>,
    ): IrSimpleFunction? {
        val qualifier = resolvedQualifierFor(definition)
        val hintName =
            functionScanHintName(definition, qualifier, defTypeStr, sanitizedModuleId, qualifiedEntriesByDefType)
        val hint = hintName?.let {
            createHintFunction(
                it,
                definition.returnTypeClass,
                definition.bindings,
                definition.scopeClass,
                qualifier,
            )
        }
        // Carry the provider's requirements in the entry itself: its own carrier sits in a module
        // a consumer two hops away can't see (#114). Older consumers ignore these parameters.
        hint?.let { function ->
            val mustValidate = definition.requirements.filter { it.requiresValidation() }
            requirementParams(mustValidate, function.name.asString()) { name, type ->
                hintValueParameter(function, name, type)
            }?.let { function.parameters = function.parameters + it }
        }
        return hint
    }

    /** Shared name when unqualified; per-qualifier entry when qualified; null for a duplicate (type, qualifier). */
    private fun functionScanHintName(
        definition: Definition,
        qualifier: QualifierValue?,
        defTypeStr: String,
        sanitizedModuleId: String,
        qualifiedEntriesByDefType: MutableMap<String, LinkedHashSet<String>>,
    ): Name? {
        qualifier ?: return KoinModuleFirGenerator.moduleScanFunctionHintFunctionName(sanitizedModuleId, defTypeStr)
        val discriminator = qualifierDiscriminator(qualifier)
        qualifiedEntriesByDefType.getOrPut(defTypeStr) { LinkedHashSet() }.add(discriminator)
        val entryKey = qualifiedEntryKey(sanitizedModuleId, defTypeStr, definition.returnTypeClass, discriminator)
        return KoinModuleFirGenerator.moduleScanFunctionEntryHintName(sanitizedModuleId, defTypeStr, discriminator)
            .takeIf { emittedQualifiedEntryKeys.add(entryKey) }
    }

    /**
     * Create a hint function (without adding to any file).
     * Encodes target type + optional bindings/scope as additional value parameters
     * (binding0: I1, binding1: I2, scope: ScopeClass) for cross-module discovery.
     * Returns null if the target class type cannot be resolved.
     */
    private fun createHintFunction(
        hintName: Name,
        targetClass: IrClass,
        bindings: List<IrClass> = emptyList(),
        scopeClass: IrClass? = null,
        qualifier: QualifierValue? = null
    ): IrSimpleFunction? {
        val function = context.irFactory.createKoinHintFunction(
            name = hintName,
            returnType = context.irBuiltIns.unitType,
        )

        val params = mutableListOf<IrValueParameter>()

        // Primary parameter: contributed target type (erased to raw form for generics — see #18)
        val contributedParam = context.irFactory.createValueParameter(
            startOffset = UNDEFINED_OFFSET,
            endOffset = UNDEFINED_OFFSET,
            origin = IrDeclarationOrigin.DEFINED,
            name = Name.identifier("contributed"),
            type = targetClass.hintParameterType(context),
            isAssignable = false,
            symbol = IrValueParameterSymbolImpl(),
            kind = IrParameterKind.Regular,
            varargElementType = null,
            isCrossinline = false,
            isNoinline = false,
            isHidden = false
        )
        contributedParam.parent = function
        params.add(contributedParam)

        // Binding parameters: binding0: I1, binding1: I2, ...
        bindings.distinctBy { it.fqNameWhenAvailable }.forEachIndexed { index, binding ->
            val bindingParam = context.irFactory.createValueParameter(
                startOffset = UNDEFINED_OFFSET,
                endOffset = UNDEFINED_OFFSET,
                origin = IrDeclarationOrigin.DEFINED,
                name = Name.identifier("binding$index"),
                type = binding.hintParameterType(context),
                isAssignable = false,
                symbol = IrValueParameterSymbolImpl(),
                kind = IrParameterKind.Regular,
                varargElementType = null,
                isCrossinline = false,
                isNoinline = false,
                isHidden = false
            )
            bindingParam.parent = function
            params.add(bindingParam)
        }

        // Scope parameter: scope: ScopeClass
        if (scopeClass != null) {
            val scopeParam = context.irFactory.createValueParameter(
                startOffset = UNDEFINED_OFFSET,
                endOffset = UNDEFINED_OFFSET,
                origin = IrDeclarationOrigin.DEFINED,
                name = Name.identifier("scope"),
                type = scopeClass.defaultType,
                isAssignable = false,
                symbol = IrValueParameterSymbolImpl(),
                kind = IrParameterKind.Regular,
                varargElementType = null,
                isCrossinline = false,
                isNoinline = false,
                isHidden = false
            )
            scopeParam.parent = function
            params.add(scopeParam)
        }

        // Qualifier metadata: encode @Named/@Qualifier so cross-module discovery can recover it
        // even when the original meta-annotation doesn't survive in Kotlin metadata.
        when (qualifier) {
            is QualifierValue.StringQualifier -> {
                val qParam = context.irFactory.createValueParameter(
                    startOffset = UNDEFINED_OFFSET,
                    endOffset = UNDEFINED_OFFSET,
                    origin = IrDeclarationOrigin.DEFINED,
                    name = Name.identifier("qualifier_${KoinPluginConstants.sanitizeQualifierName(qualifier.name)}"),
                    type = context.irBuiltIns.unitType,
                    isAssignable = false,
                    symbol = IrValueParameterSymbolImpl(),
                    kind = IrParameterKind.Regular,
                    varargElementType = null,
                    isCrossinline = false,
                    isNoinline = false,
                    isHidden = false
                )
                qParam.parent = function
                params.add(qParam)
            }
            is QualifierValue.TypeQualifier -> {
                val qParam = context.irFactory.createValueParameter(
                    startOffset = UNDEFINED_OFFSET,
                    endOffset = UNDEFINED_OFFSET,
                    origin = IrDeclarationOrigin.DEFINED,
                    name = Name.identifier("qualifierType"),
                    type = qualifier.irClass.defaultType,
                    isAssignable = false,
                    symbol = IrValueParameterSymbolImpl(),
                    kind = IrParameterKind.Regular,
                    varargElementType = null,
                    isCrossinline = false,
                    isNoinline = false,
                    isHidden = false
                )
                qParam.parent = function
                params.add(qParam)
            }
            null -> {}
        }

        function.parameters = params
        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())
        function.addDeprecatedHiddenAnnotation(context)

        return function
    }

    /**
     * Stable string discriminator for a qualifier. Used both in the per-qualifier entry hint name
     * (`componentscanfunc_..._single__q_<discriminator>`) and as the roster's parameter name
     * (`q_<discriminator>`). Must be reversible and produce a valid Kotlin identifier.
     */
    private fun qualifierDiscriminator(qualifier: QualifierValue): String = when (qualifier) {
        is QualifierValue.StringQualifier -> KoinPluginConstants.sanitizeQualifierName(qualifier.name)
        is QualifierValue.TypeQualifier -> KoinPluginConstants.sanitizeQualifierName(
            qualifier.irClass.fqNameWhenAvailable?.asString() ?: qualifier.irClass.name.asString()
        )
    }

    /**
     * Completion marker. From the module itself: its @ComponentScan found nothing. From a
     * relay: the whole module resolved complete and empty. Either way, no scan entry is missing.
     */
    private fun emptyScanMarker(sanitizedModuleId: String): IrSimpleFunction =
        createRosterHintFunction(KoinModuleFirGenerator.moduleScanEmptyHintName(sanitizedModuleId), emptyList())

    /** A completion marker for [moduleFqName] is visible (see [emptyScanMarker]). */
    private fun scanDeclaredEmpty(moduleFqName: String): Boolean {
        val sanitizedId = KoinModuleFirGenerator.sanitizeModuleIdForHint(ClassId.topLevel(FqName(moduleFqName)))
        val markerName = KoinModuleFirGenerator.moduleScanEmptyHintName(sanitizedId)
        return cachedReferenceFunctions(CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, markerName)).isNotEmpty()
    }

    /**
     * Create a roster hint function whose parameter names enumerate the per-qualifier entry
     * discriminators for a given (moduleId, defType). All parameters are `Unit`-typed; the names
     * are the payload. Consumer reads the names to find which per-qualifier entries to look up.
     */
    private fun createRosterHintFunction(hintName: Name, sanitizedQualifiers: List<String>): IrSimpleFunction {
        val function = context.irFactory.createKoinHintFunction(
            name = hintName,
            returnType = context.irBuiltIns.unitType,
        )

        val params = sanitizedQualifiers.mapIndexed { index, sanitized ->
            context.irFactory.createValueParameter(
                startOffset = UNDEFINED_OFFSET,
                endOffset = UNDEFINED_OFFSET,
                origin = IrDeclarationOrigin.DEFINED,
                name = Name.identifier("${KoinPluginConstants.COMPONENT_SCAN_FUNCTION_ROSTER_PARAM_PREFIX}$sanitized"),
                type = context.irBuiltIns.unitType,
                isAssignable = false,
                symbol = IrValueParameterSymbolImpl(),
                kind = IrParameterKind.Regular,
                varargElementType = null,
                isCrossinline = false,
                isNoinline = false,
                isHidden = false
            ).also { it.parent = function }
        }

        function.parameters = params
        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())
        function.addDeprecatedHiddenAnnotation(context)

        return function
    }

    /** Includes-edge hint (see [KoinPluginConstants.ANNOTATION_INCLUDES_HINT_PREFIX]): one
     *  `module_<id>: Unit` marker per included module id. Null when there's nothing to publish. */
    private fun createIncludesHintFunction(hintName: Name, includedModuleIds: List<String>): IrSimpleFunction? {
        val included = includedModuleIds.distinct()
        if (included.isEmpty()) return null

        val function = context.irFactory.createKoinHintFunction(
            name = hintName,
            returnType = context.irBuiltIns.unitType,
        )

        val params = included.map { includedId ->
            context.irFactory.createValueParameter(
                startOffset = UNDEFINED_OFFSET,
                endOffset = UNDEFINED_OFFSET,
                origin = IrDeclarationOrigin.DEFINED,
                name = Name.identifier("${KoinPluginConstants.DSL_MODULE_PARAM_PREFIX}${includedId.replace('.', '$')}"),
                type = context.irBuiltIns.unitType,
                isAssignable = false,
                symbol = IrValueParameterSymbolImpl(),
                kind = IrParameterKind.Regular,
                varargElementType = null,
                isCrossinline = false,
                isNoinline = false,
                isHidden = false
            ).also { it.parent = function }
        }

        function.parameters = params
        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())
        function.addDeprecatedHiddenAnnotation(context)

        return function
    }

    /**
     * A3 Gate-3 — create the function-requirements carrier hint for a function-based provider:
     * `funcreqs_<flat-return-fqn>(param0: T0, param1: T1, …)`, one value parameter per MUST-VALIDATE
     * requirement, mirroring the typed-mirror shape of [InjectedParamHintGenerator]. The hint IS the
     * shape — the consumer rebuilds [Definition.ExternalFunctionDef.requirements] by walking these
     * value parameters (see [addFuncReqsToExternalDef]). See [KoinPluginConstants.FUNCTION_REQS_HINT_PREFIX].
     *
     * Cut-1 scope (deliberately conservative — never degrade silently):
     *  - Only requirements where `requiresValidation()` is true are carried (nullable / @InjectedParam
     *    / @Provided / @ScopeId / @Property / defaulted params need no provider, so they are omitted;
     *    a rebuilt requirement therefore validates iff the original did).
     *  - Only UNQUALIFIED requirements are encodable today. If ANY carried requirement has a
     *    @Named/@Qualifier qualifier, or a required type that can't be resolved to a hint param type,
     *    the WHOLE hint is skipped (returns null) — the provider stays a requirements-empty
     *    ExternalFunctionDef at the consumer, i.e. today's behavior, never a wrong partial. Per-
     *    requirement qualifier encoding is a tracked follow-up.
     *
     * @return the hint function, or null when there is nothing safe to carry (see above).
     */
    private fun createFuncReqsHintFunction(
        returnTypeClass: IrClass,
        requirements: List<Requirement>,
        qualifierDiscriminator: String? = null,
    ): IrSimpleFunction? {
        val returnFqn = returnTypeClass.fqNameWhenAvailable?.asString() ?: return null
        val toCarry = requirements.filter { it.requiresValidation() }
        if (toCarry.isEmpty()) return null

        val hintName = Name.identifier(
            KoinPluginConstants.funcReqsHintFunctionName(returnFqn, qualifierDiscriminator)
        )
        val function = context.irFactory.createKoinHintFunction(
            name = hintName,
            returnType = context.irBuiltIns.unitType,
        )

        fun hintParam(paramName: String, type: org.jetbrains.kotlin.ir.types.IrType) =
            hintValueParameter(function, paramName, type)

        // Encoding (cut-2 — see [discoverFuncReqsForExternalDef] for the mirror decode). Each
        // must-validate requirement emits, in order:
        //   r_<sanitized-paramName> : <required type>        — the requirement (name round-trips
        //                                                       the original param name for D001)
        // followed by AT MOST ONE adjacent qualifier companion (reserved prefixes, decoder ties it
        // to the preceding r_ by position):
        //   qn_<sanitized-value>    : Unit                   — @Named / string @Qualifier value
        //   qt                      : <qualifier annotation>  — typed @Qualifier(T::class)
        // and, for a Lazy<T> requirement, an adjacent flag companion (GH #115):
        //   lz                      : Unit                   — Lazy edge, skipped by cycle detection
        //                                                       (without it: false KOIN-D004)
        val params = requirementParams(toCarry, returnFqn, ::hintParam) ?: return null
        if (params.isEmpty()) return null

        function.parameters = params
        function.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, emptyList())
        function.addDeprecatedHiddenAnnotation(context)
        return function.eraseTypesThisModuleCannotName(context)
    }

    /**
     * The `r_` / `qn_` / `qt` / `lz` encoding of [requirements] (see [createFuncReqsHintFunction]),
     * built with [hintParam]. Null when a required type can't be named here: a partial list would
     * validate the wrong graph.
     */
    private fun requirementParams(
        requirements: List<Requirement>,
        logOwner: String,
        hintParam: (String, org.jetbrains.kotlin.ir.types.IrType) -> IrValueParameter,
    ): List<IrValueParameter>? {
        val params = mutableListOf<IrValueParameter>()
        for (req in requirements) {
            // A class off this classpath (re-relayed from 2+ hops) still has its id: keep it.
            val reqClass = req.typeKey.classId?.let { hintClasses.classOrStub(it) } ?: run {
                KoinPluginLogger.debug { "    requirements SKIP for $logOwner: '${req.paramName}' type not nameable" }
                return null
            }
            params.add(hintParam("r_${KoinPluginConstants.sanitizeQualifierName(req.paramName)}", reqClass.hintParameterType(context)))
            if (req.isLazy) params.add(hintParam("lz", context.irBuiltIns.unitType))
            when (val q = req.qualifier) {
                is QualifierValue.StringQualifier ->
                    params.add(hintParam("qn_${KoinPluginConstants.sanitizeQualifierName(q.name)}", context.irBuiltIns.unitType))
                is QualifierValue.TypeQualifier ->
                    params.add(hintParam("qt", q.irClass.hintParameterType(context)))
                null -> {}
            }
        }
        return params
    }

    private fun hintValueParameter(
        function: IrSimpleFunction,
        paramName: String,
        type: org.jetbrains.kotlin.ir.types.IrType,
    ): IrValueParameter = context.irFactory.createValueParameter(
        startOffset = UNDEFINED_OFFSET,
        endOffset = UNDEFINED_OFFSET,
        origin = IrDeclarationOrigin.DEFINED,
        name = Name.identifier(paramName),
        type = type,
        isAssignable = false,
        symbol = IrValueParameterSymbolImpl(),
        kind = IrParameterKind.Regular,
        varargElementType = null,
        isCrossinline = false,
        isNoinline = false,
        isHidden = false,
    ).also { it.parent = function }

    /** A function provider's requirements: carried in its own hint when relayed, else from its carrier. */
    private fun requirementsFromHint(
        params: List<IrValueParameter>,
        returnTypeClass: IrClass,
        qualifier: QualifierValue?,
    ): List<Requirement> =
        decodeRequirementParams(params).ifEmpty { discoverFuncReqsForExternalDef(returnTypeClass, qualifier) }

    /** Reverse of [requirementParams]: requirements read from a hint's parameters, in order. */
    private fun decodeRequirementParams(params: List<IrValueParameter>): List<Requirement> {
        val reqs = mutableListOf<Requirement>()
        for (p in params) {
            val name = p.name.asString()
            when {
                name.startsWith("r_") -> reqs.add(
                    Requirement(
                        typeKey = hintClasses.parameterClass(params, p)
                            ?.let { TypeKey(ParameterAnalyzer.classIdFromIrClass(it), it.fqNameWhenAvailable) }
                            ?: ParameterAnalyzer.typeKeyFromType(p.type),
                        paramName = KoinPluginConstants.unsanitizeQualifierName(name.removePrefix("r_")),
                        isNullable = false,
                        hasDefault = false,
                        isInjectedParam = false,
                        isProvided = false,
                        isScopeId = false,
                        scopeIdName = null,
                        isLazy = false,
                        isList = false,
                        isProperty = false,
                        propertyKey = null,
                        qualifier = null,
                    ),
                )
                // Companions attach to the most recent requirement (positional adjacency).
                name.startsWith("qn_") && reqs.isNotEmpty() -> {
                    val v = KoinPluginConstants.unsanitizeQualifierName(name.removePrefix("qn_"))
                    reqs[reqs.lastIndex] = reqs.last().copy(qualifier = QualifierValue.StringQualifier(v))
                }
                name == "qt" && reqs.isNotEmpty() -> {
                    val qClass = hintClasses.parameterClass(params, p)
                    if (qClass != null) reqs[reqs.lastIndex] = reqs.last().copy(qualifier = QualifierValue.TypeQualifier(qClass))
                }
                name == "lz" && reqs.isNotEmpty() -> reqs[reqs.lastIndex] = reqs.last().copy(isLazy = true)
            }
        }
        return reqs
    }

    /**
     * A3 Gate-3 (1b) — emit `funcreqs_*` carrier hints for ORPHAN top-level function providers.
     *
     * [generateModuleScanHints] only emits funcreqs for functions a local @ComponentScan module owns.
     * A top-level @Single fun that no local module scans is an ORPHAN: its discovery hint
     * (definition_function_*) is FIR-generated so a downstream scanner still finds it, but without a
     * funcreqs hint the downstream sees a requirements-empty ExternalFunctionDef → its transitive deps
     * are silently unvalidated. This emits the missing carrier, once per return type (shared
     * [emittedFuncReqsReturnFqns] dedupe; runs after the scan pass so only true orphans remain), into
     * a synthetic hint file anchored on the function's own source (stable path for IC — issue #32).
     */
    private fun emitOrphanFuncReqsHints(moduleFragment: IrModuleFragment) {
        for (fn in definitionTopLevelFunctions) {
            val returnFqn = fn.returnTypeClass.fqNameWhenAvailable?.asString() ?: continue
            val carrierQualifier = qualifierExtractor.extractFromDeclaration(fn.irFunction)
                ?.let { qualifierDiscriminator(it) }
            // Same (return type, qualifier) key as the scan path above.
            if (!emittedFuncReqsReturnFqns.add("$returnFqn|${carrierQualifier ?: ""}")) continue
            val reqs = parameterAnalyzer.analyzeFunction(fn.irFunction)
            val hint = createFuncReqsHintFunction(fn.returnTypeClass, reqs, carrierQualifier) ?: continue

            val firModuleData = extractFirModuleData(fn.returnTypeClass)
                ?: moduleFragment.files.firstNotNullOfOrNull { f ->
                    when (val m = f.metadata) {
                        is FirMetadataSource.File -> m.fir.moduleData
                        is FirMetadataSource.Class -> m.fir.moduleData
                        else -> null
                    }
                }
                ?: run {
                    KoinPluginLogger.debug { "    funcreqs (orphan) SKIP for $returnFqn: no FIR module data" }
                    continue
                }

            val producerFile = fn.irFunction.fileOrNull?.fileEntry?.name
            val sourceFileEntry = try {
                fn.returnTypeClass.fileEntry
            } catch (_: NotImplementedError) {
                null
            }
            val basePath = producerFile
                ?: sourceFileEntry?.name
                ?: moduleFragment.files.minByOrNull { it.fileEntry.name }?.fileEntry?.name
                ?: "/synthetic"
            // File name must carry the qualifier for the same reason the function name does: two
            // qualified orphan providers of one return type would otherwise produce two IrFiles with
            // one name, hence duplicate facade classes. The emit-once set used to mask this by
            // allowing only one carrier per return type. No moduleId in the hash — funcreqs carriers
            // are deliberately unscoped by Gradle module (see the dedup comment above this loop).
            val fileName = HintFileNaming.fileName("koin_funcreqs_", returnFqn, carrierQualifier)
            addHintFunctions(
                context,
                moduleFragment,
                listOf(hint),
                firModuleData,
                basePath,
                fileName,
                sourceBacked = producerFile != null,
            )
            KoinPluginLogger.debug { "    + funcreqs carrier (orphan): $returnFqn (${hint.parameters.size} requirement(s))" }
        }
    }

    /**
     * Relay `@Configuration("default")` modules visible only via THIS compilation's own classpath —
     * same root cause and shape as [relayIncludedModuleHints]'s includes() carrier: `configuration_*`
     * hints are unconditional at FIR time, but discovery only queries the CURRENT compilation's
     * classpath, so a module 2+ `implementation` hops away is never found. Scoped to the "default"
     * label (the common case, no explicit `configurations=[...]`) — a custom-labeled module 2+ hops
     * away isn't covered; relaying every label ever used would need enumerating labels this
     * compilation has no way to know in advance. Tracked as a follow-up, not silently claimed.
     */
    private fun relayConfigurationHints(moduleFragment: IrModuleFragment) {
        val label = KoinPluginConstants.DEFAULT_LABEL
        val hintName = KoinModuleFirGenerator.hintFunctionNameForLabel(label)
        val visible = cachedReferenceFunctions(CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName))
        if (visible.isEmpty()) return

        val localFqNames = moduleClasses.mapNotNullTo(mutableSetOf()) { it.irClass.fqNameWhenAvailable?.asString() }
        val toRelay = mutableListOf<IrClass>()
        for (hintFuncSymbol in visible) {
            val params = hintFuncSymbol.owner.regularParameters
            val moduleClass = params.firstOrNull()?.let { hintClasses.parameterClass(params, it) } ?: continue
            val fqName = moduleClass.fqNameWhenAvailable?.asString() ?: continue
            if (fqName in localFqNames) continue // FIR already emitted its own hint
            if (!relayedConfigurationModuleFqNames.add(fqName)) continue
            toRelay.add(moduleClass)
        }
        if (toRelay.isEmpty()) return

        val hints = toRelay.mapNotNullTo(mutableListOf()) {
            createHintFunction(hintName, it)?.eraseTypesThisModuleCannotName(context)
        }
        // The module hint alone only makes the module discoverable — without also relaying its own
        // definitions, it resolves as an empty external stub, DependencyModuleResult.isComplete comes
        // back false, and validateFullGraph's fail-open policy withholds validation for the WHOLE
        // entry point, not just this module.
        for (moduleClass in toRelay) {
            moduleClass.fqNameWhenAvailable?.asString()?.let { relayIncludedModuleHints(it, hints) }
        }
        if (hints.isEmpty()) return

        val firModuleData = toRelay.firstNotNullOfOrNull { extractFirModuleData(it) }
            ?: moduleFragment.files.firstNotNullOfOrNull { f ->
                when (val m = f.metadata) {
                    is FirMetadataSource.File -> m.fir.moduleData
                    is FirMetadataSource.Class -> m.fir.moduleData
                    else -> null
                }
            }
        if (firModuleData == null) {
            KoinPluginLogger.debug { "    WARN: relayConfigurationHints: no FIR module data, skipping ${hints.size} hint(s)" }
            return
        }

        val basePath = moduleFragment.files.minByOrNull { it.fileEntry.name }?.fileEntry?.name ?: "/synthetic"
        val fileName = HintFileNaming.fileName("koin_hints_configrelay_", KoinPluginLogger.moduleId, label)
        // Relayed from dependencies, not from basePath's source: not source-backed (see addHintFunctions).
        addHintFunctions(
            context,
            moduleFragment,
            hints,
            firModuleData,
            basePath,
            fileName,
            sourceBacked = false,
        )
        KoinPluginLogger.debug {
            "    + relayed ${hints.size} @Configuration($label) hint(s): ${toRelay.mapNotNull { it.fqNameWhenAvailable?.asString() }}"
        }
    }

    /** Compilation-wide dedupe for [relayConfigurationHints]. */
    private val relayedConfigurationModuleFqNames = mutableSetOf<String>()

    /**
     * A3 Gate-3 — rebuild a cross-module function provider's requirements from its `funcreqs_*`
     * carrier hint (see [createFuncReqsHintFunction] for the mirror encode). Walks the hint's value
     * parameters in order: each `r_*` param begins a must-validate [Requirement] (typeKey from its
     * type, paramName un-sanitized from its name); an immediately-following `qn_*` / `qt` companion
     * attaches a string / typed qualifier to it. All runtime flags are zeroed, so a rebuilt
     * requirement's `requiresValidation()` is true exactly as the provider's original was.
     *
     * Returns emptyList() when no carrier hint exists — the provider had no must-validate
     * requirements, or the hint was skipped (unresolvable type). In both cases the
     * [Definition.ExternalFunctionDef] stays provider-only, i.e. today's behavior (never a wrong
     * partial). Keyed by return-type FqName, the same key the consumer resolves the provider by.
     */
    private fun discoverFuncReqsForExternalDef(
        returnTypeClass: IrClass,
        qualifier: QualifierValue? = null,
    ): List<Requirement> {
        val returnFqn = returnTypeClass.fqNameWhenAvailable?.asString() ?: return emptyList()
        // Must mirror the producer's key exactly — see KoinPluginConstants.funcReqsHintFunctionName.
        val hintName = Name.identifier(
            KoinPluginConstants.funcReqsHintFunctionName(returnFqn, qualifier?.let { qualifierDiscriminator(it) })
        )
        // Exact name only: the bare carrier is another (unqualified) provider's, never a fallback.
        // No carrier: the provider has no requirement to carry, or (orphan path, see KTZ ticket on
        // FIR-derived qualifiers) the consumer's qualifier differs from the producer's.
        val hintFunc = context.referenceFunctions(
            CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName)
        ).firstOrNull()?.owner ?: return emptyList()

        val reqs = decodeRequirementParams(hintFunc.regularParameters)
        if (reqs.isNotEmpty()) {
            KoinPluginLogger.debug {
                "      funcreqs decoded for $returnFqn: ${reqs.size} req(s) [${reqs.joinToString { it.typeKey.render() + (it.qualifier?.let { q -> " " + qualifierDisplayForLog(q) } ?: "") }}]"
            }
        }
        return reqs
    }

    private fun qualifierDisplayForLog(q: QualifierValue): String = when (q) {
        is QualifierValue.StringQualifier -> "@Named(\"${q.name}\")"
        is QualifierValue.TypeQualifier -> "@Qualifier(${q.irClass.name}::class)"
    }

    /** Extract FIR module data from an IR class's metadata. */
    private fun extractFirModuleData(irClass: IrClass): FirModuleData? {
        return when (val src = irClass.metadata) {
            is FirMetadataSource.Class -> src.fir.moduleData
            is FirMetadataSource.Function -> src.fir.moduleData
            is FirMetadataSource.File -> src.fir.moduleData
            else -> null
        }
    }

    /**
     * Build a deterministic file name for a hint function.
     * Uses the target class package + class name + hint name to avoid collisions.
     */
    private fun buildHintFileName(targetClassId: ClassId, hintName: Name): String {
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
     * Check if a class has the @Configuration annotation.
     */
    private fun hasConfigurationAnnotation(irClass: IrClass): Boolean {
        return irClass.annotations.any {
            it.type.classFqName?.asString() == KoinAnnotationFqNames.CONFIGURATION.asString()
        }
    }

    /**
     * Convert DefinitionType enum to the string constant used in hint function names.
     */
    private fun definitionTypeToString(type: DefinitionType): String {
        return when (type) {
            DefinitionType.SINGLE -> KoinModuleFirGenerator.DEF_TYPE_SINGLE
            DefinitionType.FACTORY -> KoinModuleFirGenerator.DEF_TYPE_FACTORY
            DefinitionType.SCOPED -> KoinModuleFirGenerator.DEF_TYPE_SCOPED
            DefinitionType.VIEW_MODEL -> KoinModuleFirGenerator.DEF_TYPE_VIEWMODEL
            DefinitionType.WORKER -> KoinModuleFirGenerator.DEF_TYPE_WORKER
        }
    }

    /**
     * Create the module extension function (without body).
     * The body is filled in a second pass.
     */
    private fun createModuleFunction(
        moduleClass: ModuleClass,
        containingFile: IrFile,
        member: Boolean = false,
    ): IrSimpleFunction? {
        val moduleClassSymbol = koinModuleClassSymbol ?: return null
        val moduleType = moduleClassSymbol.owner.defaultType

        val name = if (member) moduleClass.irClass.collectorMemberName("__koinOwnModule") else Name.identifier("module")
        val function = context.irFactory.createKoinHintFunction(
            name = name,
            returnType = moduleType,
        )
        function.parent = if (member) moduleClass.irClass else containingFile

        // Extension receiver parameter (e.g., MyModule)
        val receiverType = moduleClass.irClass.defaultType
        val extensionReceiverParam = context.irFactory.createValueParameter(
            startOffset = UNDEFINED_OFFSET,
            endOffset = UNDEFINED_OFFSET,
            origin = IrDeclarationOrigin.DEFINED,
            name = Name.special("<this>"),
            type = receiverType,
            isAssignable = false,
            symbol = IrValueParameterSymbolImpl(),
            kind = if (member) IrParameterKind.DispatchReceiver else IrParameterKind.ExtensionReceiver,
            varargElementType = null,
            isCrossinline = false,
            isNoinline = false,
            isHidden = false,
        )
        extensionReceiverParam.parent = function
        function.parameters = listOf(extensionReceiverParam)

        return function
    }

    /**
     * Find the module extension function for a given module class.
     * Searches all files in the module fragment for a function named "module"
     * with extension receiver matching the target class.
     */
    private fun findModuleFunction(moduleFragment: IrModuleFragment, moduleClass: IrClass): IrSimpleFunction? {
        val targetFqName = moduleClass.fqNameWhenAvailable?.asString()
        for (file in moduleFragment.files) {
            for (func in file.declarations.filterIsInstance<IrSimpleFunction>()) {
                if (func.name.asString() != "module") continue
                val receiverFqName = func.extensionReceiverParam?.type?.classFqName?.asString()
                if (receiverFqName == targetFqName) {
                    return func
                }
            }
        }
        return null
    }

    /**
     * Check if a module() function already exists for this class in compiled dependencies.
     * This is used to avoid creating duplicate functions when test sources include main sources.
     */
    private fun findExistingModuleFunctionInDependencies(moduleClass: IrClass): IrSimpleFunction? {
        val packageName = if (flattenModules) moduleClass.packageFqName else moduleClass.fqNameWhenAvailable?.parent()
        packageName ?: return null

        // Query existing module() functions in this package
        val candidates = context.referenceFunctions(
            CallableId(packageName, Name.identifier("module"))
        )

        // Look for a function with matching extension receiver that's NOT from current compilation
        // (i.e., its parent is IrExternalPackageFragmentImpl, not IrFile)
        for (candidate in candidates) {
            val func = candidate.owner
            val extensionReceiverType = func.extensionReceiverParam?.type
            val receiverFqName = (extensionReceiverType?.classifierOrNull as? IrClassSymbol)?.owner?.fqNameWhenAvailable

            if (receiverFqName == moduleClass.fqNameWhenAvailable) {
                // Check if this function is from a compiled dependency (not current compilation)
                val parent = func.parent
                if (parent !is IrFile) {
                    // It's from IrExternalPackageFragmentImpl - a compiled dependency
                    return func
                }
            }
        }
        return null
    }

    internal val collector by lazy {
        koinModuleClass?.takeIf { flattenModules }?.let { ModuleCollector(context, it.defaultType, lookupTracker) }
    }

    private fun generateCollector(function: IrSimpleFunction, moduleClass: ModuleClass) {
        val type = moduleClass.irClass
        val file = type.fileOrNull
        // Interface bodies can be moved to DefaultImpls by JVM lowering.
        // Oversized collectors use the existing module() fallback for the whole subtree.
        // Without koin-core, the standard body reports KOIN-A003.
        val supportsCollector =
            !type.isExpect && !type.isInterface && koinModuleClassSymbol != null &&
                moduleClass.includedModules.sumOf { it.edgeBytes() } <= MAX_COLLECTED_BYTES
        if (!supportsCollector || file == null || type.hasCollectorNameClash()) {
            fillFunctionBody(function, moduleClass)
            return
        }
        val own = if (moduleClass.includedModules.isEmpty()) {
            fillFunctionBody(function, moduleClass)
            function
        } else {
            val local = createModuleFunction(moduleClass, file, member = true) ?: return
            local.addDeprecatedHiddenAnnotation(context)
            type.declarations.add(local)
            fillFunctionBody(local, moduleClass, includeChildren = false)
            val builder = DeclarationIrBuilder(context, function.symbol)
            function.body = builder.irBlockBody {
                val module = irTemporary(
                    irCall(local.symbol).apply {
                        dispatchReceiver = irGet(function.parameters.single())
                    },
                )
                for (child in moduleClass.includedModules) {
                    buildIncludesCall(child, module, builder)?.let { +it }
                }
                +irReturn(irGet(module))
            }
            local
        }
        createModuleFunction(moduleClass, file, member = true)?.let { collect ->
            collector?.emit(collect, own, moduleClass.includedModules, ::buildIncludedModule)
        }
    }

    private fun fillFunctionBody(function: IrSimpleFunction, moduleClass: ModuleClass, includeChildren: Boolean = true) {
        val definitions = collectAllDefinitions(moduleClass)
        KoinPluginLogger.debug { "  Filling body for ${moduleClass.irClass.name}.module(): ${definitions.size} definitions, ${moduleClass.includedModules.size} includes" }

        // Must generate body for FIR-generated functions even if no definitions
        // Empty modules with @ComponentScan scan other modules at runtime
        // Skip ONLY if we created this function and there's nothing to generate
        val isFirGenerated = function.body == null
        if (definitions.isEmpty() && moduleClass.includedModules.isEmpty() && !isFirGenerated) {
            KoinPluginLogger.debug { "    -> Skipping (no definitions or includes, not FIR-generated)" }
            return
        }

        KoinPluginLogger.debug { "    -> Generating module body with ${definitions.size} definitions" }

        val moduleDslFunction = cachedReferenceFunctions(
            CallableId(KoinAnnotationFqNames.MODULE_DSL, Name.identifier("module"))
        ).firstOrNull { it.owner.regularParameters.any { p ->
            p.name.asString() == "moduleDeclaration"
        }}?.owner
        if (moduleDslFunction == null) {
            KoinPluginLogger.report(
                KoinDiagnostic.MissingCoreArtifact(
                    moduleClassName = moduleClass.irClass.name.asString(),
                )
            )
            // Generate error("Stub!") body to prevent backend crash
            generateErrorStubBody(function)
            return
        }

        val builder = DeclarationIrBuilder(context, function.symbol, UNDEFINED_OFFSET, UNDEFINED_OFFSET)

        val content = if (includeChildren) moduleClass else moduleClass.copy(includedModules = emptyList())
        val moduleCall = buildModuleCall(moduleDslFunction, definitions, content, function, builder)
        if (moduleCall == null) {
            // Generate error("Stub!") body to prevent backend crash
            generateErrorStubBody(function)
            return
        }

        function.body = context.irFactory.createBlockBody(
            UNDEFINED_OFFSET,
            UNDEFINED_OFFSET,
            listOf(builder.irReturn(moduleCall))
        )
    }

    /**
     * Generate a stub body: error("Stub!") to prevent "Function has no body" backend crashes.
     * Used when the function body can't be generated (e.g., koin-core not on classpath).
     */
    private fun generateErrorStubBody(function: IrSimpleFunction) {
        val builder = DeclarationIrBuilder(context, function.symbol, UNDEFINED_OFFSET, UNDEFINED_OFFSET)
        val errorFunction = context.referenceFunctions(
            CallableId(FqName("kotlin"), Name.identifier("error"))
        ).firstOrNull()
        if (errorFunction != null) {
            function.body = builder.irBlockBody {
                +irCall(errorFunction).apply {
                    putRegularArgument(0, irString("Koin compiler plugin: missing koin-core dependency"))
                }
            }
        }
    }

    /**
     * Collect all definitions: class-based + function-based
     */
    private fun collectAllDefinitions(moduleClass: ModuleClass): List<Definition> {
        val definitions = mutableListOf<Definition>()

        // Class-based definitions from component scan
        val matchingClasses = findMatchingDefinitions(moduleClass)
        val moduleFile = moduleClass.irClass.fileOrNull
        definitions.addAll(matchingClasses.map { defClass ->
            // IC: module depends on each scanned definition class
            trackClassLookup(lookupTracker, moduleFile, defClass.irClass)
            linkDeclarationsForIC(expectActualTracker, moduleFile, defClass.irClass)
            Definition.ClassDef(
                defClass.irClass,
                defClass.definitionType,
                defClass.bindings,
                defClass.scopeClass,
                defClass.scopeName,
                defClass.scopeArchetype,
                defClass.createdAtStart,
                defClass.qualifier
            ).attachA3Metadata(defClass.irClass) { parameterAnalyzer.requirementsForClass(defClass.irClass) }
        })

        // Function-based definitions from @Module class
        moduleClass.definitionFunctions.forEach { defFunc ->
            definitions.add(Definition.FunctionDef(
                defFunc.irFunction,
                moduleClass.irClass,
                defFunc.definitionType,
                defFunc.returnTypeClass,
                defFunc.bindings,
                defFunc.scopeClass, // Typed scope from @Scope(MyScope::class)
                defFunc.scopeName, // String-named scope from @Scope(name = "...")
                defFunc.scopeArchetype, // Scope archetype from @ViewModelScope, @ActivityScope, etc.
                defFunc.createdAtStart
            ).attachA3Metadata(defFunc.irFunction) { parameterAnalyzer.analyzeFunction(defFunc.irFunction) })
        }

        // Top-level function definitions from component scan
        val matchingTopLevelFunctions = findMatchingTopLevelFunctions(moduleClass)
        definitions.addAll(matchingTopLevelFunctions.map { defFunc ->
            Definition.TopLevelFunctionDef(
                defFunc.irFunction,
                defFunc.definitionType,
                defFunc.returnTypeClass,
                defFunc.bindings,
                defFunc.scopeClass,
                defFunc.scopeName,
                defFunc.scopeArchetype,
                defFunc.createdAtStart
            ).attachA3Metadata(defFunc.irFunction) { parameterAnalyzer.analyzeFunction(defFunc.irFunction) }
        })

        // Orphan top-level functions of other Gradle modules: registered here, as scanned classes are.
        if (moduleClass.hasComponentScan) definitions.addAll(scannedDependencyFunctionDefs(moduleClass, definitions))

        return definitions
    }

    /**
     * [discoverScannedDependencyFunctions] for [moduleClass], minus what [localDefinitions] already
     * provide, a binding included (same type, qualifier and scope): a function whose own type is taken
     * is dropped, one whose binding is taken loses that binding. No type then has two providers here,
     * so neither Koin nor compile safety depends on registration order.
     */
    private fun scannedDependencyFunctionDefs(
        moduleClass: ModuleClass,
        localDefinitions: List<Definition>,
    ): List<Definition.TopLevelFunctionDef> {
        val localKeys = localDefinitions.flatMapTo(mutableSetOf()) { providedScopedKeys(it) }
        val crossModuleFunctionDefs =
            discoverScannedDependencyFunctions(moduleClass.effectiveScanPackages(), moduleClass.irClass.fileOrNull)
                .filterNot { scopedDedupeKey(it) in localKeys }
                .map { def -> def.withoutBindingsIn(localKeys) }
        if (crossModuleFunctionDefs.isNotEmpty() && KoinPluginLogger.userLogsEnabled) {
            val moduleName = moduleClass.irClass.name.asString()
            KoinPluginLogger.user { "  $moduleName: Cross-module scan found ${crossModuleFunctionDefs.size} function definitions:" }
            crossModuleFunctionDefs.forEach { def ->
                val function = def.irFunction.fqNameWhenAvailable
                KoinPluginLogger.user { "    @${def.definitionType.name} on function $function()" }
            }
        }
        return crossModuleFunctionDefs
    }

    /**
     * Orphan top-level definition functions of other Gradle modules under [scanPackages], read from
     * their `definition_function_*` hints and resolved, so this module registers them. Matched on the
     * function's own package, like a local function. A hint without `funcref_` (plugin before 1.2.4)
     * names no function: nothing to register, so it isn't counted either.
     */
    private fun discoverScannedDependencyFunctions(
        scanPackages: List<String>,
        moduleFile: IrFile?,
    ): List<Definition.TopLevelFunctionDef> {
        val seenFunctions = mutableSetOf<String>()
        return KoinModuleFirGenerator.ALL_DEFINITION_TYPES.flatMap { defType ->
            val hintName = KoinModuleFirGenerator.definitionFunctionHintFunctionName(defType)
            cachedReferenceFunctions(CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName)).mapNotNull { hint ->
                scannedDependencyFunction(hint.owner.regularParameters, defType, scanPackages, moduleFile)
                    ?.takeIf { seenFunctions.add(functionIdentity(it.irFunction)) }
            }
        }
    }

    /** One `definition_function_*` hint as a definition to register, or null when it isn't one here. */
    private fun scannedDependencyFunction(
        params: List<IrValueParameter>,
        defType: String,
        scanPackages: List<String>,
        moduleFile: IrFile?,
    ): Definition.TopLevelFunctionDef? {
        val definitionType = parseDefinitionType(defType)
        val returnTypeClass = params.firstOrNull()?.let { hintClasses.parameterClass(params, it) }
        val function = returnTypeClass?.let { scannedHintedFunction(params, it, scanPackages) }
        if (definitionType == null || returnTypeClass == null || function == null) return null

        trackLookup(lookupTracker, moduleFile, function.getPackageFragment().packageFqName, function.name.asString())
        KoinPluginLogger.debug {
            "    Discovered function def: ${function.fqNameWhenAvailable} -> ${returnTypeClass.name} ($defType)"
        }
        return Definition.TopLevelFunctionDef(
            irFunction = function,
            definitionType = definitionType,
            returnTypeClass = returnTypeClass,
            bindings = getExplicitBindings(function) ?: emptyList(),
            scopeClass = getScopeClass(function),
            scopeName = getScopeName(function),
            scopeArchetype = getScopeArchetype(function),
            createdAtStart = getCreatedAtStart(function),
            qualifier = qualifierFromHint(params) ?: qualifierExtractor.extractFromDeclaration(function),
            declaredInDependency = true,
        ).attachA3Metadata(function) { parameterAnalyzer.analyzeFunction(function) }
    }

    /** The function a hint names, when [scanPackages] cover it and no local definition already is it. */
    private fun scannedHintedFunction(
        params: List<IrValueParameter>,
        returnTypeClass: IrClass,
        scanPackages: List<String>,
    ): IrSimpleFunction? {
        val functionId = KoinPluginConstants.hintFunctionRef(params.map { it.name })
        if (functionId == null) {
            KoinPluginLogger.debug { "    Skipping ${returnTypeClass.name}: hint names no function" }
        }
        return functionId
            ?.takeIf { matchesScanPackages(it.packageName.asString(), scanPackages) }
            ?.let { resolveHintedFunction(it, returnTypeClass) }
            ?.takeIf { function -> definitionTopLevelFunctions.none { it.irFunction == function } }
    }

    /**
     * The definition function [functionId] names, returning [returnTypeClass]. Null when it's gone,
     * not public (another module can't call it: invalid IR), or overloaded into ambiguity.
     */
    private fun resolveHintedFunction(functionId: CallableId, returnTypeClass: IrClass): IrSimpleFunction? {
        val candidates = cachedReferenceFunctions(functionId).map { it.owner }.filter { function ->
            function.visibility.isPublicAPI &&
                function.returnType.classFqName == returnTypeClass.fqNameWhenAvailable &&
                getDefinitionType(function) != null
        }
        // KLIB can surface one function as several symbols: same identity, not an overload.
        val distinct = candidates.distinctBy { functionIdentity(it) }
        if (distinct.size != 1) {
            KoinPluginLogger.debug { "    Skipping $functionId: ${distinct.size} matching definition functions" }
        }
        return distinct.singleOrNull()
    }

    private fun functionIdentity(function: IrSimpleFunction): String =
        "${function.fqNameWhenAvailable}(${function.parameters.joinToString { it.type.classFqName?.asString() ?: "?" }})"

    private fun findMatchingDefinitions(moduleClass: ModuleClass): List<DefinitionClass> {
        // Only scan if @ComponentScan is present
        if (!moduleClass.hasComponentScan) {
            return emptyList()
        }

        // If @ComponentScan has no value, scan current package and subpackages
        // If @ComponentScan has values, scan only those packages and their subpackages
        val scanPackages = moduleClass.effectiveScanPackages()

        KoinPluginLogger.debug { "  Scanning packages: ${scanPackages.joinToString(", ")} (recursive)" }

        // Local definitions from current compilation unit (package index avoids re-filtering
        // the full `definitionClasses` list per @Module — see `definitionsByPackage`).
        val localDefinitions = collectFromPackageIndex(definitionsByPackage, scanPackages)

        // Cross-module definitions from hints (definitions from other Gradle modules)
        val crossModuleDefinitions = discoverDefinitionsFromHints(scanPackages)

        KoinPluginLogger.debug { "  Found ${localDefinitions.size} local definitions, ${crossModuleDefinitions.size} cross-module definitions" }

        // Log cross-module discoveries at user level (guard to avoid precomputation when logging is disabled)
        if (KoinPluginLogger.userLogsEnabled && crossModuleDefinitions.isNotEmpty()) {
            val moduleName = moduleClass.irClass.name.asString()
            val uniqueDefs = crossModuleDefinitions.distinctBy { it.irClass.fqNameWhenAvailable }
            KoinPluginLogger.user { "  $moduleName: Cross-module scan found ${uniqueDefs.size} definitions:" }
            uniqueDefs.forEach { def ->
                KoinPluginLogger.user { "    @${def.definitionType.name} on class ${def.irClass.name}" }
            }
        }

        // Dedup by class identity. A class declares exactly one definition, so when the same class is
        // discovered more than once — local index + one or more cross-module hint functions for the same
        // type living in a dependency module whose package is covered by this @ComponentScan — those are
        // the SAME definition, not distinct ones. Local entries come first so they win (they carry full
        // binding/qualifier info; cross-module hints are provider-only stubs).
        //
        // Without this dedup, a cross-module @ComponentScan emitted the same definition N times: N duplicate
        // `single { }` registrations in the generated module body (runtime override/duplicate-key) AND N
        // duplicate hint methods in the generated hints file. The latter is invisible on JVM/DEX (D8 just
        // warns "multiple definitions" and drops the extras) but is a hard duplicate-declaration error on
        // KLIB/native. Same identity key as the user-log block above.
        return (localDefinitions + crossModuleDefinitions)
            .distinctBy { it.irClass.fqNameWhenAvailable ?: it.irClass }
    }

    /**
     * Find top-level functions with definition annotations that match the module's scan packages.
     */
    private fun findMatchingTopLevelFunctions(moduleClass: ModuleClass): List<DefinitionTopLevelFunction> {
        // Only scan if @ComponentScan is present
        if (!moduleClass.hasComponentScan) {
            return emptyList()
        }

        val scanPackages = moduleClass.effectiveScanPackages()

        val matchingFunctions = collectFromPackageIndex(topLevelFunctionsByPackage, scanPackages)

        if (KoinPluginLogger.userLogsEnabled && matchingFunctions.isNotEmpty()) {
            val moduleName = moduleClass.irClass.name.asString()
            KoinPluginLogger.user { "  $moduleName: Found ${matchingFunctions.size} top-level function definitions:" }
            matchingFunctions.forEach { def ->
                KoinPluginLogger.user { "    @${def.definitionType.name} on function ${def.irFunction.name}()" }
            }
        }

        return matchingFunctions
    }

    /** A declaration whose `scoped` type can only come from `@Scope` alone. */
    private fun isScopeOnly(declaration: IrDeclaration): Boolean =
        declaration.hasAnnotation(KoinAnnotationFqNames.SCOPE) &&
            !declaration.hasAnnotation(KoinAnnotationFqNames.SCOPED) && getScopeArchetype(declaration) == null

    private fun hasModuleDefinitionHint(moduleIrClass: IrClass, function: IrSimpleFunction): Boolean {
        val moduleClassId = moduleIrClass.classId ?: return false
        val hintName = KoinModuleFirGenerator.moduleDefinitionHintFunctionName(
            KoinModuleFirGenerator.sanitizeModuleIdForHint(moduleClassId),
            function.name.asString(),
        )
        return cachedReferenceFunctions(CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName)).isNotEmpty()
    }

    /**
     * Discover definition classes from hint functions in dependencies.
     * Used for cross-module @ComponentScan - discovers @KoinViewModel, @Singleton, etc. from other Gradle modules.
     */
    private fun discoverDefinitionsFromHints(scanPackages: List<String>): List<DefinitionClass> {
        val discovered = mutableListOf<DefinitionClass>()

        // Query each definition type
        for (defType in KoinModuleFirGenerator.ALL_DEFINITION_TYPES) {
            val functionName = KoinModuleFirGenerator.definitionHintFunctionName(defType)
            val hintFunctions = cachedReferenceFunctions(
                CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, functionName)
            )

            KoinPluginLogger.debug { "  Querying hints: $functionName -> ${hintFunctions.count()} functions" }

            for (hintFuncSymbol in hintFunctions) {
                val hintFunc = hintFuncSymbol.owner
                val params = hintFunc.regularParameters
                // The first parameter type is the definition class
                val defClass = params.firstOrNull()?.let { hintClasses.parameterClass(params, it) } ?: continue

                // Check if the class's package matches scan packages
                val defPackage = defClass.packageFqName?.asString() ?: continue
                if (!matchesScanPackages(defPackage, scanPackages)) continue

                // Skip if we already have this class in local definitions (avoid duplicates)
                if (defClass.fqNameWhenAvailable?.asString() in localDefinitionFqNames) {
                    KoinPluginLogger.debug { "    Skipping ${defClass.name} - already in local definitions" }
                    continue
                }

                // Convert hint type to DefinitionType
                val hintedType = parseDefinitionType(defType) ?: continue
                // A `definition_scoped` hint for `@Scope` alone is declared in FIR before the arguments of
                // `@Scope` resolve, so the producer cannot tell a class that is its own scope. Re-apply the
                // rule on the resolved class. Only for `@Scope` alone: any other hint keeps its type.
                val definitionType = if (hintedType == DefinitionType.SCOPED && isScopeOnly(defClass)) {
                    getDefinitionType(defClass) ?: run {
                        KoinPluginLogger.debug { "    Skipping ${defClass.name} - @Scope alone, not a definition" }
                        null
                    }
                } else {
                    hintedType
                } ?: continue

                // Extract bindings from hint parameters (encoded by FIR as binding0, binding1, ...).
                // This is critical for cross-module discovery — reading the IR class's supertypes
                // directly is unreliable for `internal` classes loaded from JARs/klibs.
                val hintBindings = params.filter { it.name.asString().startsWith("binding") }
                    .mapNotNull { hintClasses.parameterClass(params, it) }

                // Fallback to local detection if hint has no bindings encoded (older hints / @Inject case)
                // An explicit `binds` read off the resolved class wins: the hint is built in FIR, before
                // `binds = [X::class]` resolves, so it only holds the auto-detected supertypes (GH #98).
                val bindings = getExplicitBindings(defClass) ?: hintBindings.ifEmpty { detectBindings(defClass) }

                // Scope class from hint param, fallback to local class annotation
                val scopeClass = params.firstOrNull { it.name.asString() == "scope" }
                    ?.let { hintClasses.parameterClass(params, it) }
                    ?: getScopeClass(defClass)

                // Qualifier from hint params (cross-module), fallback to direct extraction.
                // Direct extraction is unreliable for `@Qualifier` meta-annotations on cross-module classes.
                val qualifier = qualifierFromHint(params) ?: qualifierExtractor.extractFromClass(defClass)

                val createdAtStart = getCreatedAtStart(defClass)

                KoinPluginLogger.debug { "    Discovered: ${defClass.name} ($defType) from package $defPackage, bindings=${bindings.map { it.name.asString() }}, qualifier=${qualifier?.debugString()}" }

                discovered.add(DefinitionClass(
                    irClass = defClass,
                    definitionType = definitionType,
                    packageFqName = FqName(defPackage),
                    bindings = bindings.distinctBy { it.fqNameWhenAvailable },
                    scopeClass = scopeClass,
                    scopeName = getScopeName(defClass),
                    scopeArchetype = getScopeArchetype(defClass),
                    createdAtStart = createdAtStart,
                    qualifier = qualifier
                ))
            }
        }

        return discovered
    }

    /**
     * Collect definitions from a module in a dependency JAR.
     *
     * A @Module without @ComponentScan only declares function definitions — these are always
     * fully resolvable from the JAR. A @Module with @ComponentScan also gathers definitions
     * from scanned packages, which may not have hints and can't be fully discovered.
     *
     * When the module class itself isn't even on the classpath, resolution falls back entirely
     * to hints — see [collectDefinitionsFromUnresolvableDependencyModule]. Otherwise, three
     * numbered steps below each collect one source of definitions and each other's completeness
     * feeds into the final [DependencyModuleResult.isComplete].
     *
     * @param moduleFqName Fully qualified name of the module class
     * @return Result with definitions and completeness flag
     */
    internal fun collectDefinitionsFromDependencyModule(
        moduleFqName: String,
        visited: MutableSet<String> = mutableSetOf()
    ): DependencyModuleResult {
        // Guard against circular module includes (A includes B, B includes A)
        if (!visited.add(moduleFqName)) {
            KoinPluginLogger.debug { "      Cycle detected: $moduleFqName already visited, skipping" }
            return DependencyModuleResult(emptyList())
        }

        val definitions = mutableListOf<Definition>()
        val moduleClassId = ClassId.topLevel(FqName(moduleFqName))
        val moduleClassSymbol = context.referenceClass(moduleClassId)
            ?: return collectDefinitionsFromUnresolvableDependencyModule(moduleFqName, definitions, visited)

        val moduleIrClass = moduleClassSymbol.owner
        KoinPluginLogger.debug { "      Resolved class $moduleFqName, declarations: ${moduleIrClass.declarations.size}" }

        // 1. Extract function definitions from the module class (e.g., @Singleton fun providesXxx(): Xxx)
        //    A @Module without @ComponentScan only has these — they're always fully resolvable.
        collectModuleFunctionDefinitions(moduleIrClass, definitions)

        // 2. Check if the module has @ComponentScan — if so, discover scanned definitions
        //    from module-scoped scan hints (componentscan_* / componentscanfunc_*).
        //    These hints export what the module's @ComponentScan found, making it fully visible.
        //    Also query orphan hints (definition_*) as fallback for transitive cross-module definitions.
        val hasComponentScan = moduleIrClass.annotations.any {
            it.type.classFqName?.asString() == "org.koin.core.annotation.ComponentScan"
        }
        val scanDefinitionsFound = if (hasComponentScan) {
            collectComponentScanDefinitions(moduleIrClass, moduleFqName, definitions)
        } else false

        // 3. Follow @Module(includes = [...]) to collect definitions from included modules.
        //    Included modules (e.g., DatabaseKoinModule included by DaosKoinModule) may not be
        //    @Configuration, so they won't appear in the top-level module list. We must collect
        //    their definitions here to make them visible for A3 full-graph validation.
        val includedModules = getModuleIncludes(moduleIrClass)
        // Keyed by (type, qualifier), not type alone — see [definitionDedupeKey] / issue #94.
        val knownKeys = definitions.mapTo(mutableSetOf()) { definitionDedupeKey(it) }
        val classpathIncludesUnresolved = collectIncludedModuleDefinitions(includedModules, knownKeys, definitions, visited)

        // getModuleIncludes silently drops an edge whose INCLUDED class isn't on this reader's
        // classpath (2+ `implementation` hops away) — union in what its includes hint still saw.
        val classpathIncludeFqNames = includedModules.mapNotNull { it.fqNameWhenAvailable?.asString() }.toSet()
        val hintOnlyIncludes = discoverModuleIncludesFromHints(moduleFqName).filterNot { it in classpathIncludeFqNames }
        val hintOnlyIncludesUnresolved = foldHintOnlyIncludes(hintOnlyIncludes, definitions, knownKeys, visited)

        if (definitions.isNotEmpty()) {
            KoinPluginLogger.debug { "    -> Found ${definitions.size} definitions from $moduleFqName (hasComponentScan=$hasComponentScan)" }
        }

        // Module is complete if it has no @ComponentScan, or if scan definitions were found —
        // AND every included submodule folded in above (classpath-resolvable or hint-only) also
        // resolved completely. A partial submodule folded into `definitions` must not make the
        // whole thing look whole. When hint functions are unavailable, discoverModuleScanDefinitions
        // returns empty; in that case we can't fully resolve the module's scanned definitions and
        // must mark it incomplete to skip safety validation.
        val scanUnresolved = hasComponentScan && !scanDefinitionsFound && !scanDeclaredEmpty(moduleFqName)
        if (scanUnresolved) {
            KoinPluginLogger.debug { "    -> WARNING: $moduleFqName has @ComponentScan but no scan hints found (hint functions unavailable)" }
        }
        val unresolvedModules = (if (scanUnresolved) listOf(moduleFqName) else emptyList()) +
            classpathIncludesUnresolved + hintOnlyIncludesUnresolved
        return DependencyModuleResult(definitions, unresolvedModules)
    }

    /**
     * Fallback when [moduleFqName]'s class isn't on the classpath at all — resolve purely from
     * hints (module-scoped scan hints, then orphan hints, then hint-only includes). A completely
     * different resolution strategy from the classpath-resolved path in
     * [collectDefinitionsFromDependencyModule], not one of its three numbered steps.
     */
    private fun collectDefinitionsFromUnresolvableDependencyModule(
        moduleFqName: String,
        definitions: MutableList<Definition>,
        visited: MutableSet<String>,
    ): DependencyModuleResult {
        val modulePackage = FqName(moduleFqName).parent().asString()
        KoinPluginLogger.debug { "      Cannot resolve $moduleFqName, using package $modulePackage for hint discovery" }

        // Primary: module-scoped scan hints (componentscan_* / componentscanfunc_*)
        // These work even when the module class isn't resolvable because they're looked up by name.
        val scanDefs = discoverModuleScanDefinitions(moduleFqName)
        definitions.addAll(scanDefs)

        // Fallback: orphan class hints in the module's package. Orphan functions it registers are
        // already in its componentscanfunc_* hints; the rest it doesn't register.
        val existingFqNames = definitions.mapNotNull { it.returnTypeClass.fqNameWhenAvailable }.toSet()
        val orphanDefs = discoverClassDefinitionsFromHints(listOf(modulePackage))
        definitions.addAll(orphanDefs.filter { it.returnTypeClass.fqNameWhenAvailable !in existingFqNames })

        // Own class unresolvable → its includes=[...] can't be read off the classpath either, but
        // it already re-published them as a hint (generateModuleScanHints), so we can walk past it.
        val hintIncludes = discoverModuleIncludesFromHints(moduleFqName)
        val hintIncludesUnresolved = foldHintOnlyIncludes(hintIncludes, definitions, definitions.mapTo(mutableSetOf()) { definitionDedupeKey(it) }, visited)

        val selfUnresolved = definitions.isEmpty() && hintIncludes.isEmpty() && !scanDeclaredEmpty(moduleFqName)
        return DependencyModuleResult(definitions, (if (selfUnresolved) listOf(moduleFqName) else emptyList()) + hintIncludesUnresolved)
    }

    /** Step 1 of [collectDefinitionsFromDependencyModule]: function definitions declared directly on the module class. */
    private fun collectModuleFunctionDefinitions(moduleIrClass: IrClass, definitions: MutableList<Definition>) {
        val moduleFunctions = collectDefinitionFunctions(moduleIrClass)
        KoinPluginLogger.debug { "      Module functions: ${moduleFunctions.size} (${moduleFunctions.joinToString { it.irFunction.name.asString() }})" }
        for (defFunc in moduleFunctions) {
            // A `@Scope`-only function is here only if its `moduledef_*` hint exists: see unseenModuleFunction
            val hintBindings = discoverModuleFunctionBindingsFromHint(moduleIrClass, defFunc)
            val bindings = if (hintBindings.isNotEmpty()) hintBindings else defFunc.bindings
            definitions.add(Definition.FunctionDef(
                defFunc.irFunction,
                moduleIrClass,
                defFunc.definitionType,
                defFunc.returnTypeClass,
                bindings,
                defFunc.scopeClass,
                defFunc.scopeName,
                defFunc.scopeArchetype,
                defFunc.createdAtStart
            ).attachA3Metadata(defFunc.irFunction) { parameterAnalyzer.analyzeFunction(defFunc.irFunction) })
        }
    }

    /**
     * Step 2 of [collectDefinitionsFromDependencyModule]: definitions from this module's own
     * @ComponentScan, via module-scoped scan hints plus an orphan-hint fallback for transitive
     * cross-module definitions. Returns whether anything was actually found, feeding the caller's
     * completeness check.
     */
    private fun collectComponentScanDefinitions(
        moduleIrClass: IrClass, moduleFqName: String, definitions: MutableList<Definition>
    ): Boolean {
        // Primary: module-scoped scan hints (always complete when available)
        val scanDefs = discoverModuleScanDefinitions(moduleFqName)
        definitions.addAll(scanDefs)

        // Fallback: orphan hints for transitive cross-module definitions
        // (definitions from a third module that were scanned by this module)
        val scanPackages = getComponentScanPackages(moduleIrClass)
        val effectiveScanPackages = scanPackages.ifEmpty {
            listOf(moduleIrClass.packageFqName?.asString() ?: "")
        }
        // No orphan-function fallback: the ones this module registers are in its scan hints.
        val orphanDefs = discoverClassDefinitionsFromHints(effectiveScanPackages)
        // Deduplicate — scan hints may overlap with orphan hints
        val existingFqNames = definitions.mapNotNull { it.returnTypeClass.fqNameWhenAvailable }.toSet()
        val newOrphanDefs = orphanDefs.filter { it.returnTypeClass.fqNameWhenAvailable !in existingFqNames }
        definitions.addAll(newOrphanDefs)

        return scanDefs.isNotEmpty() || newOrphanDefs.isNotEmpty()
    }

    /**
     * Step 3 of [collectDefinitionsFromDependencyModule]: recursively pull in definitions from
     * every `@Module(includes = [...])` target — they may not be @Configuration themselves, so
     * they'd otherwise never appear in the top-level module list, invisible to A3 full-graph
     * validation. Mutates [knownKeys] as it goes; the caller reads it again afterward for the
     * hint-only includes fold. Returns whether every included submodule resolved completely.
     *
     * [knownKeys] is [definitionDedupeKey] (type + qualifier), NOT type alone — two included
     * modules can legitimately provide the same return type under different qualifiers, and a
     * type-only key silently dropped the second provider as "already known" (issue #94).
     */
    private fun collectIncludedModuleDefinitions(
        includedModules: List<IrClass>,
        knownKeys: MutableSet<String>,
        definitions: MutableList<Definition>,
        visited: MutableSet<String>,
    ): List<String> {
        val unresolvedModules = mutableListOf<String>()
        for (included in includedModules) {
            val includedFqName = included.fqNameWhenAvailable?.asString() ?: continue
            // Check if already collected locally (avoid re-processing)
            val localModuleClass = collectedModuleClasses.find {
                it.irClass.fqNameWhenAvailable == included.fqNameWhenAvailable
            }
            val newDefs = if (localModuleClass != null) {
                // Included module is local — use collectAllDefinitions
                val includedDefs = collectAllDefinitions(localModuleClass)
                includedDefs.filter { knownKeys.add(definitionDedupeKey(it)) }
            } else {
                // Included module from JAR — recursively collect
                val includedResult = collectDefinitionsFromDependencyModule(includedFqName, visited)
                unresolvedModules += includedResult.unresolvedModules
                includedResult.definitions.filter { knownKeys.add(definitionDedupeKey(it)) }
            }
            definitions.addAll(newDefs)
            val source = if (localModuleClass != null) "local" else "dependency"
            KoinPluginLogger.debug { "      Included ($source) $includedFqName: ${newDefs.size} new definitions" }
        }
        return unresolvedModules
    }

    /**
     * Decode the `includes=[...]` edges [ownerModuleId] (a plain dotted FqName) declares, from its
     * cross-module includes hint (see [generateModuleScanHints] /
     * [KoinPluginConstants.ANNOTATION_INCLUDES_HINT_PREFIX]). Empty when there's no hint (older
     * producer, or nothing included) — degrades to classpath-only resolution, never invents an edge.
     */
    private fun discoverModuleIncludesFromHints(ownerModuleId: String): List<String> =
        cachedAnnotationModuleIncludes.getOrPut(ownerModuleId) {
            val hintName = Name.identifier(KoinPluginConstants.annotationIncludesHintFunctionName(ownerModuleId))
            val prefix = KoinPluginConstants.DSL_MODULE_PARAM_PREFIX
            val edges = cachedReferenceFunctions(CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName))
                .flatMap { it.owner.regularParameters }
                .map { it.name.asString() }
                .filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix).replace('$', '.') }
                .distinct()
            if (edges.isNotEmpty()) {
                KoinPluginLogger.debug { "      includes (annotation cross-module hint): $ownerModuleId -> $edges" }
            }
            edges
        }

    /**
     * Recurse into each of [includedFqNames], folding unseen definitions into [definitions] /
     * [knownKeys]. Shared by both branches of [collectDefinitionsFromDependencyModule] for the
     * hint-only edges getModuleIncludes' classpath resolution missed.
     *
     * [knownKeys] is [definitionDedupeKey] (type + qualifier), NOT type alone — see
     * [collectIncludedModuleDefinitions] / issue #94.
     *
     * @return the unresolved modules of any folded-in submodule that came back incomplete — a partial submodule's
     *   definitions still get folded in (best-effort), but the caller must not report the combined
     *   result as complete, or a genuinely missing dependency inside that submodule goes unvalidated
     *   while everything else in the (wrongly-marked-complete) graph is checked as if it were whole.
     */
    private fun foldHintOnlyIncludes(
        includedFqNames: List<String>,
        definitions: MutableList<Definition>,
        knownKeys: MutableSet<String>,
        visited: MutableSet<String>,
    ): List<String> {
        val unresolvedModules = mutableListOf<String>()
        for (includedFqName in includedFqNames) {
            val includedResult = collectDefinitionsFromDependencyModule(includedFqName, visited)
            unresolvedModules += includedResult.unresolvedModules
            val newDefs = includedResult.definitions.filter { knownKeys.add(definitionDedupeKey(it)) }
            definitions.addAll(newDefs)
            KoinPluginLogger.debug { "      Included (hint-only, classpath-invisible) $includedFqName: ${newDefs.size} new definitions" }
        }
        return unresolvedModules
    }

    /**
     * Relay [includedFqName]'s own [Definition.ClassDef]/[Definition.ExternalFunctionDef] definitions
     * under its own hint names, physically compiled into the CURRENT (includer) module's hint file —
     * see the call sites in [generateModuleScanHints] and [relayConfigurationHints] for why. Function
     * providers go out as function-scan hints carrying their own requirements (see [scanHintFor]).
     * Doesn't cover [Definition.FunctionDef] (no relay-able hint form yet). Deduped compilation-wide
     * (two relayers of the same far module would otherwise double-emit — a KLIB duplicate-signature
     * clash on native/wasm).
     */
    private fun relayIncludedModuleHints(includedFqName: String, into: MutableList<IrSimpleFunction>) {
        if (!relayedIncludedModuleFqNames.add(includedFqName)) return
        val result = collectDefinitionsFromDependencyModule(includedFqName)
        val sanitizedIncludedId = KoinModuleFirGenerator.sanitizeModuleIdForHint(ClassId.topLevel(FqName(includedFqName)))
        if (result.definitions.isEmpty()) {
            // Resolved complete with nothing in it (scan and includes alike): stays complete one hop further.
            if (result.isComplete && KoinPluginLogger.scanCompletionMarkersEnabled) {
                into.add(emptyScanMarker(sanitizedIncludedId))
            }
            return
        }
        val qualifiedEntriesByDefType = mutableMapOf<String, LinkedHashSet<String>>()
        val relayedDefinitions = result.definitions.mapNotNull {
            scanHintFor(it, sanitizedIncludedId, qualifiedEntriesByDefType)
        }
        val relayed = relayedDefinitions + qualifiedEntriesByDefType.map { (defTypeStr, discriminators) ->
                createRosterHintFunction(
                    KoinModuleFirGenerator.moduleScanFunctionRosterHintName(sanitizedIncludedId, defTypeStr),
                    discriminators.sorted(),
                )
            }
        into.addAll(relayed)
        if (relayed.isNotEmpty()) {
            KoinPluginLogger.debug { "    + relayed ${relayed.size} hint(s) from classpath-invisible include $includedFqName (id=$sanitizedIncludedId)" }
        }
    }

    /**
     * Per-qualifier entry hints already emitted, keyed by return type too: two `@Named("x")` providers
     * of different types share an entry name as overloads (the consumer reads every overload), while
     * the same type + qualifier twice is a duplicate definition.
     */
    private val emittedQualifiedEntryKeys = mutableSetOf<String>()

    private fun qualifiedEntryKey(moduleId: String, defType: String, returnType: IrClass, discriminator: String) =
        "$moduleId|$defType|${returnType.fqNameWhenAvailable?.asString()}|$discriminator"

    /** Compilation-wide dedupe for [relayIncludedModuleHints] — see its kdoc. */
    private val relayedIncludedModuleFqNames = mutableSetOf<String>()

    /** Memoized per owner id — `referenceFunctions` is invariant within a compile and the includes
     *  walk can revisit the same module through several paths. */
    private val cachedAnnotationModuleIncludes = mutableMapOf<String, List<String>>()

    private fun discoverModuleFunctionBindingsFromHint(
        moduleIrClass: IrClass,
        defFunc: DefinitionFunction
    ): List<IrClass> {
        val moduleClassId = moduleIrClass.classId ?: return emptyList()
        val moduleId = KoinModuleFirGenerator.sanitizeModuleIdForHint(moduleClassId)
        val hintName = KoinModuleFirGenerator.moduleDefinitionHintFunctionName(
            moduleId,
            defFunc.irFunction.name.asString()
        )
        val hintFunctions = cachedReferenceFunctions(
            CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, hintName)
        )
        val returnTypeFqName = defFunc.returnTypeClass.fqNameWhenAvailable

        for (hintFuncSymbol in hintFunctions) {
            val hintFunc = hintFuncSymbol.owner
            val contributedType = hintFunc.regularParameters.firstOrNull()?.type
            val contributedClass = (contributedType?.classifierOrNull as? IrClassSymbol)?.owner
            if (returnTypeFqName != null && contributedClass?.fqNameWhenAvailable != returnTypeFqName) continue

            val bindings = hintFunc.regularParameters
                .filter { it.name.asString().startsWith("binding") }
                .mapNotNull { (it.type.classifierOrNull as? IrClassSymbol)?.owner }
            if (bindings.isNotEmpty()) {
                KoinPluginLogger.debug {
                    "      Module function hint bindings for ${moduleIrClass.name}.${defFunc.irFunction.name}(): ${bindings.map { it.fqNameWhenAvailable }}"
                }
                return bindings
            }
        }

        return emptyList()
    }

    /**
     * Discover class definitions from hints and convert to Definition.ClassDef.
     */
    private fun discoverClassDefinitionsFromHints(scanPackages: List<String>): List<Definition.ClassDef> {
        return discoverDefinitionsFromHints(scanPackages).map { defClass ->
            Definition.ClassDef(
                defClass.irClass,
                defClass.definitionType,
                defClass.bindings,
                defClass.scopeClass,
                defClass.scopeName,
                defClass.scopeArchetype,
                defClass.createdAtStart,
                defClass.qualifier
            ).attachA3Metadata(defClass.irClass) { parameterAnalyzer.requirementsForClass(defClass.irClass) }
        }
    }

    /**
     * Discover definitions from module-scoped component scan hints.
     * These hints are generated for each @Configuration module with @ComponentScan,
     * exporting what the module's scan found. This makes @ComponentScan results
     * visible cross-module without requiring the definitions themselves to have orphan hints.
     *
     * @param moduleFqName Fully qualified name of the module class
     * @return List of definitions discovered via module-scan hints
     */
    private fun discoverModuleScanDefinitions(moduleFqName: String): List<Definition> {
        val moduleClassId = ClassId.topLevel(FqName(moduleFqName))
        val sanitizedId = KoinModuleFirGenerator.sanitizeModuleIdForHint(moduleClassId)
        val definitions = mutableListOf<Definition>()

        KoinPluginLogger.debug { "      Querying module-scan hints for $moduleFqName (id=$sanitizedId)" }

        // (type, qualifier) keys already accounted for, accumulated as we go. A Set rather than a
        // linear scan: this is the hot cross-module decode path and resolving a qualifier per
        // comparison would make it quadratic in the module's definition count.
        val seenScanKeys = definitions.mapTo(mutableSetOf()) { definitionDedupeKey(it) }

        for (defType in KoinModuleFirGenerator.ALL_DEFINITION_TYPES) {
            // Class definition hints: componentscan_<moduleId>_<defType>
            val className = KoinModuleFirGenerator.moduleScanHintFunctionName(sanitizedId, defType)
            val hintFunctions = cachedReferenceFunctions(
                CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, className)
            )

            for (hintFuncSymbol in hintFunctions) {
                val hintFunc = hintFuncSymbol.owner
                val classParams = hintFunc.regularParameters
                val defClass = classParams.firstOrNull()
                    ?.let { hintClasses.parameterClass(classParams, it) }
                    ?: continue

                val definitionType = parseDefinitionType(defType) ?: continue

                // Extract bindings from hint parameters first (binding0, binding1, ...)
                // critical for `internal` cross-module classes whose IR supertypes may not be reliably accessible.
                val hintBindings = classParams.filter { it.name.asString().startsWith("binding") }
                    .mapNotNull { hintClasses.parameterClass(classParams, it) }

                // An explicit `binds` read off the resolved class wins: the hint is built in FIR, before
                // `binds = [X::class]` resolves, so it only holds the auto-detected supertypes (GH #98).
                val bindings = getExplicitBindings(defClass) ?: hintBindings.ifEmpty { detectBindings(defClass) }

                val scopeClass = classParams.firstOrNull { it.name.asString() == "scope" }
                    ?.let { hintClasses.parameterClass(classParams, it) }
                    ?: getScopeClass(defClass)

                // Qualifier from hint params (cross-module), fallback to direct extraction
                val classQualifier: QualifierValue? = run {
                    val qParam = classParams.firstOrNull { it.name.asString().startsWith("qualifier_") }
                    if (qParam != null) {
                        QualifierValue.StringQualifier(KoinPluginConstants.unsanitizeQualifierName(qParam.name.asString().removePrefix("qualifier_")))
                    } else {
                        val qTypeParam = classParams.firstOrNull { it.name.asString() == "qualifierType" }
                        if (qTypeParam != null) {
                            val qClass = hintClasses.parameterClass(classParams, qTypeParam)
                            if (qClass != null) QualifierValue.TypeQualifier(qClass) else null
                        } else null
                    }
                } ?: qualifierExtractor.extractFromClass(defClass)

                // Skip duplicates, keyed on (type, QUALIFIER) -- not type alone. Two @Named providers
                // of one type is ordinary Koin; collapsing them here drops a real provider and
                // yields a false KOIN-D001 at a consumer. Matches the five sibling (type, qualifier)
                // sites in this file. See issue #94.
                val scanKey = (defClass.fqNameWhenAvailable?.asString() ?: "?") +
                    "#" + (classQualifier?.let { qualifierDiscriminator(it) } ?: "")
                if (!seenScanKeys.add(scanKey)) continue

                val createdAtStart = getCreatedAtStart(defClass)

                KoinPluginLogger.debug { "        Found: ${defClass.name} ($defType) via module-scan hint, bindings=${bindings.map { it.name.asString() }}, qualifier=${classQualifier?.debugString()}" }

                definitions.add(Definition.ClassDef(
                    defClass,
                    definitionType,
                    bindings.distinctBy { it.fqNameWhenAvailable },
                    scopeClass,
                    getScopeName(defClass),
                    getScopeArchetype(defClass),
                    createdAtStart,
                    classQualifier
                ).attachA3Metadata(defClass) { parameterAnalyzer.requirementsForClass(defClass) })
            }

            val definitionType = parseDefinitionType(defType) ?: continue

            // Dedupe key: (returnType fqName, qualifier debug string). Covers both
            // (a) class-vs-function same-type collisions (today's behavior) and
            // (b) multiple same-type function entries discriminated by qualifier.
            val seenKeys = definitions.mapTo(mutableSetOf()) { definitionDedupeKey(it) }

            // (1) Legacy shared-name hint overloads. Handles unqualified top-level function entries
            //     (current producer) and, for backward compat, qualified entries produced by older
            //     plugin versions that didn't use per-qualifier entry hints yet.
            val legacyName = KoinModuleFirGenerator.moduleScanFunctionHintFunctionName(sanitizedId, defType)
            val legacyHints = cachedReferenceFunctions(
                CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, legacyName)
            )
            for (hintFuncSymbol in legacyHints) {
                addExternalFunctionDefFromHint(hintFuncSymbol.owner, definitionType, defType, definitions, seenKeys)
            }

            // (2) Per-qualifier entries discovered via roster. Roster's param names (q_<discriminator>)
            //     tell us which per-qualifier entry hints to look up. Fixes the klib signature clash for
            //     multiple same-target-type qualified top-level functions (e.g., Unit-returning inits).
            val rosterName = KoinModuleFirGenerator.moduleScanFunctionRosterHintName(sanitizedId, defType)
            val rosterHints = cachedReferenceFunctions(
                CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, rosterName)
            )
            for (rosterSymbol in rosterHints) {
                val discriminators = rosterSymbol.owner.regularParameters
                    .map { it.name.asString() }
                    .filter { it.startsWith(KoinPluginConstants.COMPONENT_SCAN_FUNCTION_ROSTER_PARAM_PREFIX) }
                    .map { it.removePrefix(KoinPluginConstants.COMPONENT_SCAN_FUNCTION_ROSTER_PARAM_PREFIX) }
                for (sanitized in discriminators) {
                    val entryName = KoinModuleFirGenerator.moduleScanFunctionEntryHintName(sanitizedId, defType, sanitized)
                    val entryHints = cachedReferenceFunctions(
                        CallableId(KoinModuleFirGenerator.HINTS_PACKAGE, entryName)
                    )
                    for (entrySymbol in entryHints) {
                        addExternalFunctionDefFromHint(entrySymbol.owner, definitionType, defType, definitions, seenKeys)
                    }
                }
            }
        }

        if (definitions.isNotEmpty()) {
            KoinPluginLogger.debug { "      -> ${definitions.size} definitions from module-scan hints for $moduleFqName" }
        }

        return definitions
    }

    /**
     * Resolve a definition's OWN registered qualifier — the qualifier a consumer must match to
     * depend on it. Mirrors [BindingRegistry.extractQualifierFromDefinition]: [Definition.ClassDef]
     * / [Definition.DslDef] fall back to extracting from the class's own annotations when not
     * already known from cross-module hint metadata, as does [Definition.TopLevelFunctionDef];
     * [Definition.FunctionDef] carries NO qualifier field at all and must always be extracted live
     * from the function's own annotations — treating it as unqualified here is what let issue #94
     * collapse a `@Named` member-function provider and an unqualified one of the same return type
     * into a single dedup key.
     */
    private fun resolvedQualifierFor(definition: Definition): QualifierValue? = when (definition) {
        is Definition.ClassDef -> definition.qualifier ?: qualifierExtractor.extractFromClass(definition.irClass)
        is Definition.FunctionDef -> qualifierExtractor.extractFromDeclaration(definition.irFunction)
        is Definition.TopLevelFunctionDef ->
            definition.qualifier ?: qualifierExtractor.extractFromDeclaration(definition.irFunction)
        is Definition.DslDef -> definition.qualifier ?: qualifierExtractor.extractFromClass(definition.irClass)
        is Definition.ExternalFunctionDef -> definition.qualifier
    }

    /**
     * Dedupe key for definitions: (returnType FQ name, qualifier discriminator). Uses the same
     * encoding as [qualifierDiscriminator] so TypeQualifier entries are keyed on FQ name (not
     * simple name) — matches producer-side hint naming and avoids collisions between same-named
     * qualifier annotations in different packages.
     */
    // Scope-aware: a scoped local provider must not hide a root one (or another scope's).
    private fun scopedDedupeKey(definition: Definition): String = scopedKey(definition, definition.returnTypeClass)

    private fun providedScopedKeys(definition: Definition): List<String> =
        listOf(scopedDedupeKey(definition)) + definition.bindings.map { scopedKey(definition, it) }

    private fun scopedKey(definition: Definition, providedType: IrClass): String {
        val scope = definition.scopeClass?.fqNameWhenAvailable?.asString()
            ?: definition.scopeName?.let { "name:$it" }
            ?: definition.scopeArchetype?.name
        return "${dedupeKey(definition, providedType)}@${scope ?: "root"}"
    }

    private fun Definition.TopLevelFunctionDef.withoutBindingsIn(takenKeys: Set<String>): Definition.TopLevelFunctionDef {
        val freeBindings = bindings.filterNot { scopedKey(this, it) in takenKeys }
        return if (freeBindings.size == bindings.size) this else copy(bindings = freeBindings).retainA3Metadata(this)
    }

    private fun definitionDedupeKey(definition: Definition): String = dedupeKey(definition, definition.returnTypeClass)

    private fun dedupeKey(definition: Definition, providedType: IrClass): String {
        val typeFq = providedType.fqNameWhenAvailable?.asString() ?: "?"
        val qualifier = resolvedQualifierFor(definition)
        return "$typeFq#${qualifier?.let { qualifierDiscriminator(it) } ?: ""}"
    }

    /**
     * Extract an [Definition.ExternalFunctionDef] from a function-definition hint (either legacy
     * shared-name overload or per-qualifier entry under roster scheme). Adds it to [definitions]
     * unless a same-(type, qualifier) entry is already known.
     *
     * Hint parameter shape produced by [createHintFunction]:
     *   - param[0]: contributed (target type)
     *   - binding* : bound supertypes (optional)
     *   - scope    : scope class (optional)
     *   - qualifier_<sanitized> : Unit  (StringQualifier; name carries value)
     *     OR qualifierType     : TheAnnotation (TypeQualifier)
     */
    private fun addExternalFunctionDefFromHint(
        hintFunc: IrSimpleFunction,
        definitionType: DefinitionType,
        defTypeLabel: String,
        definitions: MutableList<Definition>,
        seenKeys: MutableSet<String>,
    ) {
        val params = hintFunc.regularParameters
        val returnTypeClass = params.firstOrNull()?.let { hintClasses.parameterClass(params, it) } ?: return

        val bindings = params.filter { it.name.asString().startsWith("binding") }
            .mapNotNull { hintClasses.parameterClass(params, it) }
        val scopeClass = params.firstOrNull { it.name.asString() == "scope" }
            ?.let { hintClasses.parameterClass(params, it) }
        val qualifier = qualifierFromHint(params)

        val candidate = Definition.ExternalFunctionDef(
            definitionType = definitionType,
            returnTypeClass = returnTypeClass,
            bindings = bindings,
            scopeClass = scopeClass,
            qualifier = qualifier,
        ).also {
            // A3 Gate-3: rebuild requirements from the provider's funcreqs carrier hint (empty when
            // the provider carried nothing — today's provider-only behavior).
            it.requirements = requirementsFromHint(params, returnTypeClass, qualifier)
            it.origin = SourceOrigin.of(returnTypeClass)
        }
        val key = definitionDedupeKey(candidate)
        if (!seenKeys.add(key)) {
            KoinPluginLogger.debug { "        (skip dup) ${returnTypeClass.name} ($defTypeLabel) qualifier=${qualifier?.debugString()}" }
            return
        }
        KoinPluginLogger.debug { "        Found: ${returnTypeClass.name} ($defTypeLabel) via module-scan function hint, qualifier=${qualifier?.debugString()}" }
        definitions.add(candidate)
    }

    /** A definition's own qualifier as a hint encodes it: `qualifier_<name>` or `qualifierType`. */
    private fun qualifierFromHint(params: List<IrValueParameter>): QualifierValue? {
        params.firstOrNull { it.name.asString().startsWith("qualifier_") }?.let {
            val name = KoinPluginConstants.unsanitizeQualifierName(it.name.asString().removePrefix("qualifier_"))
            return QualifierValue.StringQualifier(name)
        }
        return params.firstOrNull { it.name.asString() == "qualifierType" }
            ?.let { hintClasses.parameterClass(params, it) }
            ?.let { QualifierValue.TypeQualifier(it) }
    }

    /** Convert a hint definition type string to [DefinitionType]. */
    private fun parseDefinitionType(defType: String): DefinitionType? {
        return when (defType) {
            KoinModuleFirGenerator.DEF_TYPE_SINGLE -> DefinitionType.SINGLE
            KoinModuleFirGenerator.DEF_TYPE_FACTORY -> DefinitionType.FACTORY
            KoinModuleFirGenerator.DEF_TYPE_SCOPED -> DefinitionType.SCOPED
            KoinModuleFirGenerator.DEF_TYPE_VIEWMODEL -> DefinitionType.VIEW_MODEL
            KoinModuleFirGenerator.DEF_TYPE_WORKER -> DefinitionType.WORKER
            else -> null
        }
    }

    /** Check if a package matches any of the scan packages (exact or subpackage). */
    private fun matchesScanPackages(defPackage: String, scanPackages: List<String>): Boolean {
        return scanPackages.any { scanPkg ->
            defPackage == scanPkg || defPackage.startsWith("$scanPkg.")
        }
    }

    /**
     * Pull every value out of a (package → defs) index that lies in any of the scan packages
     * (exact match or subpackage). Scans the index's key-set rather than the full def list, so
     * the per-`@Module` cost is O(distinct-packages × scan-packages) instead of O(all-defs).
     */
    private fun <T> collectFromPackageIndex(
        index: Map<String, List<T>>,
        scanPackages: List<String>
    ): List<T> {
        val result = mutableListOf<T>()
        for ((pkg, defs) in index) {
            if (matchesScanPackages(pkg, scanPackages)) result.addAll(defs)
        }
        return result
    }

    /** Resolve effective scan packages: explicit scan packages or default to module's own package. */
    private fun ModuleClass.effectiveScanPackages(): List<String> {
        return scanPackages.ifEmpty {
            listOf(irClass.packageFqName?.asString() ?: "")
        }
    }

    private fun buildModuleCall(
        moduleDslFunction: IrSimpleFunction,
        definitions: List<Definition>,
        moduleClass: ModuleClass,
        parentFunction: IrFunction,
        builder: DeclarationIrBuilder
    ): IrExpression? {
        val koinModuleIrClass = koinModuleClass ?: return null

        val lambdaFunction = context.irFactory.createKoinLambdaFunction(
            returnType = context.irBuiltIns.unitType,
        )
        lambdaFunction.parent = parentFunction

        val moduleReceiverParam = context.irFactory.createValueParameter(
            startOffset = UNDEFINED_OFFSET,
            endOffset = UNDEFINED_OFFSET,
            origin = IrDeclarationOrigin.DEFINED,
            name = Name.special("<this>"),
            type = koinModuleIrClass.defaultType,
            isAssignable = false,
            symbol = IrValueParameterSymbolImpl(),
            kind = IrParameterKind.ExtensionReceiver,
            varargElementType = null,
            isCrossinline = false,
            isNoinline = false,
            isHidden = false
        )
        moduleReceiverParam.parent = lambdaFunction
        lambdaFunction.parameters = listOf(moduleReceiverParam)

        val lambdaBuilder = DeclarationIrBuilder(context, lambdaFunction.symbol, UNDEFINED_OFFSET, UNDEFINED_OFFSET)
        val statements = mutableListOf<IrStatement>()

        // Generate includes() calls for each included module
        for (includedModuleClass in moduleClass.includedModules) {
            val includesCall = buildIncludesCall(includedModuleClass, moduleReceiverParam, lambdaBuilder)
            if (includesCall != null) {
                statements.add(includesCall)
            }
        }

        // Separate definitions by scope type. A definition belongs to root iff none of the
        // three scope-flavor fields is set; otherwise route into the matching group. This
        // partition is the bug surface for #34 — before scopeName existed, a
        // `@Scope(name = "session") @Scoped` definition had `scopeClass == null` and fell
        // through to `rootDefinitions`, where `buildScoped` on a `Module` receiver doesn't
        // exist and the call was silently dropped.
        val rootDefinitions = definitions.filter {
            it.scopeClass == null && it.scopeName == null && it.scopeArchetype == null
        }
        val typedScopedDefinitions = definitions.filter { it.scopeClass != null }
        val namedScopedDefinitions = definitions.filter { it.scopeName != null && it.scopeClass == null }
        val archetypeDefinitions = definitions.filter {
            it.scopeArchetype != null && it.scopeClass == null && it.scopeName == null
        }
        val scopeGroups = typedScopedDefinitions.groupBy { it.scopeClass!! }
        val namedScopeGroups = namedScopedDefinitions.groupBy { it.scopeName!! }
        val archetypeGroups = archetypeDefinitions.groupBy { it.scopeArchetype!! }

        // Generate root-scope definitions
        for (definition in rootDefinitions) {
            val definitionCall = when (definition) {
                is Definition.ClassDef -> definitionCallBuilder.buildClassDefinitionCall(definition, moduleReceiverParam, lambdaFunction, lambdaBuilder)
                is Definition.FunctionDef -> definitionCallBuilder.buildFunctionDefinitionCall(definition, moduleClass, moduleReceiverParam, lambdaFunction, lambdaBuilder, parentFunction)
                is Definition.TopLevelFunctionDef -> definitionCallBuilder.buildTopLevelFunctionDefinitionCall(definition, moduleReceiverParam, lambdaFunction, lambdaBuilder)
                is Definition.DslDef -> continue // DSL definitions are handled separately in Phase 2
                is Definition.ExternalFunctionDef -> continue // Provider-only, no code to generate
            }
            if (definitionCall != null) {
                statements.add(definitionCall)
            }
        }

        // Generate scope<ScopeClass> { ... } blocks for typed-scope definitions
        for ((scopeClass, scopeDefs) in scopeGroups) {
            val scopeBlock = buildScopeBlock(scopeClass, scopeDefs, moduleClass, moduleReceiverParam, lambdaFunction, lambdaBuilder, parentFunction)
            if (scopeBlock != null) {
                statements.add(scopeBlock)
            }
        }

        // Generate scope(named("...")) { ... } blocks for string-named scope definitions
        for ((scopeName, scopeDefs) in namedScopeGroups) {
            val scopeBlock = buildNamedScopeBlock(scopeName, scopeDefs, moduleClass, moduleReceiverParam, lambdaFunction, lambdaBuilder, parentFunction)
            if (scopeBlock != null) {
                statements.add(scopeBlock)
            }
        }

        // Generate archetype scope blocks (viewModelScope { }, activityScope { }, etc.)
        for ((archetype, archetypeDefs) in archetypeGroups) {
            val archetypeBlock = buildArchetypeScopeBlock(archetype, archetypeDefs, moduleClass, moduleReceiverParam, lambdaFunction, lambdaBuilder, parentFunction)
            if (archetypeBlock != null) {
                statements.add(archetypeBlock)
            }
        }

        lambdaFunction.body = context.irFactory.createBlockBody(UNDEFINED_OFFSET, UNDEFINED_OFFSET, statements)

        val func1Class = function1Class ?: return null

        val lambdaType = func1Class.typeWith(koinModuleIrClass.defaultType, context.irBuiltIns.unitType)

        val lambdaExpr = IrFunctionExpressionImpl(
            startOffset = UNDEFINED_OFFSET,
            endOffset = UNDEFINED_OFFSET,
            type = lambdaType,
            origin = IrStatementOrigin.LAMBDA,
            function = lambdaFunction
        )

        return builder.irCall(moduleDslFunction.symbol).apply {
            val moduleDeclarationIndex = moduleDslFunction.regularParameters.indexOfFirst {
                it.name.asString() == "moduleDeclaration"
            }
            if (moduleDeclarationIndex >= 0) {
                putRegularArgument(moduleDeclarationIndex, lambdaExpr)
            }

            // koin#2415 — propagate `@Module(createdAtStart = true)` to the
            // `module(...)` DSL call. Without this, Kotlin's `module$default` trampoline
            // substitutes the parameter default (false) regardless of what the user wrote
            // on the annotation, and the eager-init behavior silently goes missing.
            if (moduleClass.createdAtStart) {
                val createdAtStartIndex = moduleDslFunction.regularParameters.indexOfFirst {
                    it.name.asString() == "createdAtStart"
                }
                if (createdAtStartIndex >= 0) {
                    putRegularArgument(createdAtStartIndex, builder.irTrue())
                }
            }

            moduleDslFunction.regularParameters.forEachIndexed { index, param ->
                if (index != moduleDeclarationIndex && getRegularArgument(index) == null) {
                    if (param.defaultValue != null) {
                        // Skip - will use default
                    } else if (param.type.isMarkedNullable()) {
                        putRegularArgument(index, builder.irNull())
                    }
                }
            }
        }
    }

    /**
     * Build: scope<ScopeClass> { scoped(...) }
     *
     * Delegates to ScopeBlockBuilder for the scope block infrastructure.
     */
    private fun buildScopeBlock(
        scopeClass: IrClass,
        definitions: List<Definition>,
        moduleClass: ModuleClass,
        moduleReceiver: IrValueParameter,
        parentLambdaFunction: IrFunction,
        builder: DeclarationIrBuilder,
        parentFunction: IrFunction
    ): IrExpression? {
        return scopeBlockBuilder.buildScopeBlock(
            scopeClass = scopeClass,
            moduleReceiver = moduleReceiver,
            parentLambdaFunction = parentLambdaFunction,
            builder = builder
        ) { scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder ->
            buildScopedDefinitions(definitions, moduleClass, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder, parentFunction)
        }
    }

    /**
     * Build: scope(named("name")) { scoped(...) } — string-named scope variant for
     * `@Scope(name = "...")`. #34.
     */
    private fun buildNamedScopeBlock(
        scopeName: String,
        definitions: List<Definition>,
        moduleClass: ModuleClass,
        moduleReceiver: IrValueParameter,
        parentLambdaFunction: IrFunction,
        builder: DeclarationIrBuilder,
        parentFunction: IrFunction
    ): IrExpression? {
        return scopeBlockBuilder.buildNamedScopeBlock(
            scopeName = scopeName,
            moduleReceiver = moduleReceiver,
            parentLambdaFunction = parentLambdaFunction,
            builder = builder
        ) { scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder ->
            buildScopedDefinitions(definitions, moduleClass, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder, parentFunction)
        }
    }

    /**
     * Build archetype scope block: viewModelScope { }, activityScope { }, etc.
     *
     * Delegates to ScopeBlockBuilder for the scope block infrastructure.
     */
    private fun buildArchetypeScopeBlock(
        archetype: ScopeArchetype,
        definitions: List<Definition>,
        moduleClass: ModuleClass,
        moduleReceiver: IrValueParameter,
        parentLambdaFunction: IrFunction,
        builder: DeclarationIrBuilder,
        parentFunction: IrFunction
    ): IrExpression? {
        return scopeBlockBuilder.buildArchetypeScopeBlock(
            archetype = archetype,
            moduleReceiver = moduleReceiver,
            parentLambdaFunction = parentLambdaFunction,
            builder = builder
        ) { scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder ->
            buildScopedDefinitions(definitions, moduleClass, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder, parentFunction)
        }
    }

    /**
     * Build scoped definition calls for a list of definitions.
     * Used inside scope blocks (both regular and archetype).
     */
    private fun buildScopedDefinitions(
        definitions: List<Definition>,
        moduleClass: ModuleClass,
        scopeDslReceiver: IrValueParameter,
        scopeLambdaFunction: IrFunction,
        scopeLambdaBuilder: DeclarationIrBuilder,
        parentFunction: IrFunction
    ): List<IrStatement> {
        val statements = mutableListOf<IrStatement>()
        for (definition in definitions) {
            val definitionCall = when (definition) {
                is Definition.ClassDef -> definitionCallBuilder.buildScopedClassDefinitionCall(definition, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder)
                is Definition.FunctionDef -> definitionCallBuilder.buildScopedFunctionDefinitionCall(definition, moduleClass, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder, parentFunction)
                is Definition.TopLevelFunctionDef -> definitionCallBuilder.buildScopedTopLevelFunctionDefinitionCall(definition, scopeDslReceiver, scopeLambdaFunction, scopeLambdaBuilder)
                is Definition.DslDef -> continue // DSL definitions are handled separately in Phase 2
                is Definition.ExternalFunctionDef -> continue // Provider-only, no code to generate
            }
            if (definitionCall != null) {
                statements.add(definitionCall)
            }
        }
        return statements
    }

    /**
     * Build: includes(IncludedModule().module())
     */
    private fun buildIncludesCall(
        includedModuleClass: IrClass,
        moduleReceiver: IrValueDeclaration,
        builder: DeclarationIrBuilder,
    ): IrExpression? {
        // Find the includes function: Module.includes(vararg Module)
        val includesFunction = cachedReferenceFunctions(
            CallableId(FqName("org.koin.plugin.module.dsl"), Name.identifier("includes"))
        ).firstOrNull { it.owner.extensionReceiverParam?.type?.classFqName?.asString() == KoinAnnotationFqNames.KOIN_MODULE.asString() }?.owner
            ?: return null

        val moduleGetCall = buildIncludedModule(includedModuleClass, builder) ?: return null
        // Create: includes(IncludedModule().module())
        return builder.irCall(includesFunction.symbol).apply {
            setExtensionReceiverArgument(builder.irGet(moduleReceiver))
            putRegularArgument(0, moduleGetCall)
        }
    }

    internal fun buildIncludedModule(includedModuleClass: IrClass, builder: DeclarationIrBuilder): IrCall? {
        // Get the constructor of the included module class (or object instance)
        val instanceExpression = if (includedModuleClass.isObject) {
            builder.irGetObject(includedModuleClass.symbol)
        } else {
            includedModuleClass.primaryConstructor?.let { builder.irCallConstructor(it.symbol, emptyList()) }
        }

        // Find the extension function for .module()
        // First try the module fragment (same compilation), then try context.referenceFunctions (cross-compilation)
        val moduleFunction = currentModuleFragment?.let { findModuleFunction(it, includedModuleClass) }
            ?: findModuleFunctionViaContext(includedModuleClass)
        if (moduleFunction == null || instanceExpression == null) return null

        // Create: IncludedModule().module() (call the function with instance as receiver)
        return builder.irCall(moduleFunction.symbol).apply {
            setExtensionReceiverArgument(instanceExpression)
        }
    }

    /**
     * Find module() function via context.referenceFunctions for cross-compilation-unit lookup.
     */
    private fun findModuleFunctionViaContext(moduleClass: IrClass): IrSimpleFunction? {
        val packageName = if (flattenModules) moduleClass.packageFqName else moduleClass.fqNameWhenAvailable?.parent()
        packageName ?: return null
        val functionCandidates = context.referenceFunctions(
            CallableId(packageName, Name.identifier("module"))
        )

        return functionCandidates.firstOrNull { func ->
            val extensionReceiverType = func.owner.extensionReceiverParam?.type
            val receiverFqName = (extensionReceiverType?.classifierOrNull as? IrClassSymbol)?.owner?.fqNameWhenAvailable
            receiverFqName == moduleClass.fqNameWhenAvailable
        }?.owner
    }

}

/**
 * Detect interfaces/superclasses that should be auto-bound for a given class.
 *
 * Supertypes in [KoinPluginConstants.AUTO_BIND_EXCLUDED_SUPERTYPES] are never auto-bound — see
 * that set for why. The parallel FIR cross-module hint path
 * ([org.koin.compiler.plugin.fir.KoinModuleFirGenerator.detectBindingClassIds]) applies the same
 * exclusion, so it holds both in-module and across @ComponentScan module boundaries.
 */
internal fun detectAutoBindings(declaration: IrClass): List<IrClass> {
    val bindings = mutableListOf<IrClass>()

    declaration.superTypes.forEach { superType ->
        val superClass = superType.classifierOrNull?.owner as? IrClass ?: return@forEach
        val superFqName = superClass.fqNameWhenAvailable?.asString() ?: return@forEach

        if (superFqName in KoinPluginConstants.AUTO_BIND_EXCLUDED_SUPERTYPES) return@forEach

        if (superClass.isInterface || superClass.modality == Modality.ABSTRACT) {
            bindings.add(superClass)
        }
    }

    return bindings
}
