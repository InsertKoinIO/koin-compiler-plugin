// FILE: test.kt
// `@Scope` that only marks a scope declares no definition: `@Scope` with no argument, a class that
// is its own scope, a function returning its own scope.
import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Scope
import org.koin.core.qualifier.named

@Scope
class BareMarker

@Scope(SelfScope::class)
class SelfScope

class OtherScope

@Module
@ComponentScan
class TestModule {
    @Scope(OtherScope::class)
    fun otherScope(): OtherScope = OtherScope()
}

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val self = koin.createScope("self", named<SelfScope>())
    val other = koin.createScope("other", named<OtherScope>())

    if (koin.getOrNull<BareMarker>() != null) return "FAIL: @Scope with no argument became a definition"
    if (self.getOrNull<SelfScope>() != null) return "FAIL: a class that is its own scope became a definition"
    if (other.getOrNull<OtherScope>() != null) return "FAIL: a function returning its own scope became a definition"
    return "OK"
}
