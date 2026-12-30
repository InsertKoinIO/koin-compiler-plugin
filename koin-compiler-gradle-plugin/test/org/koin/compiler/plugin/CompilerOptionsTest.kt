package org.koin.compiler.plugin

import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption
import kotlin.test.Test
import kotlin.test.assertEquals

class CompilerOptionsTest {

    private fun extension(configure: KoinGradleExtension.() -> Unit = {}): KoinGradleExtension {
        val project = ProjectBuilder.builder().build()
        return project.extensions.create("koinCompiler", KoinGradleExtension::class.java).apply(configure)
    }

    private fun List<SubpluginOption>.valueOf(key: String) = single { it.key == key }.value

    @Test
    fun `flattenModules is on by default`() {
        assertEquals("true", compilerOptions(extension(), ":app", kotzillaMonitor = false).valueOf("flattenModules"))
    }

    @Test
    fun `flattenModules = false turns it off`() {
        val options = compilerOptions(extension { flattenModules.set(false) }, ":app", kotzillaMonitor = false)
        assertEquals("false", options.valueOf("flattenModules"))
    }
}
