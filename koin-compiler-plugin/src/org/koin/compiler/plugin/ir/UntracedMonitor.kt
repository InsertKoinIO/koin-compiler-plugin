package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrDeclaration
import org.jetbrains.kotlin.ir.declarations.IrEnumEntry
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.types.classFqName
import org.jetbrains.kotlin.ir.util.fqNameWhenAvailable
import org.jetbrains.kotlin.name.FqName
import org.koin.compiler.plugin.KoinDiagnostic
import org.koin.compiler.plugin.KoinPluginLogger

private val MONITOR = FqName("org.koin.core.annotation.Monitor")

/** KOIN-M002 once per compilation, at the first `@Monitor` declaration, when nothing traces it. */
internal fun reportUntracedMonitor(moduleFragment: IrModuleFragment) {
    val monitored = moduleFragment.files.flatMap { file -> file.declarations.flatMap(::monitoredDeclarations) }
    val first = monitored.firstOrNull() ?: return
    val origin = SourceOrigin.of(first)
    KoinPluginLogger.report(
        KoinDiagnostic.UntracedMonitor(describe(first), monitored.size - 1),
        origin.filePath,
        origin.line ?: -1,
        origin.column ?: -1,
    )
}

// Declarations only: a @Monitor inside a function body is not worth a walk of every body.
private fun monitoredDeclarations(declaration: IrDeclaration): List<IrDeclaration> = when (declaration) {
    is IrClass -> listOfNotNull(declaration.takeIf { it.isMonitored() }) +
        declaration.declarations.flatMap(::monitoredDeclarations)
    is IrSimpleFunction -> listOfNotNull(declaration.takeIf { it.isMonitored() })
    is IrEnumEntry -> declaration.correspondingClass?.declarations.orEmpty().flatMap(::monitoredDeclarations)
    else -> emptyList()
}

private fun describe(declaration: IrDeclaration): String = when (declaration) {
    is IrSimpleFunction -> "${declaration.fqNameWhenAvailable ?: declaration.name}()"
    is IrClass -> "${declaration.fqNameWhenAvailable ?: declaration.name}"
    else -> declaration.toString()
}

private fun IrDeclaration.isMonitored(): Boolean = annotations.any { it.type.classFqName == MONITOR }
