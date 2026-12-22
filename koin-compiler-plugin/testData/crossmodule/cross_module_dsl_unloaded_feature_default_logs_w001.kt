// RUN_PIPELINE_TILL: BACKEND
// A default build (userLogs off) must still show KOIN-W001. The feature module
// resolves its own type, so no call-site check fails: W001 is the only signal that `featureModule`
// is never loaded, and `FeatureScreen().vm` throws NoDefinitionFoundException at runtime.
//
// EXPECTED: KOIN-W001 naming featureModule, at WARNING with userLogs off.

// MODULE: feature
// DISABLE_USER_LOGS
// FILE: feature/Feature.kt
package feature

import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory

class FeatureVM

val featureModule = module {
    factory<FeatureVM>()
}

class FeatureScreen : KoinComponent {
    val vm: FeatureVM by inject()
}

// MODULE: app(feature)
// DISABLE_USER_LOGS
// FILE: app/App.kt
package app

import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class AppThing

val appModule = module {
    single<AppThing>()
}

fun main() {
    startKoin {
        modules(appModule)
    }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, lambdaLiteral, propertyDeclaration, propertyDelegate */
