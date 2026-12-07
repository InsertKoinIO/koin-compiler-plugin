package org.koin.compiler.plugin

import org.gradle.api.Project
import org.gradle.api.provider.Property
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KotzillaMonitorTest {

    // Kotzilla 3.1+ traces @Monitor when both are true, their default.
    interface Kotzilla31Extension {
        val enabled: Property<Boolean>
        val monitorInstrumentation: Property<Boolean>
    }

    interface Kotzilla30Extension {
        val enabled: Property<Boolean>
    }

    private fun projectWithKotzilla31(configure: Kotzilla31Extension.() -> Unit = {}): Project =
        ProjectBuilder.builder().build().also {
            it.extensions.create("kotzilla", Kotzilla31Extension::class.java).apply {
                enabled.convention(true)
                monitorInstrumentation.convention(true)
                configure()
            }
        }

    @Test
    fun `the Kotzilla 3_1+ extension traces Monitor by default`() {
        assertTrue(kotzillaTracesMonitor(projectWithKotzilla31()))
    }

    @Test
    fun `monitorInstrumentation = false leaves Monitor untraced`() {
        assertFalse(kotzillaTracesMonitor(projectWithKotzilla31 { monitorInstrumentation.set(false) }))
    }

    @Test
    fun `a disabled Kotzilla plugin leaves Monitor untraced`() {
        assertFalse(kotzillaTracesMonitor(projectWithKotzilla31 { enabled.set(false) }))
    }

    @Test
    fun `an older Kotzilla extension does not trace Monitor`() {
        val project = ProjectBuilder.builder().build()
        project.extensions.create("kotzilla", Kotzilla30Extension::class.java).enabled.set(true)

        assertFalse(kotzillaTracesMonitor(project))
    }

    @Test
    fun `no Kotzilla extension does not trace Monitor`() {
        assertFalse(kotzillaTracesMonitor(ProjectBuilder.builder().build()))
    }
}
