// DSL modules that load a dependency's @Module through `X().module()`, in the library and in the app.
// The golden pins the hint format: `annotated_` marks an annotation module among the includes.
// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

interface PaymentGateway

@Singleton
class StripeGateway : PaymentGateway

@Module
@ComponentScan("lib")
class PaymentsModule

// MODULE: network(lib)
// FILE: network/Network.kt
package network

import lib.PaymentsModule
import lib.module
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    includes(PaymentsModule().module())
    single<HttpClient>()
}

// MODULE: main(lib, network)
// FILE: main.kt
import lib.PaymentGateway
import lib.PaymentsModule
import lib.StripeGateway
import lib.module
import network.HttpClient
import network.networkModule
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway, val http: HttpClient)

val fromLibrary = module {
    includes(networkModule)
    single<CheckoutService>()
}

val fromApp = module {
    includes(PaymentsModule().module())
    single<HttpClient>()
    single<CheckoutService>()
}

fun box(): String {
    val library = koinApplication { modules(fromLibrary) }.koin.get<CheckoutService>()
    val app = koinApplication { modules(fromApp) }.koin.get<CheckoutService>()
    return if (library.gateway is StripeGateway && app.gateway is StripeGateway) "OK" else "FAIL"
}
