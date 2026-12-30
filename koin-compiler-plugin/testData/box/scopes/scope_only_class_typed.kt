// FILE: test.kt
// `@Scope(X::class)` with no definition annotation declares a scoped definition, as `@Scope` +
// `@Scoped` does. Before 1.3.0 it declared nothing (KOIN-W016), and resolving it failed at runtime.
import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Scope
import org.koin.core.qualifier.named

@Module
@ComponentScan
class TestModule

class MyScope

interface Greeter

@Scope(MyScope::class)
class ScopedService

// An interface is auto-bound, as for any other definition.
@Scope(MyScope::class)
class ScopedGreeter : Greeter

// A dependency resolved inside the same scope.
@Scope(MyScope::class)
class ScopedConsumer(val service: ScopedService)

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val scope1 = koin.createScope("scope1", named<MyScope>())
    val scope2 = koin.createScope("scope2", named<MyScope>())

    val service = scope1.get<ScopedService>()
    if (service !== scope1.get<ScopedService>()) return "FAIL: not one instance per scope"
    if (service === scope2.get<ScopedService>()) return "FAIL: shared across scopes"
    if (scope1.get<Greeter>() !== scope1.get<ScopedGreeter>()) return "FAIL: interface not bound"
    if (scope1.get<ScopedConsumer>().service !== service) return "FAIL: dependency not from the scope"
    if (koin.getOrNull<ScopedService>() != null) return "FAIL: visible from the root scope"
    return "OK"
}
