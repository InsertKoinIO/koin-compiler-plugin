// A library whose own @ComponentScan covers its `@Scope`-only definitions (not orphans): the app
// includes the library's module and gets them through that module.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope

class LibScope

@Scope(LibScope::class)
class LibData

@Scope(name = "lib_named")
class LibNamed

class LibClock

@Scope(LibScope::class)
fun libClock(data: LibData): LibClock = LibClock()

@Module
@ComponentScan("lib")
class LibModule

// MODULE: app(lib)
// FILE: app/App.kt
import org.koin.core.annotation.Module
import org.koin.dsl.koinApplication
import org.koin.core.qualifier.named
import lib.LibClock
import lib.LibData
import lib.LibModule
import lib.LibNamed
import lib.LibScope

@Module(includes = [LibModule::class])
class AppModule

fun box(): String {
    val koin = koinApplication { modules(AppModule().module()) }.koin
    val scope = koin.createScope("lib-1", named<LibScope>())
    val data = scope.getOrNull<LibData>() ?: return "FAIL: LibData not defined in LibScope"
    if (data !== scope.get<LibData>()) return "FAIL: LibData is not scoped"
    if (scope.getOrNull<LibClock>() == null) return "FAIL: LibClock not defined in LibScope"
    if (koin.getOrNull<LibData>() != null) return "FAIL: LibData visible from the root"
    val named = koin.createScope("named-1", named("lib_named"))
    if (named.getOrNull<LibNamed>() == null) return "FAIL: LibNamed not defined in its named scope"
    return "OK"
}
