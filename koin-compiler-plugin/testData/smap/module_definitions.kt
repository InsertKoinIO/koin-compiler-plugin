// FILE: test.kt
// Input for GeneratedFileSmapTest (not a generated box test). Issue #153: a definition with a
// constructor dependency makes the generated module() inline Scope.get<T>(), which gives the
// generated file a SMAP. No line entry in it may map 0 lines.
package repro

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.koinApplication

@Singleton
class Greeter

@Singleton
class Repository(val greeter: Greeter)

@Module
@ComponentScan("repro")
class AppModule

fun box(): String {
    val koin = koinApplication { modules(AppModule().module()) }.koin
    return if (koin.get<Repository>().greeter === koin.get<Greeter>()) "OK" else "FAIL"
}
