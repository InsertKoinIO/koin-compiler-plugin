import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
@Module class Root { init { created++ } }

// Past the inline budget in a public inline function: no local helper, so no synthetic accessor for callers.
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

inline fun boot() = koinApplication<App>()

fun box(): String {
    boot().close()
    val helpers = Class.forName("InlineStartKt").declaredMethods.map { it.name }.filter { "__koinCollectRoots" in it }
    if (helpers.isNotEmpty()) return "FAIL helpers: $helpers"
    return if (created == 65) "OK" else "FAIL starts: $created"
}
