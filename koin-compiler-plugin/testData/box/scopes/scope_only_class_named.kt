// FILE: test.kt
// `@Scope(name = "session")` with no definition annotation declares a scoped definition in the
// string-named scope, as `@Scope(name = ...)` + `@Scoped` does.
import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Scope
import org.koin.core.qualifier.named

@Module
@ComponentScan
class TestModule

interface UserRepository

@Scope(name = "session")
class UserRepositoryImpl : UserRepository

@Scope(name = "session")
class SessionData(val repository: UserRepository)

fun box(): String {
    val koin = koinApplication { modules(TestModule().module()) }.koin
    val session1 = koin.createScope("s1", named("session"))
    val session2 = koin.createScope("s2", named("session"))

    val data = session1.get<SessionData>()
    if (data !== session1.get<SessionData>()) return "FAIL: not one instance per scope"
    if (data === session2.get<SessionData>()) return "FAIL: shared across scopes"
    if (data.repository !== session1.get<UserRepository>()) return "FAIL: interface not bound in the scope"
    if (koin.getOrNull<SessionData>() != null) return "FAIL: visible from the root scope"
    return "OK"
}
