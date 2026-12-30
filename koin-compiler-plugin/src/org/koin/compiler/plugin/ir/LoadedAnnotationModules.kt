package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.util.constructedClass
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.koin.compiler.plugin.KoinAnnotationFqNames
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginConstants
import org.koin.compiler.plugin.KoinPluginLogger

/** The `@Module` class behind `X().module()`, or null for any other call. */
internal fun IrCall.annotationModuleClass(): IrClass? {
    if (symbol.owner.name.asString() != KoinPluginConstants.MODULE_FUNCTION_NAME) return null
    val receiver = extensionReceiverArgument as? IrConstructorCall
    return receiver?.symbol?.owner?.constructedClass?.takeIf { it.hasAnnotation(KoinAnnotationFqNames.MODULE) }
}

/**
 * What the `@Module` classes loaded through `X().module()` by the DSL modules of an entry point provide.
 * Providers only: the dependencies of X's own definitions are not checked.
 *
 * @param hidden modules whose definitions this classpath can't show. A type that isn't found may come
 *   from one of them, so it is withheld and disclosed ([discloseHidden]) instead of reported missing.
 */
class LoadedAnnotationModules(val definitions: List<Definition>, private val hidden: List<String>) {
    val isComplete: Boolean get() = hidden.isEmpty()

    private var disclosed = false

    /**
     * KOIN-W008, once per compilation. Call for a type that wasn't found: a graph that resolves needs no
     * warning. Returns false when nothing is hidden, so the type really is missing.
     */
    fun discloseHidden(entry: String = "this entry point"): Boolean {
        if (isComplete) return false
        if (!disclosed) KoinPluginLogger.report(KoinDiagnostic.UnverifiableModuleHints(entry, hidden))
        disclosed = true
        return true
    }

    /** [modules] were just named by the entry point's own KOIN-W008: don't name them twice. */
    fun alreadyDisclosed(modules: Collection<String>) {
        if (modules.containsAll(hidden)) disclosed = true
    }

    companion object {
        fun none(): LoadedAnnotationModules = LoadedAnnotationModules(emptyList(), emptyList())
    }
}

/**
 * The `@Module` classes loaded through `X().module()` by [entryAnnotationModules] and by every module
 * reached from [rootModules]: edges walked in this compilation ([topology]) and in dependencies' hints.
 */
internal fun loadedAnnotationModules(
    rootModules: Collection<String>,
    entryAnnotationModules: Set<String>,
    topology: DslHintGenerator.ModuleTopology,
    dslHintGenerator: DslHintGenerator,
    annotationProcessor: KoinAnnotationProcessor,
): LoadedAnnotationModules {
    val modules = LinkedHashSet(entryAnnotationModules)
    for (owner in loadedModules(rootModules, topology.moduleIncludes, dslHintGenerator)) {
        modules += topology.annotationModuleLoads[owner].orEmpty()
        modules += dslHintGenerator.discoverModuleIncludesFromHints(owner).annotationModules
    }
    if (modules.isEmpty()) return LoadedAnnotationModules.none()
    KoinPluginLogger.debug { "  Annotation modules loaded by DSL modules: $modules" }
    val results = modules.map(annotationProcessor::getDefinitionsForModuleNamed)
    return LoadedAnnotationModules(
        definitions = results.flatMap { it.definitions },
        hidden = results.flatMap { it.unresolvedModules }.distinct(),
    )
}

/** [entryModules] and all they include, going past an `includes()` that could only be read in part. */
internal fun loadedModules(
    entryModules: Collection<String>,
    moduleIncludes: Map<String, List<String>>,
    dslHintGenerator: DslHintGenerator,
): Set<String> {
    val loaded = linkedSetOf<String>()
    val queue = ArrayDeque(entryModules)
    while (queue.isNotEmpty()) {
        val moduleId = queue.removeFirst()
        if (!loaded.add(moduleId)) continue
        queue.addAll(moduleIncludes[moduleId].orEmpty())
        queue.addAll(dslHintGenerator.discoverModuleIncludesFromHints(moduleId).edges)
    }
    return loaded
}
