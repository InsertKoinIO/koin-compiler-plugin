// FILE: test.kt
// `@Scope` with no definition annotation on a function declares a scoped definition too: a function
// of a @Module class, and a top-level function found by @ComponentScan.
package testpkg

import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Scope
import org.koin.core.qualifier.named

class MyScope
class Clock
class Ticker(val clock: Clock)
class NamedThing

@Module
@ComponentScan("testpkg")
class TestModule {
    @Scope(MyScope::class)
    fun clock(): Clock = Clock()

    @Scope(name = "named")
    fun namedThing(): NamedThing = NamedThing()
}

// Its parameter is resolved inside the same scope.
@Scope(MyScope::class)
fun ticker(clock: Clock): Ticker = Ticker(clock)

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val scope1 = koin.createScope("scope1", named<MyScope>())
    val scope2 = koin.createScope("scope2", named<MyScope>())
    val namedScope = koin.createScope("n", named("named"))

    val clock = scope1.get<Clock>()
    if (clock !== scope1.get<Clock>()) return "FAIL: module function not scoped"
    if (clock === scope2.get<Clock>()) return "FAIL: module function shared across scopes"
    val ticker = scope1.get<Ticker>()
    if (ticker !== scope1.get<Ticker>()) return "FAIL: top-level function not scoped"
    if (ticker.clock !== clock) return "FAIL: parameter not resolved from the scope"
    if (namedScope.get<NamedThing>() !== namedScope.get<NamedThing>()) return "FAIL: named scope function not scoped"
    if (koin.getOrNull<Clock>() != null) return "FAIL: visible from the root scope"
    return "OK"
}
