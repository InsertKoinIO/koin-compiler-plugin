package org.koin.compiler.plugin.ir

import org.jetbrains.kotlin.compiler.plugin.template.runners.AbstractJvmBoxTest
import org.jetbrains.kotlin.test.backend.handlers.JvmBinaryArtifactHandler
import org.jetbrains.kotlin.test.builders.TestConfigurationBuilder
import org.jetbrains.kotlin.test.builders.configureJvmArtifactsHandlersStep
import org.jetbrains.kotlin.test.directives.CodegenTestDirectives
import org.jetbrains.kotlin.test.directives.FirDiagnosticsDirectives
import org.jetbrains.kotlin.test.model.BinaryArtifacts
import org.jetbrains.kotlin.test.model.TestModule
import org.jetbrains.kotlin.test.services.TestServices
import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassVisitor
import org.jetbrains.org.objectweb.asm.Opcodes
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #153: the class of a generated `…Module.kt` file had a SMAP line entry `1#1,0:1`
 * (maps 0 lines). R8 9.5.28 fails on it with "Invalid range: 1 > 0".
 */
class GeneratedFileSmapTest : AbstractJvmBoxTest() {

    override fun configure(builder: TestConfigurationBuilder) = with(builder) {
        super.configure(this)
        defaultDirectives {
            -CodegenTestDirectives.DUMP_IR
            -FirDiagnosticsDirectives.FIR_DUMP
        }
        configureJvmArtifactsHandlersStep { useHandlers(::SmapCollector) }
    }

    @Test
    fun `generated module file has no empty SMAP line range`() {
        smaps.clear()
        runTest("koin-compiler-plugin/testData/smap/module_definitions.kt")

        val moduleSmap = smaps.entries.singleOrNull { it.key.endsWith("AppModuleModuleKt.class") }
        assertTrue(moduleSmap != null, "no SMAP on the generated module class: ${smaps.keys}")

        val emptyRanges = smaps.flatMap { (file, smap) ->
            lineEntries(smap).filter { it.isEmptyRange() }.map { "$file: $it" }
        }
        assertEquals(emptyList(), emptyRanges, "SMAP line entries that map 0 lines")
    }

    // Line entries of the Kotlin stratum, e.g. "1#1,5:1" (5 lines) or "1#1:1" (1 line).
    private fun lineEntries(smap: String): List<String> =
        smap.lines().dropWhile { it != "*L" }.drop(1).takeWhile { !it.startsWith("*") }

    private fun String.isEmptyRange(): Boolean = substringBefore(':').substringAfter(',', "1") == "0"

    private class SmapCollector(testServices: TestServices) : JvmBinaryArtifactHandler(testServices) {
        override fun processModule(module: TestModule, info: BinaryArtifacts.Jvm) {
            info.classFileFactory.asList().filter { it.relativePath.endsWith(".class") }.forEach { file ->
                ClassReader(file.asByteArray()).accept(
                    object : ClassVisitor(Opcodes.API_VERSION) {
                        override fun visitSource(source: String?, debug: String?) {
                            if (debug != null) smaps[file.relativePath] = debug
                        }
                    },
                    ClassReader.SKIP_CODE,
                )
            }
        }

        override fun processAfterAllModules(someAssertionWasFailed: Boolean) = Unit
    }

    private companion object {
        val smaps = java.util.concurrent.ConcurrentHashMap<String, String>()
    }
}
