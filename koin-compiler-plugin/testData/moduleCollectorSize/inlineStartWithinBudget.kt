import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
@Module class Leaf { init { created++ } }
@Module(includes = [Leaf::class]) class Agg

// Within the inline budget, an inline function still keeps the standard list: callers in other modules
// would otherwise call collector members that a library recompiled without P1 no longer has.
@KoinApplication(modules = [Agg::class, Leaf::class])
object App

inline fun boot() = koinApplication<App>()

fun box(): String {
    boot().close()
    if (created != 2) return "FAIL Leaf constructed $created times, the standard list constructs it twice"
    val facade = App::class.java.classLoader.getResourceAsStream("InlineStartWithinBudgetKt.class")
        ?: return "FAIL facade bytes unavailable"
    // Built at runtime so that this check leaves no such constant in the facade.
    val collectorPrefix = listOf("__koin", "Collect").joinToString("")
    if (collectorPrefix in String(facade.readBytes(), Charsets.ISO_8859_1)) return "FAIL inline function calls a collector"
    return "OK"
}
