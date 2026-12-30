package org.koin.compiler.adapter.k250

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.getDeprecationsProvider
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrarAdapter
import org.jetbrains.kotlin.ir.declarations.IrExternalPackageFragment
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrMutableAnnotationContainer
import org.jetbrains.kotlin.ir.declarations.impl.IrExternalPackageFragmentImpl
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.symbols.impl.IrExternalPackageFragmentSymbolImpl
import org.jetbrains.kotlin.name.FqName
import org.koin.compiler.adapter.KotlinVersionAdapter

/**
 * [KotlinVersionAdapter] for the Kotlin 2.5 line — compiled against
 * kotlin-compiler 2.5.0, where IrExternalPackageFragmentImpl names its module.
 * The rest is the 2.4 contract. Never reference this class directly; it is
 * loaded by KotlinAdapterLoader when the running compiler matches.
 */
class Kotlin250Adapter : KotlinVersionAdapter {

    override val baselineKotlin: String = "2.5.0"

    override fun registerCompilerExtensions(
        storage: CompilerPluginRegistrar.ExtensionStorage,
        firRegistrar: FirExtensionRegistrar,
        irExtension: IrGenerationExtension,
    ) {
        with(storage) {
            FirExtensionRegistrarAdapter.registerExtension(firRegistrar)
            IrGenerationExtension.registerExtension(irExtension)
        }
    }

    override fun setAnnotations(
        target: IrMutableAnnotationContainer,
        annotations: List<IrConstructorCall>,
    ) {
        // annotations is List<IrAnnotation> since 2.4.0
        target.annotations = annotations.map { it.asIrAnnotation() }
    }

    override fun createExternalPackageFragment(
        packageFqName: FqName,
        compiledModule: IrModuleFragment,
    ): IrExternalPackageFragment =
        IrExternalPackageFragmentImpl(IrExternalPackageFragmentSymbolImpl(), packageFqName, compiledModule)

    override fun moduleName(configuration: CompilerConfiguration): String? =
        configuration.get(CommonConfigurationKeys.MODULE_NAME)

    override fun refreshDeprecations(
        declaration: FirCallableDeclaration,
        session: FirSession,
    ) {
        declaration.replaceDeprecationsProvider(declaration.getDeprecationsProvider(session))
    }

    private fun IrConstructorCall.asIrAnnotation(): org.jetbrains.kotlin.ir.expressions.IrAnnotation =
        this as? org.jetbrains.kotlin.ir.expressions.IrAnnotation
            ?: org.jetbrains.kotlin.ir.expressions.impl.IrAnnotationImpl(
                startOffset = startOffset,
                endOffset = endOffset,
                type = type,
                symbol = symbol,
                typeArgumentsCount = typeArguments.size,
                constructorTypeArgumentsCount = constructorTypeArgumentsCount,
                origin = origin,
                source = source,
            ).also { annotation ->
                for (index in arguments.indices) {
                    annotation.arguments[index] = arguments[index]
                }
            }
}
