package repro.export.feature

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import repro.export.core.CoreService
import repro.export.core.ExportCoreModule

// #146 relayer: includes a module of another Gradle module, so it re-publishes that module's hints.
@Single
class FeatureService(val core: CoreService)

@Module(includes = [ExportCoreModule::class])
@ComponentScan("repro.export.feature")
class ExportFeatureModule
