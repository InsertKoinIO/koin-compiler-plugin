// RUN_PIPELINE_TILL: BACKEND
// `@Scope` that only marks a scope is neither a definition nor an oversight: `@Scope` with no
// argument, a class that is its own scope, a function returning its own scope.
//
// EXPECTED: no KOIN-W016. One KOIN-D001 for the consumer of a marker: it proves no definition was
// generated for it.
// FILE: test.kt
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin

@Scope
class BareMarker

@Scope(SelfScope::class)
class SelfScope

class OtherScope

@Module
@ComponentScan("testpkg")
class AppModule {
    @Scope(OtherScope::class)
    fun otherScope(): OtherScope = OtherScope()
}

@Single
class NeedsMarker(val marker: BareMarker)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
