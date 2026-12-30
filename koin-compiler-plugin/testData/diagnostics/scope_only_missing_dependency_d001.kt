// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone is a scoped definition, so its constructor is validated like any other. Before
// 1.3.0 this code got KOIN-W016 and no validation.
//
// EXPECTED: one KOIN-D001 for the dependency nobody provides. No KOIN-W016.
// FILE: test.kt
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.plugin.module.dsl.startKoin

class MyScope
class Missing

@Scope(MyScope::class)
class NeedsMissing(val missing: Missing)

@Module
@ComponentScan("testpkg")
class AppModule

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
