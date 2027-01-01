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
    val core = Core.inMemory()
    claimCoreCallbacks()
    return CoreGateway(core, io, autoRefreshLists = false)
}

/**
 * Plain and Robolectric tests load the bindings in different class loaders but share one native
 * library, where the loader that registered its callbacks last gets every event. Registering
 * again keeps events arriving whatever ran before.
 */
fun claimCoreCallbacks() {
    val lib = Class.forName("app.comicly.core.UniffiLib").getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null)
    listOf("EventListener", "ExportProgress", "PageUpscaler", "PdfReader", "SearchListener").forEach { name ->
        val callbacks = Class.forName("app.comicly.core.uniffiCallbackInterface$name")
        val register = callbacks.declaredMethods.first { it.name.startsWith("register") }.apply { isAccessible = true }
        register.invoke(callbacks.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null), lib)
    }
}

const val DEMO = "comicly.demo"
const val DEMO_JA = "comicly.demo-ja"
