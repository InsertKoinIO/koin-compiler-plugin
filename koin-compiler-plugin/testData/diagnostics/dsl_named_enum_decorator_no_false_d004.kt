// RUN_PIPELINE_TILL: BACKEND
// A decorator registered under named(enum) that wraps the unqualified definition of the same type.
// Reading named(enum) as "no qualifier" merges the two definitions, and CachedRepo then looks like
// it depends on itself. The decorator comes first on purpose: the other order hides the problem.
//
// EXPECTED: no diagnostic, the graph is valid.

// FILE: test.kt
package testpkg

import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

enum class Mode { CACHED }

interface Repo
class RealRepo : Repo
class CachedRepo(val delegate: Repo) : Repo

val appModule = module {
    single<Repo>(named(Mode.CACHED)) { create(::CachedRepo) }
    single<Repo> { create(::RealRepo) }
}

fun main() {
    koinApplication { modules(appModule) }
}

/* GENERATED_FIR_TAGS: callableReference, classDeclaration, enumDeclaration, enumEntry, functionDeclaration,
interfaceDeclaration, lambdaLiteral, primaryConstructor, propertyDeclaration */
