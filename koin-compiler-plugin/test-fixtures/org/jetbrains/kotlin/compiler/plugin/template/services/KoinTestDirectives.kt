package org.jetbrains.kotlin.compiler.plugin.template.services

import org.jetbrains.kotlin.test.directives.model.SimpleDirectivesContainer

/**
 * Per-test overrides for `koinCompiler { }` options that [ExtensionRegistrarConfigurator]
 * otherwise hardcodes for every test. Add a new directive here (and thread it through the
 * configurator) when a test needs to flip an option away from its hardcoded default.
 */
object KoinTestDirectives : SimpleDirectivesContainer() {
    /** Mirrors `koinCompiler { flattenModules = false }` for the test module it's declared on. */
    val DISABLE_FLATTEN_MODULES by directive(
        description = "Construct a module at each include, without per-start deduplication",
    )

    /** Mirrors `koinCompiler { compileSafety = false }` for the test module it's declared on. */
    val DISABLE_COMPILE_SAFETY by directive(
        description = "Disable compile-safety hint generation/validation for this test module"
    )

    /** Mirrors a default build: `koinCompiler { userLogs = false }` for the test module it's declared on. */
    val DISABLE_USER_LOGS by directive(
        description = "Compile this test module with userLogs off, as a default build does",
    )

    /** Mirrors a module with the Kotzilla Gradle plugin 3.1+ applied, which traces `@Monitor` itself. */
    val KOTZILLA_MONITOR by directive(
        description = "The Kotzilla Gradle plugin 3.1+ instruments @Monitor in this test module",
    )

    /** Builds this test module like a plugin from before the empty-scan marker. */
    val OMIT_SCAN_COMPLETION_MARKERS by directive(
        description = "Emit no empty-scan completion marker, as an older plugin version would",
    )
}
