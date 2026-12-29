// A definition call that has its own qualifier is registered as the user wrote it: under the
// declared type, not the create() target's type, and with its createdAtStart flag.
// Before the fix, single<Repo>(named("s")) { create(::RealRepo) } was registered as RealRepo.

// FILE: test.kt
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

interface Repo
class RealRepo : Repo
fun provideRepo(): RealRepo = RealRepo()

class Prod
class Session

var eagerCount = 0
class Eager { init { eagerCount++ } }

fun box(): String {
    val m = module {
        single<Repo>(named("single")) { create(::RealRepo) }
        single<Repo>(named("function")) { create(::provideRepo) }
        single<Repo>(named<Prod>()) { create(::RealRepo) }
        factory<Repo>(named("factory")) { create(::RealRepo) }
        scope<Session> {
            scoped<Repo>(named("scoped")) { create(::RealRepo) }
        }
        single(named("eager"), createdAtStart = true) { create(::Eager) }
    }
    val app = koinApplication { modules(m) }
    val koin = app.koin

    val rootKeys: List<Qualifier> = listOf(named("single"), named("function"), named<Prod>(), named("factory"))
    for (key in rootKeys) {
        if (koin.getOrNull<Repo>(key) == null) return "FAIL: no Repo for $key"
        if (koin.getOrNull<RealRepo>(key) != null) return "FAIL: registered as RealRepo for $key"
    }
    if (koin.get<Repo>(named("single")) !== koin.get<Repo>(named("single"))) return "FAIL: single is not shared"
    if (koin.get<Repo>(named("factory")) === koin.get<Repo>(named("factory"))) return "FAIL: factory is shared"

    val scope = koin.createScope<Session>("session")
    if (scope.getOrNull<Repo>(named("scoped")) == null) return "FAIL: no scoped Repo"

    app.createEagerInstances()
    return if (eagerCount == 1) "OK" else "FAIL: createdAtStart lost, created $eagerCount"
}
