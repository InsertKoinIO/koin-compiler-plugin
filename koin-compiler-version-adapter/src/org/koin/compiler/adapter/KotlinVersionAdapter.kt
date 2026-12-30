package org.koin.compiler.adapter

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.ir.declarations.IrExternalPackageFragment
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrMutableAnnotationContainer
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.name.FqName

/**
 * Version-split compiler operations.
 *
 * The plugin core is written against the compiler APIs shared by all supported
 * Kotlin versions. The few operations whose binary or source contract differs
 * between versions live here, with one implementation per supported Kotlin line
 * (each compiled against its own kotlin-compiler artifact and selected at plugin
 * load by [KotlinAdapterLoader]).
 *
 * Keep this interface minimal: a member is only justified by a concrete
 * incompatibility, documented via [KotlinApiChange].
 */
interface KotlinVersionAdapter {

    /** Kotlin version this adapter was compiled against (e.g. "2.3.20"). */
    val baselineKotlin: String

    /**
     * Registers the plugin's FIR and IR extensions.
     */
    @KotlinApiChange(
        inVersion = "2.4.0",
        kind = KotlinApiChange.Kind.SIGNATURE,
        note = "FirExtensionRegistrarAdapter.Companion stopped extending ProjectExtensionDescriptor; " +
            "registration bytecode compiled against an older compiler fails with a ClassCastException (GH #19)",
    )
    fun registerCompilerExtensions(
        storage: CompilerPluginRegistrar.ExtensionStorage,
        firRegistrar: FirExtensionRegistrar,
        irExtension: IrGenerationExtension,
    )

    /**
     * Replaces [target]'s annotation list with [annotations].
     */
    @KotlinApiChange(
        inVersion = "2.4.0",
        kind = KotlinApiChange.Kind.SIGNATURE,
        note = "IrAnnotationContainer.annotations became List<IrAnnotation>; assigning List<IrConstructorCall> " +
            "no longer compiles and requires per-version conversion",
    )
    fun setAnnotations(
        target: IrMutableAnnotationContainer,
        annotations: List<IrConstructorCall>,
    )

    /**
     * Recomputes and replaces [declaration]'s deprecations provider after its
     * annotations changed (e.g. a generated @Deprecated(HIDDEN) marker).
     */
    @KotlinApiChange(
        inVersion = "2.4.0",
        kind = KotlinApiChange.Kind.SIGNATURE,
        note = "getDeprecationsProvider's FirAnnotationContainer receiver was specialized to " +
            "FirCallableDeclaration/FirClassLikeDeclaration; 2.3.20-compiled bytecode throws NoSuchMethodError",
    )
    fun refreshDeprecations(
        declaration: FirCallableDeclaration,
        session: FirSession,
    )

    /**
     * A detached external package fragment for [packageFqName], parent of a stand-in class for a type
     * off the classpath. [compiledModule] is the module being compiled: Kotlin 2.5 fragments name a module.
     */
    @KotlinApiChange(
        inVersion = "2.5.0",
        kind = KotlinApiChange.Kind.SIGNATURE,
        note = "IrExternalPackageFragmentImpl's constructor gained an IrModuleFragment parameter (2.5.0-Beta2)",
    )
    fun createExternalPackageFragment(
        packageFqName: FqName,
        compiledModule: IrModuleFragment,
    ): IrExternalPackageFragment

    /**
     * The compilation's module name, on KLIB targets the KLIB's `unique_name`. Null when the compiler
     * sets none.
     */
    @KotlinApiChange(
        inVersion = "2.4.0",
        kind = KotlinApiChange.Kind.RENAMED,
        note = "Kotlin/Native 2.3 keeps the name under KonanConfigKeys.MODULE_NAME and leaves " +
            "CommonConfigurationKeys.MODULE_NAME unset; 2.4.0 removed the class and uses the common key (GH #146)",
    )
    fun moduleName(configuration: CompilerConfiguration): String?
}
