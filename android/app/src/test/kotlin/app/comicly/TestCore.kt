package app.comicly

import app.comicly.core.Core
import app.comicly.data.CoreGateway
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The real Rust core (host build, loaded through JNA from `jna.library.path`), in memory, with the
 * demo source installed. Unit tests run against it instead of a hand-written fake.
 */
fun testCore(io: CoroutineDispatcher = Dispatchers.Unconfined): CoreGateway {
    claimEventCallback()
    return CoreGateway(Core.inMemory(), io, autoRefreshLists = false)
}

/**
 * The native core holds one table for event callbacks per process, and the bindings set it once per
 * class loader. Robolectric tests sharing the JVM take it over, so set it again for this one.
 */
private fun claimEventCallback() {
    fun singleton(name: String): Pair<Class<*>, Any> {
        val type = Class.forName("app.comicly.core.$name")
        return type to type.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null)!!
    }
    val (_, lib) = singleton("UniffiLib")
    val (type, callbacks) = singleton("uniffiCallbackInterfaceEventListener")
    type.declaredMethods.first { it.name.startsWith("register") }.apply { isAccessible = true }.invoke(callbacks, lib)
}

const val DEMO = "comicly.demo"
const val DEMO_JA = "comicly.demo-ja"
