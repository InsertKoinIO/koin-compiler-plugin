package repro.export.dsla

import org.koin.core.annotation.Single
import repro.export.core.IosClient

// #146: a provider of one type in two libraries, in iosMain.
@Single
fun iosClientA(): IosClient = IosClient()
