// RUN_PIPELINE_TILL: BACKEND
// Service only exists under named(enum), and Consumer asks for it without a qualifier: this fails
// at runtime with NoDefinitionFoundException. Reading named(enum) as "no qualifier" hides it.
//
// EXPECTED: KOIN-D001 for the unqualified Service.

// FILE: test.kt
package testpkg

import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

enum class Mode { A }

class Service
class Consumer(val service: Service)

val appModule = module {
    single(named(Mode.A)) { create(::Service) }
    single { create(::Consumer) }
}

fun main() {
    koinApplication { modules(appModule) }
}

/* GENERATED_FIR_TAGS: callableReference, classDeclaration, enumDeclaration, enumEntry, functionDeclaration,
lambdaLiteral, primaryConstructor, propertyDeclaration */
