package com.astramaps.app.data.packs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Where pack bytes come from.
 *
 * The manager only ever sees this seam, never OkHttp, so the instrumented
 * suite can drive the exact install/update/delete code paths from a local
 * directory — in airplane mode — and unit tests from a temp directory.
 */
interface PackFetcher {

    /** The artifact does not exist (HTTP 404). Updates treat this as the delta window having expired. */
    class NotFound(url: String) : IOException("not found: $url")

    /** Manifests, deltas and other small payloads, held in memory. */
    suspend fun fetchBytes(url: String): ByteArray

    /**
     * Streams a (large) artifact to [destination], which is always a `.part`
     * file the manager verifies and renames afterwards.
     */
    suspend fun fetchToFile(url: String, destination: File)
}

/**
 * Production fetcher over the shared OkHttp client.
 *
 * Pack downloads are much larger and much longer than map-style requests, so
 * this client drops the 60 s total call timeout the shared client carries and
 * keeps only per-read timeouts: a 119 MB cell over a slow connection is a
 * legitimate 20-minute transfer with <1 s gaps.
 */
class OkHttpPackFetcher(baseClient: OkHttpClient) : PackFetcher {

    private val client = baseClient.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override suspend fun fetchBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        val response = client.newCall(request(url)).execute()
        response.use {
            if (it.code == 404) throw PackFetcher.NotFound(url)
            if (!it.isSuccessful) throw IOException("fetch failed ($it.code): $url")
            requireNotNull(it.body) { "successful response without a body: $url" }.bytes()
        }
    }

    override suspend fun fetchToFile(url: String, destination: File) = withContext(Dispatchers.IO) {
        val response = client.newCall(request(url)).execute()
        response.use {
            if (it.code == 404) throw PackFetcher.NotFound(url)
            if (!it.isSuccessful) throw IOException("fetch failed ($it.code): $url")
            val source = requireNotNull(it.body) { "successful response without a body: $url" }
            destination.outputStream().use { out ->
                source.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private fun request(url: String) = Request.Builder().url(url).build()

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}

/**
 * Serves artifacts from a local directory, by relative URL.
 *
 * This is the seam the offline instrumented suite uses (a pushed fixture
 * directory stands in for GitHub Releases) and the `adb push` development
 * workflow; the manager's install/verify/rename path is identical either way.
 */
class FilePackFetcher(private val root: File) : PackFetcher {

    override suspend fun fetchBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        resolve(url).takeIf { it.isFile }
            ?: throw PackFetcher.NotFound(url)
        resolve(url).readBytes()
    }

    override suspend fun fetchToFile(url: String, destination: File): Unit = withContext(Dispatchers.IO) {
        val source = resolve(url)
        if (!source.isFile) throw PackFetcher.NotFound(url)
        source.copyTo(destination, overwrite = true)
    }

    private fun resolve(url: String): File {
        val relative =
            if (url.startsWith("http://") || url.startsWith("https://")) {
                url.substringAfter("://").substringAfter('/')
            } else {
                url
            }
        require(!relative.contains("..")) { "path traversal in artifact url: $url" }
        return File(root, relative)
    }
}
