package examples.createqualifier

import org.koin.core.annotation.Named
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

/**
 * `create(::T)` definitions with a qualifier, on the call or annotated on the target.
 * In commonMain so that the native, JS and wasm compilations cover the generated calls too.
 */

enum class Mode { CACHED, LIVE }

interface Repo
class RealRepo : Repo

@Named("annotated")
class AnnotatedRepo : Repo

interface Store<T>

@Named("store")
class TextStore : Store<String>

@Named("provided")
fun provideAnnotatedRepo(): RealRepo = RealRepo()

val createQualifierModule = module {
    // Qualifier on the call: kept as written, and it wins over the annotation.
    single<Repo>(named(Mode.CACHED)) { create(::RealRepo) }
    single<Repo>(named(Mode.LIVE)) { create(::AnnotatedRepo) }
    factory<Repo>(named("text")) { create(::RealRepo) }

    // Qualifier from the annotation: registered under the declared type.
    single<Repo> { create(::AnnotatedRepo) }
    single<Repo> { create(::provideAnnotatedRepo) }
    single<Store<String>> { create(::TextStore) }
}
