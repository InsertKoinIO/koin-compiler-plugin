// A library class that is its own scope (`@Scope(X::class) class X`), and a function that returns
// its own scope class, are scope markers: no definition. FIR can only tell when `X::class` is
// resolved, which it is not when hints are declared early (this harness, or `debugLogs = true`),
// so a hint can reach the app. The app re-applies the rule on the resolved declaration and must
// register nothing for either.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Scope

@Scope(SelfScope::class)
class SelfScope

class SelfProvided

@Scope(SelfProvided::class)
fun selfProvided(): SelfProvided = SelfProvided()

// MODULE: app(lib)
// FILE: appmodule.kt
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan

@Module
@ComponentScan("lib")
class AppModule

// FILE: test.kt
import org.koin.dsl.koinApplication
import org.koin.core.qualifier.named
import lib.SelfProvided
import lib.SelfScope

fun box(): String {
    val koin = koinApplication { modules(AppModule().module()) }.koin
    val self = koin.createScope("s", named<SelfScope>())
    val provided = koin.createScope("p", named<SelfProvided>())
    if (self.getOrNull<SelfScope>() != null) return "FAIL: a class that is its own scope became a definition"
    if (provided.getOrNull<SelfProvided>() != null) return "FAIL: a function returning its own scope became a definition"
    return "OK"
}
