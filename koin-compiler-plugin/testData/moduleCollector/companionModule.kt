import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

class Token(val owner: Host.Companion)
@Module class Host {
    companion object
    @Singleton fun token() = Token(Companion)
}
@Module(includes = [Host::class]) class Shared {
    companion object { var created = 0 }
    init { created++ }
}
@Module(includes = [Shared::class]) class Root
@KoinApplication(modules = [Root::class, Shared::class]) class App

fun box(): String {
    val app = koinApplication<App>()
    val owner = app.koin.get<Token>().owner
    app.close()
    return if (owner === Host.Companion && Shared.created == 1) "OK" else "FAIL companion"
}
