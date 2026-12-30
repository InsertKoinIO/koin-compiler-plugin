// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone on a function of a @Module class is a definition only when a module that includes
// this one can see it. It cannot for a function with no declared return type, nor for a function the
// @Module class inherits: the module then registers nothing either, and says so with KOIN-W016.
// Without it the module registered a definition its consumers reported as missing.
//
// EXPECTED: KOIN-W016 on `implicit()` and `inherited()`, and KOIN-D001 for their two consumers: the
// KOIN-D001 is what proves no definition was generated. Nothing for `declared()`, nor for
// `pairImplicit()` and `pairInherited()`: with `@Scoped` the annotation decides, no proof is needed.

// FILE: test.kt
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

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
@ComponentScan("testpkg")
class AppModule : BaseModule() {
    @Scope(MyScope::class)
    fun implicit() = Implicit()

    @Scope(MyScope::class)
    fun declared(): Declared = Declared()

    @Scope(MyScope::class)
    @Scoped
    fun pairImplicit() = PairImplicit()
}

@Scope(MyScope::class)
@Scoped
class Screen(
    val implicit: Implicit,
    val inherited: Inherited,
    val declared: Declared,
    val pairImplicit: PairImplicit,
    val pairInherited: PairInherited,
)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
