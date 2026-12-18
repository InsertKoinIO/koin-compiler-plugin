// MODULE: lib
// FILE: lib.kt
package lib

import org.koin.core.annotation.Module

var created = 0
@Module class Root { init { created++ } }
// MODULE: main(lib)
// FILE: main.kt
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

// Three starts of 401 roots from a library in one method: collected inline, they would exceed the JVM's 64 KiB per method.
@KoinApplication(modules = [
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class,
])
object App

fun box(): String {
    koinApplication<App>().close()
    koinApplication<App>().close()
    koinApplication<App>().close()
    return if (created == 3) "OK" else "FAIL starts: $created"
}
