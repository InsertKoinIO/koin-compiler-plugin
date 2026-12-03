package repro.export.app

import org.koin.core.annotation.KoinApplication
import org.koin.dsl.module
import org.koin.mp.KoinPlatform.getKoin
import org.koin.plugin.module.dsl.startKoin
import repro.export.core.ExportLogger
import repro.export.dsla.DslAService
import repro.export.dsla.dslAModule
import repro.export.dslb.DslBService
import repro.export.dslb.dslBModule
import repro.export.feature.ExportFeatureModule
import repro.export.feature.FeatureService

class PrintLogger : ExportLogger

// @Configuration aggregation: this module relays ExportCoreModule's configuration_default and scan hints.
@KoinApplication(modules = [ExportFeatureModule::class])
class ExportApp

fun initKoin() {
    startKoin<ExportApp> {
        modules(dslAModule, dslBModule, module { single<ExportLogger> { PrintLogger() } })
    }
}

fun featureService(): FeatureService = getKoin().get()
fun dslA(): DslAService = getKoin().get()
fun dslB(): DslBService = getKoin().get()
