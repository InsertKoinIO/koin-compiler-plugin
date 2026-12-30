// `@Scope` + `@Scoped` on a library class that no local @ComponentScan covers: two FIR predicates
// match it (`@Scoped`, and `@Scope` since `@Scope` alone declares a definition), and the library
// must still export ONE hint for it.
//
// Golden `.fir.txt`: exactly one `definition_scoped` hint. JVM tolerates a duplicated hint
// signature; a KLIB does not link with one.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class LibScope

@Scope(LibScope::class)
@Scoped
class ExplicitPair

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
import lib.ExplicitPair
import lib.LibScope

fun box(): String {
    val koin = koinApplication { modules(AppModule().module()) }.koin
    val scope = koin.createScope("s", named<LibScope>())
    if (scope.get<ExplicitPair>() !== scope.get<ExplicitPair>()) return "FAIL: explicit pair is not scoped"
    return "OK"
}
