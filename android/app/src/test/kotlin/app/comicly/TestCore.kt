package app.comicly

import app.comicly.core.Core
import app.comicly.data.CoreGateway
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The real Rust core (host build, loaded through JNA from `jna.library.path`), in memory, with the
 * demo source installed. Unit tests run against it instead of a hand-written fake.
 */
fun testCore(io: CoroutineDispatcher = Dispatchers.Unconfined): CoreGateway = CoreGateway(Core.inMemory(), io, autoRefreshLists = false)

const val DEMO = "comicly.demo"
const val DEMO_JA = "comicly.demo-ja"
