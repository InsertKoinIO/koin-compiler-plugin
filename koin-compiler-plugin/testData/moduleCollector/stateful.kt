import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

var created = 0
class Token(val id: Int)

@Module class Stateful {
    private val id = ++created
    @Singleton fun token() = Token(id)
}
@Module(includes = [Stateful::class]) class Left
@Module(includes = [Stateful::class]) class Right
@KoinApplication(modules = [Left::class, Right::class]) class App

fun box(): String {
    val app = koinApplication<App>()
    val value = app.koin.get<Token>()
    app.close()
    return if (created == 1 && value.id == 1) "OK" else "FAIL state"
}
