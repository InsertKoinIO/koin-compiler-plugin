// RUN_PIPELINE_TILL: BACKEND
// A library @Module with two `@Scope`-only functions the app cannot see as definitions: one has no
// declared return type, one is inherited from a base class. The library registers neither and
// reports KOIN-W016, so the app's KOIN-D001 is true: both fail at runtime.
// Before, the library registered both and the app's KOIN-D001 was false.
//
// `libClock()` next to them, and the same two shapes with `@Scoped`, are definitions on both sides.
//
// EXPECTED: KOIN-W016 for `libImplicit()` and `libInherited()` in the library, KOIN-D001 for
// lib.LibImplicit and lib.LibInherited in the app. Nothing else.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class LibScope

class LibImplicit
class LibInherited
class LibClock
class LibPairImplicit
class LibPairInherited

open class LibBase {
    @Scope(LibScope::class)
    fun libInherited(): LibInherited = LibInherited()

    @Scope(LibScope::class)
    @Scoped
    fun libPairInherited(): LibPairInherited = LibPairInherited()
}

@Module
class LibModule : LibBase() {
    @Scope(LibScope::class)
    fun libImplicit() = LibImplicit()

    @Scope(LibScope::class)
    fun libClock(): LibClock = LibClock()

    @Scope(LibScope::class)
    @Scoped
    fun libPairImplicit() = LibPairImplicit()
}

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibClock
import lib.LibImplicit
import lib.LibInherited
import lib.LibModule
import lib.LibPairImplicit
import lib.LibPairInherited
import lib.LibScope
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

@Module(includes = [LibModule::class])
@ComponentScan("app")
class AppModule

@Scope(LibScope::class)
@Scoped
class NeedsLib(
    val implicit: LibImplicit,
    val inherited: LibInherited,
    val clock: LibClock,
    val pairImplicit: LibPairImplicit,
    val pairInherited: LibPairInherited,
)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
