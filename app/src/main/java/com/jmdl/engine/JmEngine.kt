package com.jmdl.engine

import com.jmdl.util.AppLogger
import io.github.jukomu.jmcomic.api.download.DownloadResult
import io.github.jukomu.jmcomic.api.enums.ClientType
import io.github.jukomu.jmcomic.api.model.JmAlbumMeta
import io.github.jukomu.jmcomic.api.model.JmPhoto
import io.github.jukomu.jmcomic.api.model.JmSearchPage
import io.github.jukomu.jmcomic.api.model.SearchQuery
import io.github.jukomu.jmcomic.core.JmComic
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.client.impl.JmHtmlClient
import io.github.jukomu.jmcomic.core.config.JmConfiguration
import java.io.File

object JmEngine {

    private const val TRANSIENT_ATTEMPTS = 5
    // Cloudflare 421 is usually a bad CDN edge. Back off longer so the library's
    // domain manager has time to rotate to a healthy host.
    private val TRANSIENT_BACKOFF_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 10_000L)

    @Volatile
    private var clientRef: JmApiClient? = null

    @Volatile
    private var htmlClientRef: JmHtmlClient? = null

    private fun client(): JmApiClient =
        clientRef ?: synchronized(this) {
            clientRef ?: JmComic.newApiClient(
                JmConfiguration.Builder()
                    .clientType(ClientType.API)
                    .retryTimes(5)
                    .build()
            ).also { clientRef = it }
        }

    /**
     * Some chapters are missing images in the API response while the HTML
     * reader still has them. Keep a lazily-created HTML client as a fallback.
     */
    private fun htmlClient(): JmHtmlClient =
        htmlClientRef ?: synchronized(this) {
            htmlClientRef ?: JmComic.newHtmlClient(
                JmConfiguration.Builder()
                    .clientType(ClientType.HTML)
                    .retryTimes(3)
                    .domainProbeTimeoutMs(5_000)
                    .build()
            ).also { htmlClientRef = it }
        }

    /**
     * Drop both cached clients so the next call re-runs domain probing. This is
     * the only way to escape a run of 421s pinned to a bad CDN edge after the
     * domain manager has already exhausted its rotation.
     */
    private fun resetClients(reason: String) {
        synchronized(this) {
            AppLogger.w("Resetting JM clients: $reason")
            runCatching { clientRef?.close() }
            runCatching { htmlClientRef?.close() }
            clientRef = null
            htmlClientRef = null
        }
    }

    private fun Throwable.isTransientNetworkError(): Boolean {
        val messages = generateSequence(this) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        return listOf(
            "421", "misdirected request", "429", "500", "502", "503", "504",
            "timeout", "timed out", "ssl", "connection reset", "failed to connect",
            "unexpected end of stream", "connection closed",
        ).any { messages.contains(it, ignoreCase = true) }
    }

    /**
     * Cloudflare occasionally returns 421/5xx or drops a connection. Retry a
     * small number of times with a short backoff; image downloads are resumed
     * by the library, so already completed files are skipped.
     */
    private fun <T> retryTransient(
        label: String,
        isRetryableResult: (T) -> Boolean = { false },
        block: () -> T,
    ): T {
        var lastError: Exception? = null
        var transientCount = 0
        for (attempt in 1..TRANSIENT_ATTEMPTS) {
            AppLogger.i("$label attempt $attempt/$TRANSIENT_ATTEMPTS")
            try {
                val result = block()
                if (attempt < TRANSIENT_ATTEMPTS && isRetryableResult(result)) {
                    transientCount++
                    val delayMs = TRANSIENT_BACKOFF_MS[attempt - 1]
                    AppLogger.w("$label transient result (failed images), retry ${attempt + 1}/$TRANSIENT_ATTEMPTS in ${delayMs}ms")
                    Thread.sleep(delayMs)
                    continue
                }
                if (attempt > 1) AppLogger.i("$label succeeded on attempt $attempt")
                return result
            } catch (e: Exception) {
                lastError = e
                val transient = e.isTransientNetworkError()
                var rootCause: Throwable = e
                while (rootCause.cause != null && rootCause.cause !== rootCause) {
                    rootCause = rootCause.cause!!
                }
                AppLogger.e(
                    "$label attempt $attempt failed: transient=$transient " +
                        "type=${e.javaClass.simpleName} root=${rootCause.javaClass.simpleName} " +
                        "message=${rootCause.message?.take(200)}"
                )
                if (!transient) throw e
                transientCount++
                if (attempt == TRANSIENT_ATTEMPTS) break
                // The library rotates domains internally. Rebuilding the client
                // too early throws away useful failure counts, so do it only
                // after several consecutive transient failures.
                if (attempt == 3) resetClients("$label repeated transient errors")
                val delayMs = TRANSIENT_BACKOFF_MS[attempt - 1]
                AppLogger.w("$label transient error, retry ${attempt + 1}/$TRANSIENT_ATTEMPTS in ${delayMs}ms")
                Thread.sleep(delayMs)
            }
        }
        val e = lastError ?: IllegalStateException("$label failed")
        if (e.isTransientNetworkError()) {
            resetClients("$label transient errors exhausted (${transientCount} failures)")
        }
        AppLogger.e("$label exhausted $TRANSIENT_ATTEMPTS attempts, throwing ${e.javaClass.simpleName}: ${e.message?.take(200)}")
        throw e
    }

    private val coverHosts = listOf(
        "cdn-msp2.comic18j-fufi.com",
        "cdn-msp.comic18j-fufi.com",
        "cdn-msp3.jmapiproxy2.cc",
        "cdn-msp2.jmapiproxy2.cc",
        "cdn-msp.jmapinodeudzn.net",
        "www.cdnutc.cc",
        "www.cdngwc.net",
    )

    /**
     * Search results often have an empty image field, and the API cover host
     * can be unreachable on some mobile networks. Return several mirrors so
     * the UI can retry the next one when Coil reports an error.
     */
    fun getAlbumCoverCandidates(jmId: String, size: String = "_3x4"): List<String> {
        val urls = mutableListOf<String>()
        runCatching { client().getAlbumCoverUrl(jmId, size) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { urls.add(it) }
        coverHosts.forEach { host ->
            urls.add("https://$host/media/albums/$jmId$size.jpg")
        }
        return urls.distinct()
    }

    private fun getPhotoWithFallback(photoId: String): JmPhoto {
        val apiPhoto = try {
            retryTransient("getPhoto API $photoId") { client().getPhoto(photoId) }
        } catch (e: Exception) {
            AppLogger.w("API photo request failed, trying HTML fallback: photoId=$photoId", e)
            null
        }
        if (apiPhoto != null && apiPhoto.images.isNotEmpty()) return apiPhoto

        AppLogger.w("API photo has no images, trying HTML fallback: photoId=$photoId")
        val htmlPhoto = retryTransient("getPhoto HTML $photoId") { htmlClient().getPhoto(photoId) }
        if (htmlPhoto.images.isEmpty()) {
            throw IllegalStateException("章节图片列表为空（API/HTML 均无图片）")
        }
        AppLogger.i("HTML fallback got ${htmlPhoto.images.size} images for photoId=$photoId")
        return htmlPhoto
    }

    data class Outcome(val total: Int, val success: Int, val failed: Int)

    data class ChapterInfo(val id: String, val title: String, val sortOrder: Int)

    data class AlbumInfo(
        val title: String,
        val authors: List<String>,
        val chapters: List<ChapterInfo> = emptyList(),
    )

    data class AlbumSummary(val pageCount: Int, val chapterCount: Int)

    fun getAlbumInfo(jmId: String): AlbumInfo {
        return try {
            val album = retryTransient("getAlbum $jmId") { client().getAlbum(jmId) }
            val title = album.title
            val safeTitle = if (title.isNullOrBlank()) {
                AppLogger.w("Album title is blank for jmId=$jmId")
                "JM$jmId"
            } else {
                title
            }
            val authors = album.authors.orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val chapters = album.photoMetas
                .map { meta ->
                    val chapterTitle = meta.title?.trim().orEmpty()
                        .ifEmpty { "第${meta.sortOrder}章" }
                    ChapterInfo(meta.id, chapterTitle, meta.sortOrder)
                }
                .sortedBy { it.sortOrder }
            AppLogger.i("Album info jmId=$jmId title=$safeTitle authors=$authors chapters=${chapters.size}")
            AlbumInfo(safeTitle, authors, chapters)
        } catch (e: Exception) {
            AppLogger.e("Failed to get album info for jmId=$jmId", e)
            throw e
        }
    }

    fun getTitle(jmId: String): String = getAlbumInfo(jmId).title

    fun download(jmId: String, workDir: File, onProgress: (done: Int, total: Int) -> Unit): Outcome {
        return try {
            val c = client()
            val album = retryTransient("getAlbum $jmId") { c.getAlbum(jmId) }
            if (album.images.isEmpty() && album.photoMetas.isEmpty()) {
                throw IllegalStateException("本子图片列表为空，可能 JM 接口已变更")
            }
            // The API no longer fills album.images for single-chapter albums,
            // so the chapter endpoint is the only reliable source of image URLs.
            if (album.photoMetas.size == 1) {
                val photoId = album.photoMetas.first().id
                AppLogger.i("Album has a single chapter, downloading photoId=$photoId jmId=$jmId")
                return downloadPhoto(photoId, workDir, onProgress)
            }
            if (!workDir.exists()) {
                workDir.mkdirs()
                AppLogger.i("Created work directory: ${workDir.path}")
            }

            var stableTotal = 0
            val result = retryTransient<DownloadResult>(
                label = "downloadAlbum $jmId",
                isRetryableResult = { r ->
                    r.failedTasks.values.any { it.isTransientNetworkError() }
                },
            ) {
                c.download(album)
                    .withPath(workDir.toPath())
                    .withProgress { p ->
                        val reportedTotal = p.totalImages()
                        val reportedDone = p.completedImages()

                        if (reportedTotal > 0) {
                            stableTotal = if (stableTotal == 0 || reportedTotal < stableTotal) {
                                reportedTotal
                            } else {
                                stableTotal
                            }
                        }

                        val (safeDone, safeTotal) = calculateSafeProgress(reportedDone, reportedTotal, stableTotal)
                        onProgress(safeDone, safeTotal)
                    }
                    .execute()
            }

            val success = result.successfulFiles.size
            val failed = result.failedTasks.size
            val total = stableTotal.coerceAtLeast(success + failed)
            
            AppLogger.i("Download completed jmId=$jmId success=$success failed=$failed total=$total")
            Outcome(total = total, success = success, failed = failed)
            
        } catch (e: Exception) {
            AppLogger.e("Download failed jmId=$jmId", e)
            throw e
        }
    }

    fun downloadPhoto(
        photoId: String,
        workDir: File,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Outcome {
        return try {
            val c = client()
            val photo = getPhotoWithFallback(photoId)
            if (photo.images.isEmpty()) {
                throw IllegalStateException("章节图片列表为空（API/HTML 均无图片）")
            }
            AppLogger.i("downloadPhoto $photoId: ${photo.images.size} images, first=${photo.images.firstOrNull()?.toString()?.take(120)}")
            if (!workDir.exists()) {
                workDir.mkdirs()
                AppLogger.i("Created chapter work directory: ${workDir.path}")
            }

            var stableTotal = 0
            val result = retryTransient<DownloadResult>(
                label = "downloadPhoto $photoId",
                isRetryableResult = { r ->
                    r.failedTasks.values.any { it.isTransientNetworkError() }
                },
            ) {
                c.download(photo)
                    .withPath(workDir.toPath())
                    .withProgress { p ->
                        val reportedTotal = p.totalImages()
                        val reportedDone = p.completedImages()
                        if (reportedTotal > 0) {
                            stableTotal = if (stableTotal == 0 || reportedTotal < stableTotal) {
                                reportedTotal
                            } else {
                                stableTotal
                            }
                        }
                        val (safeDone, safeTotal) = calculateSafeProgress(reportedDone, reportedTotal, stableTotal)
                        onProgress(safeDone, safeTotal)
                    }
                    .execute()
            }

            val success = result.successfulFiles.size
            val failed = result.failedTasks.size
            val total = stableTotal.coerceAtLeast(success + failed)
            AppLogger.i("Chapter download completed photoId=$photoId success=$success failed=$failed total=$total")
            Outcome(total = total, success = success, failed = failed)
        } catch (e: Exception) {
            AppLogger.e("Chapter download failed photoId=$photoId", e)
            throw e
        }
    }

    fun calculateSafeProgress(done: Int, total: Int, lastReportedTotal: Int): Pair<Int, Int> {
        val stableTotal = if (total > 0) total else lastReportedTotal
        val safeDone = done.coerceAtMost(stableTotal.coerceAtLeast(done))
        val safeTotal = stableTotal.coerceAtLeast(safeDone)
        
        if (total > 0 && lastReportedTotal > 0 && total != lastReportedTotal) {
            AppLogger.w("Total pages changed: $lastReportedTotal -> $total")
        }
        
        return safeDone to safeTotal
    }

    fun calculateSafeProgress(done: Int, total: Int, lastDone: Int, lastTotal: Int): Pair<Int, Int> {
        val stableTotal = if (total > 0) total else lastTotal
        val safeDone = done.coerceAtMost(stableTotal.coerceAtLeast(done))
        val safeTotal = stableTotal.coerceAtLeast(safeDone)
        
        if (total > 0 && lastTotal > 0 && total != lastTotal) {
            AppLogger.w("Total pages changed: $lastTotal -> $total")
        }
        
        return safeDone to safeTotal
    }

    fun searchByAlbum(jmId: String): io.github.jukomu.jmcomic.api.model.JmAlbum {
        return client().getAlbum(jmId)
    }

    /**
     * Builds a cover thumbnail URL without relying on the (often empty) album/image fields.
     * The library's own cover convention is: {imageDomain}/media/albums/{albumId}{size}.jpg,
     * where size is "" for the detail page and "_3x4" for search thumbnails.
     */
    fun getAlbumCoverUrl(jmId: String, size: String = "_3x4"): String =
        client().getAlbumCoverUrl(jmId, size)

    /**
     * Resolves the total page count even when the detail endpoint returns 0.
     * Single-chapter albums are handled via getPhoto; multi-chapter albums via getComicRead.
     */
    fun getPageCount(jmId: String): Int {
        val album = runCatching { client().getAlbum(jmId) }.getOrNull() ?: return 0
        if (album.pageCount > 0) return album.pageCount
        if (album.images.isNotEmpty()) return album.images.size

        val photoMetas = album.photoMetas
        if (photoMetas.size == 1) {
            return runCatching { getPhotoWithFallback(photoMetas.first().id).images.size }.getOrDefault(0)
        }
        if (photoMetas.isNotEmpty()) {
            return runCatching { client().getComicRead(jmId).pageCount }.getOrDefault(0)
        }
        return 0
    }

    /**
     * Lightweight metadata for search rows. Multi-chapter albums report their chapter count;
     * total page count is only resolved for single-chapter albums to avoid fetching every chapter.
     */
    fun getAlbumSummary(jmId: String): AlbumSummary {
        val album = runCatching { client().getAlbum(jmId) }.getOrNull()
            ?: return AlbumSummary(0, 0)
        val chapterCount = when {
            album.photoMetas.isNotEmpty() -> album.photoMetas.size
            album.pageCount > 0 || album.images.isNotEmpty() -> 1
            else -> 0
        }
        val pageCount = when {
            album.pageCount > 0 -> album.pageCount
            album.images.isNotEmpty() -> album.images.size
            chapterCount == 1 -> runCatching {
                getPhotoWithFallback(album.photoMetas.first().id).images.size
            }.getOrDefault(0)
            else -> 0
        }
        return AlbumSummary(pageCount, chapterCount)
    }

    fun searchByKeyword(keyword: String, page: Int = 1): JmSearchPage {
        val query = SearchQuery.Builder()
            .text(keyword)
            .page(page)
            .build()
        return client().search(query)
    }
}