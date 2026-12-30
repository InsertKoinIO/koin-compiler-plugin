// MODULE: base
// FILE: base.kt
package base
import org.koin.core.annotation.Module

@Module open class Parent

// MODULE: main(base)
// FILE: main.kt
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication

class ChildService
@Module class Child : base.Parent() {
    @Singleton fun service() = ChildService()
}
@Module(includes = [Child::class]) class Root
@KoinApplication(modules = [Root::class]) class App

fun box(): String {
    val app = koinApplication<App>()
    val child = app.koin.getOrNull<ChildService>()
    app.close()
    return if (child != null) "OK" else "FAIL missing child"
}
