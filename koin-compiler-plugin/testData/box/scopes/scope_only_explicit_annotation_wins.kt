// FILE: test.kt
// A definition annotation next to `@Scope` still decides: `@Scope` alone means scoped only when
// nothing else is written. `@Factory` stays a factory, and `@Scoped(binds = [])` still binds nothing.
import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.qualifier.named

@Module
@ComponentScan
class TestModule

class MyScope

interface Greeter

@Scope(MyScope::class)
@Factory
class FactoryInScope

@Scope(MyScope::class)
@Scoped(binds = [])
class Unbound : Greeter

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val scope = koin.createScope("scope", named<MyScope>())

    if (scope.get<FactoryInScope>() === scope.get<FactoryInScope>()) return "FAIL: @Factory became scoped"
    if (scope.get<Unbound>() !== scope.get<Unbound>()) return "FAIL: @Scoped not scoped"
    if (scope.getOrNull<Greeter>() != null) return "FAIL: binds = [] ignored"
    return "OK"
}
