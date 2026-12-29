// Issue #158: named(enum) on a rewritten definition became a type qualifier of the enum class,
// so lookups failed. The plugin now keeps the user's named(enum) call, so koin-core builds the key.

// FILE: test.kt
import org.koin.dsl.module
import org.koin.dsl.koinApplication
import org.koin.plugin.module.dsl.create
import org.koin.core.qualifier.named
import org.koin.core.qualifier.qualifier

enum class AppQualifier { FavoriteShelf, RecentShelf }

// toString overridden: the key is only known at runtime.
enum class Labeled {
    Main;
    override fun toString() = "main-label"
}

enum class EntryLabeled {
    Plain,
    Custom { override fun toString() = "custom-label" }
}

class FilterManager
class Repository
class Cache

private fun filterManager() = FilterManager()

fun box(): String {
    val runtimeEntry = AppQualifier.RecentShelf
    val m = module {
        single<FilterManager>(named(AppQualifier.FavoriteShelf)) { create(::filterManager) }
        single<FilterManager>(named(runtimeEntry)) { create(::filterManager) }
        single(named(AppQualifier.FavoriteShelf)) { create(::Repository) }
        single(named(Labeled.Main)) { create(::Repository) }
        single(named(EntryLabeled.Plain)) { create(::Repository) }
        single(named(EntryLabeled.Custom)) { create(::Repository) }
        single(qualifier(AppQualifier.FavoriteShelf)) { create(::Cache) }
        single(AppQualifier.RecentShelf.qualifier) { create(::Cache) }
    }
    val koin = koinApplication { modules(m) }.koin

    val favorite = koin.getOrNull<FilterManager>(named(AppQualifier.FavoriteShelf))
        ?: return "FAIL: no FilterManager for named(AppQualifier.FavoriteShelf)"
    val recent = koin.getOrNull<FilterManager>(named(AppQualifier.RecentShelf))
        ?: return "FAIL: no FilterManager for named(runtimeEntry)"
    if (favorite === recent) return "FAIL: two enum entries share one definition"

    val keys = listOf(
        named(AppQualifier.FavoriteShelf),
        named(Labeled.Main),
        named(EntryLabeled.Plain),
        named(EntryLabeled.Custom),
    )
    val repos = keys.map { koin.getOrNull<Repository>(it) ?: return "FAIL: no Repository for $it" }
    if (repos.toSet().size != keys.size) return "FAIL: Repository definitions collapsed"

    val favoriteCache = koin.getOrNull<Cache>(named(AppQualifier.FavoriteShelf))
        ?: return "FAIL: no Cache for qualifier(AppQualifier.FavoriteShelf)"
    val recentCache = koin.getOrNull<Cache>(named(AppQualifier.RecentShelf))
        ?: return "FAIL: no Cache for AppQualifier.RecentShelf.qualifier"
    if (favoriteCache === recentCache) return "FAIL: Cache definitions collapsed"

    return "OK"
}
