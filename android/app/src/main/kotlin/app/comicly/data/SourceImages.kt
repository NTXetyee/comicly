package app.comicly.data

import android.content.Context
import app.comicly.BuildConfig
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Gives a cover's request the address and headers its source wants. Here, on the image loader's network
 * threads, and not where the cover is drawn: the core answers only once the source is done with whatever it
 * is loading, which would hold up the whole screen. Covers in memory or on disk don't ask at all.
 */
class SourceImages(private val sign: (sourceId: String, url: String) -> app.comicly.core.ImageRequest) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        val sourceId = asked.header(SOURCE) ?: return chain.proceed(asked)
        val plain = asked.newBuilder().removeHeader(SOURCE).build()
        val signed = runCatching { sign(sourceId, asked.url.toString()) }.getOrNull() ?: return chain.proceed(plain)
        val request = plain.newBuilder().apply {
            signed.url.toHttpUrlOrNull()?.let(::url)
            signed.headers.forEach { (name, value) -> runCatching { header(name, value) } }
        }.build()
        val response = chain.proceed(request)
        val agent = signed.headers.keys.firstOrNull { it.equals("User-Agent", ignoreCase = true) }
        if (response.code !in REFUSED || agent == null || HttpPageFetcher.isChallenge(response)) return response
        // Some image hosts turn away a browser's user agent that a source sets: once more as Comicly (as pages do).
        response.close()
        return chain.proceed(asComicly(request))
    }

    private fun asComicly(request: Request) =
        request.newBuilder().header("User-Agent", "Comicly/${BuildConfig.VERSION_NAME} (Android)").build()

    companion object {
        /** Which source a cover belongs to. Never leaves the app. */
        const val SOURCE = "X-Comicly-Source"
        private val REFUSED = setOf(401, 403, 406)

        fun loader(context: Context, core: CoreGateway?): ImageLoader {
            val client = lazy { OkHttpClient.Builder().apply { core?.let { addInterceptor(SourceImages(it::imageRequest)) } }.build() }
            return ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { client.value })) }
                .build()
        }
    }
}
