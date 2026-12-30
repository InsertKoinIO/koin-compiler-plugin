// FILE: test.kt
// `@Scope` alone on a @Module function with no declared return type, or inherited from a base
// class, is not a definition (KOIN-W016): a module that includes this one could not see it, so this
// module registers nothing either. The declared one, and both shapes with `@Scoped`, are registered.
package testpkg

import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.qualifier.named

class MyScope
class Implicit
class Inherited
class Declared
class PairImplicit
class PairInherited

open class BaseModule {
    @Scope(MyScope::class)
    fun inherited(): Inherited = Inherited()

    @Scope(MyScope::class)
    @Scoped
    fun pairInherited(): PairInherited = PairInherited()
}

@Module
class TestModule : BaseModule() {
    @Scope(MyScope::class)
    fun implicit() = Implicit()

    @Scope(MyScope::class)
    fun declared(): Declared = Declared()

    @Scope(MyScope::class)
    @Scoped
    fun pairImplicit() = PairImplicit()
}

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val scope = koin.createScope("scope", named<MyScope>())

    if (scope.getOrNull<Implicit>() != null) return "FAIL: undeclared return type registered"
    if (scope.getOrNull<Inherited>() != null) return "FAIL: inherited function registered"
    if (scope.getOrNull<Declared>() == null) return "FAIL: declared function not registered"
    if (scope.getOrNull<PairImplicit>() == null) return "FAIL: @Scoped function with no declared return type not registered"
    if (scope.getOrNull<PairInherited>() == null) return "FAIL: inherited @Scoped function not registered"
    return "OK"
}
