import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

class Service
@Module class Leaf {
    @Singleton fun service() = Service()
}
@Module(includes = [Leaf::class]) class Left
@Module(includes = [Leaf::class]) class Right
@KoinApplication(modules = [Left::class, Right::class]) class App

class Owner {
    val application = koinApplication<App>()
}

fun box(): String {
    val first = Owner().application
    val second = koinApplication<App>()
    val value = first.koin.get<Service>()
    if (value !== first.koin.get<Service>()) return "FAIL singleton"
    first.close()
    if (value === second.koin.get<Service>()) return "FAIL shared state"
    second.close()
    return "OK"
}
