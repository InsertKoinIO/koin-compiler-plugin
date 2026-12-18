// MODULE: lib
// FILE: lib.kt
package lib

import org.koin.core.annotation.Module

@Module class Wide(val p0: Long = 0L, val p1: Long = 1L, val p2: Long = 2L, val p3: Long = 3L, val p4: Long = 4L, val p5: Long = 5L, val p6: Long = 6L, val p7: Long = 7L, val p8: Long = 8L, val p9: Long = 9L, val p10: Long = 10L, val p11: Long = 11L, val p12: Long = 12L, val p13: Long = 13L, val p14: Long = 14L, val p15: Long = 15L, val p16: Long = 16L, val p17: Long = 17L, val p18: Long = 18L, val p19: Long = 19L, val p20: Long = 20L, val p21: Long = 21L, val p22: Long = 22L, val p23: Long = 23L, val p24: Long = 24L, val p25: Long = 25L, val p26: Long = 26L, val p27: Long = 27L, val p28: Long = 28L, val p29: Long = 29L)
// MODULE: main(lib)
// FILE: main.kt
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

// Each start collects 8 external roots of 70 + 2 x 30 bytes, 1,040 in all.
// The per-file inline budget of 4,480 bytes takes 4 starts; the other 6 use helpers.
@KoinApplication(modules = [Wide::class, Wide::class, Wide::class, Wide::class, Wide::class, Wide::class, Wide::class, Wide::class]) class App

fun box(): String {
    val applications = listOf(
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
        koinApplication<App>(),
    )
    applications.forEach { it.close() }
    val helpers = Class.forName("MainKt").declaredMethods.count { "__koinCollectRoots" in it.name }
    return if (helpers == 6) "OK" else "FAIL $helpers helpers"
}
