import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
class Token(val owner: Shared)

@Module class Leaf
@Module(includes = [Leaf::class]) class Shared {
    init { created++ }
    @Singleton fun token() = Token(this)
}
@Module(includes = [Shared::class]) class Root
@KoinApplication(modules = [Shared::class, Root::class]) class App

fun box(): String {
    val first = koinApplication<App>()
    val second = koinApplication<App>()
    val shared = first.koin.get<Token>().owner === second.koin.get<Token>().owner
    first.close()
    second.close()
    return if (created == 2 && !shared) "OK" else "FAIL starts: $created"
}
