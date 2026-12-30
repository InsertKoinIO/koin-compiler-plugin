package org.jetbrains.kotlin.compiler.plugin.template.services

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrarAdapter
import org.jetbrains.kotlin.test.builders.TestConfigurationBuilder
import org.jetbrains.kotlin.test.model.TestModule
import org.jetbrains.kotlin.test.services.EnvironmentConfigurator
import org.jetbrains.kotlin.test.services.TestServices
import org.koin.compiler.plugin.KoinPluginLogger
import org.koin.compiler.plugin.KoinPluginRegistrar
import org.koin.compiler.plugin.ir.KoinIrExtension
import org.koin.compiler.plugin.ir.ModuleCodegenOptions

/**
 * Thread-local holder for captured compiler error messages during tests.
 * Uses ThreadLocal to avoid cross-test contamination when tests run in parallel.
 * Cleared before each test run by [AbstractJvmErrorMessageTest].
 */
object CapturedErrors {
    private val threadLocalErrors = ThreadLocal.withInitial { mutableListOf<String>() }
    private val threadLocalLocations = ThreadLocal.withInitial { mutableListOf<String>() }

    val errors: MutableList<String> get() = threadLocalErrors.get()

    /**
     * `File.kt:line:column` (or `-` when unlocated) + first message line, per typed Koin diagnostic.
     * The column matters: Kotlin's Gradle renderer prints no position at all when it is 0.
     */
    val locations: MutableList<String> get() = threadLocalLocations.get()

    fun clear() {
        threadLocalErrors.get().clear()
        threadLocalLocations.get().clear()
    }
}

/**
 * Wraps a [MessageCollector] to capture diagnostic-shaped messages for assertion in
 * golden file tests.
 *
 * Captures:
 *  - All ERROR-severity messages (catches Koin diagnostics + Kotlin compiler errors)
 *  - WARNING and STRONG_WARNING messages that carry a typed `[Koin][KOIN-...]` prefix (catches
 *    Koin's warning-class diagnostics: KOIN-W*** / KOIN-M*** / KOIN-P***, and the notes a failing
 *    build reports at STRONG_WARNING). Non-typed
 *    `[Koin]` user/debug logs are intentionally excluded so golden files stay focused
 *    on the diagnostic catalog.
 */
class CapturingMessageCollector(private val delegate: MessageCollector) : MessageCollector {
    override fun clear() = delegate.clear()
    override fun hasErrors(): Boolean = delegate.hasErrors()

    override fun report(severity: CompilerMessageSeverity, message: String, location: CompilerMessageSourceLocation?) {
        val isTypedKoinDiagnostic = message.startsWith("[Koin][KOIN-")
        if (severity == CompilerMessageSeverity.ERROR ||
            (severity.isWarning && isTypedKoinDiagnostic)
        ) {
            CapturedErrors.errors.add(message)
        }
        if (isTypedKoinDiagnostic) {
            val at = location?.let { "${it.path.substringAfterLast('/')}:${it.line}:${it.column}" } ?: "-"
            CapturedErrors.locations.add("$at ${message.lineSequence().first()}")
        }
        delegate.report(severity, message, location)
    }
}

fun TestConfigurationBuilder.configurePlugin() {
    useConfigurators(::ExtensionRegistrarConfigurator)
    useDirectives(KoinTestDirectives)
    configureAnnotations()
}

private class ExtensionRegistrarConfigurator(testServices: TestServices) : EnvironmentConfigurator(testServices) {
    override fun CompilerPluginRegistrar.ExtensionStorage.registerCompilerExtensions(
        module: TestModule,
        configuration: CompilerConfiguration
    ) {
        val rawCollector = configuration.get(CommonConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)
        val messageCollector = CapturingMessageCollector(rawCollector)
        // Initialize the logger for tests: user and debug logs on, unless the test disables userLogs.
        // Disable aiAssist so golden `.errors.txt` files exercise diagnostic content only,
        // not the trailing CTA banner — the CTA has its own coverage in KoinDiagnosticTest.
        val compileSafety = KoinTestDirectives.DISABLE_COMPILE_SAFETY !in module.directives
        val userLogs = KoinTestDirectives.DISABLE_USER_LOGS !in module.directives
        KoinPluginLogger.init(
            messageCollector,
            userLogs = userLogs,
            debugLogs = true,
            compileSafety = compileSafety,
            aiAssist = false,
        )
        if (KoinTestDirectives.OMIT_SCAN_COMPLETION_MARKERS in module.directives) {
            KoinPluginLogger.simulateProducerWithoutScanCompletionMarkers()
        }
        val flattenModules = KoinTestDirectives.DISABLE_FLATTEN_MODULES !in module.directives
        val options = ModuleCodegenOptions(flattenModules)
        val moduleName = configuration.get(CommonConfigurationKeys.MODULE_NAME)
        FirExtensionRegistrarAdapter.registerExtension(KoinPluginRegistrar(options.flattenModules, moduleName))
        IrGenerationExtension.registerExtension(
            KoinIrExtension(
                moduleOptions = options,
                lookupTracker = null,
                expectActualTracker = org.jetbrains.kotlin.incremental.components.ExpectActualTracker.DoNothing,
                messageCollector = messageCollector,
                flagsHandle = KoinPluginLogger.captureFlags(),
                kotzillaTracesMonitor = KoinTestDirectives.KOTZILLA_MONITOR in module.directives,
            ),
        )
    }
}
