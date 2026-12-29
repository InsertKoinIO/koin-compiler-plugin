import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
class Token(val owner: Shared)
@Module class Leaf { init { created++ } }
@Module(includes = [Leaf::class]) object Shared {
    @Singleton fun token() = Token(this)
}
@Module(includes = [Shared::class]) class Root
@KoinApplication(modules = [Root::class, Shared::class]) class App

fun box(): String {
    val app = koinApplication<App>()
    val owner = app.koin.get<Token>().owner
    app.close()
    return if (owner === Shared && created == 1) "OK" else "FAIL object: $created"
}
