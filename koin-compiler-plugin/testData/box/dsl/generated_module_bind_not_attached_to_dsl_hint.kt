// FILE: a_network.kt
// A DSL definition and an @Module class in the same compilation unit must stay independent:
// the @Module's generated `.bind(...)` must not be attached onto the preceding DSL hint.
// Note: `box()` loads both modules at runtime and returns "OK" with or without the fix;
// the regression check here is the `dsl_single` signature in `.fir.ir.txt` (no `binding0`).
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient {
    val label: String = "http"
}

val networkModule = module {
    single<HttpClient>()
}

interface PaymentGateway {
    val provider: String
}

@Singleton
class StripeGateway : PaymentGateway {
    override val provider: String = "stripe"
}

@Module
@ComponentScan
class PaymentsModule

fun box(): String {
    val koin = koinApplication {
        modules(networkModule, PaymentsModule().module())
    }.koin
    val http = koin.get<HttpClient>()
    val gateway = koin.get<PaymentGateway>()
    return if (http.label == "http" && gateway.provider == "stripe") "OK" else "FAIL"
}
