// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone on a ViewModel or a Worker generates NO definition: a scoped ViewModel is kept by
// its scope after onCleared, and a Worker is created by WorkManager from the root scope. The class
// keeps KOIN-W016, with the annotation to add. Same rule for a function, by its return type.
//
// koin-core-viewmodel and androidx aren't on the test classpath: the stubs have the real FqNames.
//
// EXPECTED: KOIN-W016 on each of the four declarations, and KOIN-D001 for each consumer: the
// KOIN-D001 is what proves no definition was generated. The explicit pair `@Scope` + `@Scoped` on a
// ViewModel stays accepted, with no message.

// FILE: viewmodel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: worker.kt
package androidx.work

abstract class ListenableWorker

// FILE: test.kt
package testpkg

import androidx.lifecycle.ViewModel
import androidx.work.ListenableWorker
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

class ScreenScope

// The ViewModel supertype is not direct.
abstract class BaseViewModel : ViewModel()

@Scope(ScreenScope::class)
class HomeViewModel : BaseViewModel()

@Scope(ScreenScope::class)
class SyncWorker : ListenableWorker()

class DetailViewModel : BaseViewModel()
class ListViewModel : BaseViewModel()

@Scope(ScreenScope::class)
fun detailViewModel(): DetailViewModel = DetailViewModel()

@Module
@ComponentScan("testpkg")
class AppModule {
    @Scope(ScreenScope::class)
    fun listViewModel(): ListViewModel = ListViewModel()
}

@Scope(ScreenScope::class)
@Scoped
class ExplicitViewModel : BaseViewModel()

@Scope(ScreenScope::class)
@Scoped
class Screen(
    val home: HomeViewModel,
    val worker: SyncWorker,
    val detail: DetailViewModel,
    val list: ListViewModel,
    val explicit: ExplicitViewModel,
)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
