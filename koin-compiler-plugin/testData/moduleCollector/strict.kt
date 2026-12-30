import org.koin.core.annotation.*
import org.koin.core.error.DefinitionOverrideException
import org.koin.plugin.module.dsl.withConfiguration

class Service
@Module class Leaf {
    @Singleton fun service() = Service()
}
@Module(includes = [Leaf::class]) class Left
@Module(includes = [Leaf::class]) class Right
@KoinApplication(modules = [Left::class, Right::class]) class App

fun box(): String {
    val app = org.koin.dsl.koinApplication { allowOverride(false) }
    return try {
        app.withConfiguration<App>()
        "FAIL missing override error"
    } catch (expected: DefinitionOverrideException) {
        "OK"
    } finally {
        app.close()
    }
}
