// MODULE: lib
// FILE: lib.kt
package lib

import org.koin.core.annotation.Module

var created = 0
@Module class Leaf(val p0: Long = 0L, val p1: Long = 1L, val p2: Long = 2L, val p3: Long = 3L, val p4: Long = 4L, val p5: Long = 5L, val p6: Long = 6L, val p7: Long = 7L, val p8: Long = 8L, val p9: Long = 9L, val p10: Long = 10L, val p11: Long = 11L, val p12: Long = 12L, val p13: Long = 13L, val p14: Long = 14L, val p15: Long = 15L, val p16: Long = 16L, val p17: Long = 17L, val p18: Long = 18L, val p19: Long = 19L) { init { created++ } }
// MODULE: main(lib)
// FILE: main.kt
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

// 768 includes whose receivers pass 20 default arguments: the collector of Agg would exceed 64 KiB.
@Module(includes = [
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
    Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class, Leaf::class,
])
class Agg

@KoinApplication(modules = [Agg::class])
object App

fun box(): String {
    koinApplication<App>().close()
    return if (created > 0) "OK" else "FAIL starts: $created"
}
