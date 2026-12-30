package org.koin.compiler.plugin

import org.jetbrains.kotlin.backend.konan.KonanConfigKeys
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.junit.jupiter.api.Test
import org.koin.compiler.adapter.KotlinAdapterLoader
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The module name that names the KLIB marker (#146, #149). The harness runs Kotlin 2.3.20, where Native
 * keeps it under its own key: read from the common key alone, no KLIB of that compiler gets a marker.
 */
class KlibModuleNameTest {

    @Test
    fun `the name comes from the Native key when the common one is unset`() {
        val configuration = CompilerConfiguration().apply { put(KonanConfigKeys.MODULE_NAME, "com.acme:core") }
        assertEquals("com.acme:core", KotlinAdapterLoader.current.moduleName(configuration))
    }

    @Test
    fun `the common key wins`() {
        val configuration = CompilerConfiguration().apply { put(CommonConfigurationKeys.MODULE_NAME, "core") }
        assertEquals("core", KotlinAdapterLoader.current.moduleName(configuration))
    }

    @Test
    fun `no key, no name`() {
        assertNull(KotlinAdapterLoader.current.moduleName(CompilerConfiguration()))
    }
}
