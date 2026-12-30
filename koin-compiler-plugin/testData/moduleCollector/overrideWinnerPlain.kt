// DISABLE_FLATTEN_MODULES
// Same graph as overrideWinner.kt, built without deduplication.
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

class Label(val from: String)
class Pair(val from: String)
class Tail(val from: String)

// Registration order without deduplication: Root, Left, Shared, Right, Deep, Shared.
@Module class Shared {
    @Singleton fun label() = Label("shared")
}
@Module(includes = [Shared::class]) class Deep {
    @Singleton fun label() = Label("deep")
    @Singleton fun tail() = Tail("deep")
}
@Module(includes = [Shared::class]) class Left {
    @Singleton fun label() = Label("left")
    @Singleton fun pair() = Pair("left")
}
@Module(includes = [Deep::class]) class Right {
    @Singleton fun label() = Label("right")
    @Singleton fun pair() = Pair("right")
}
@Module(includes = [Left::class, Right::class]) class Root {
    @Singleton fun tail() = Tail("root")
}
@KoinApplication(modules = [Root::class]) class App

fun box(): String {
    val koin = koinApplication<App>().koin
    val winners = listOf(koin.get<Label>().from, koin.get<Pair>().from, koin.get<Tail>().from)
    return if (winners == listOf("shared", "right", "deep")) "OK" else "FAIL $winners"
}
