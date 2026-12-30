import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
@Module class Root { init { created++ } }

// Cross the inline budget with one repeated root. A list fallback would construct 65.
@KoinApplication(modules = [
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class, Root::class,
    Root::class,
])
object App

fun box(): String {
    repeat(2) { koinApplication<App>().close() }
    return if (created == 2) "OK" else "FAIL starts: $created"
}
