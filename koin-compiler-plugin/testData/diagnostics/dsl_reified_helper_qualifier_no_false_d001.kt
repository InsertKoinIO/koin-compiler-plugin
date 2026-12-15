// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// Issue InsertKoinIO/koin#2499: a generic helper registers with named<T>(). Inside the helper, T is a
// type parameter, so the qualifier can't be read at compile time. It used to be read as "no qualifier",
// which gave a false KOIN-D001 for the qualified Cache<User> below (it resolves fine at runtime).
//
// EXPECTED: only KOIN-W018 for the helper's single. No KOIN-D001.
package testpkg

import org.koin.core.annotation.Qualifier
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

interface Cache<T : Any>
class InMemoryCache<T : Any> : Cache<T>
class User

inline fun <reified T : Any> Module.cache() =
    single<Cache<T>>(named<T>()) { InMemoryCache() }

class UserRepository(@Qualifier(User::class) val cache: Cache<User>)

val appModule = module {
    cache<User>()
    single<UserRepository>()
}

fun startApp() = koinApplication {
    modules(appModule)
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, funWithExtensionReceiver, functionDeclaration, inline,
interfaceDeclaration, lambdaLiteral, primaryConstructor, propertyDeclaration, reified, typeConstraint, typeParameter */
