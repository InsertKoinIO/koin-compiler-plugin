// When the qualifier comes from an annotation on the create() target, the plugin writes it on the
// definition, and still registers the type the user declared.
// Before the fix, single<Repo> { create(::RealRepo) } was registered as RealRepo.

// FILE: test.kt
import org.koin.core.annotation.Named
import org.koin.core.annotation.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

interface Repo

@Named("constructor")
class NamedRepo : Repo

class Prod

@Qualifier(Prod::class)
class TypedRepo : Repo

class PlainRepo : Repo

@Named("function")
fun provideRepo(): PlainRepo = PlainRepo()

interface Store<T>

@Named("generic")
class TextStore : Store<String>

class Session

// No declared type: the create() target's own type is still what gets registered.
@Named("undeclared")
class Undeclared

fun box(): String {
    val m = module {
        single<Repo> { create(::NamedRepo) }
        single<Repo> { create(::TypedRepo) }
        factory<Repo> { create(::provideRepo) }
        scope<Session> {
            scoped<Repo> { create(::NamedRepo) }
        }
        single<Store<String>> { create(::TextStore) }
        single { create(::Undeclared) }
    }
    val koin = koinApplication { modules(m) }.koin

    if (koin.getOrNull<Repo>(named("constructor")) !is NamedRepo) return "FAIL: no Repo for @Named class"
    if (koin.getOrNull<Repo>(named<Prod>()) !is TypedRepo) return "FAIL: no Repo for @Qualifier class"
    if (koin.getOrNull<Repo>(named("function")) !is PlainRepo) return "FAIL: no Repo for @Named function"
    if (koin.getOrNull<Store<String>>(named("generic")) !is TextStore) return "FAIL: no generic Store"
    if (koin.getOrNull<NamedRepo>(named("constructor")) != null) return "FAIL: registered as NamedRepo"

    val scope = koin.createScope<Session>("session")
    if (scope.getOrNull<Repo>(named("constructor")) !is NamedRepo) return "FAIL: no scoped Repo"
    if (koin.getOrNull<Undeclared>(named("undeclared")) == null) return "FAIL: no Undeclared"
    return "OK"
}
