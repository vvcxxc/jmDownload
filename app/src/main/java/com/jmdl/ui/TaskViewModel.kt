package com.jmdl.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.graphics.Color
import com.jmdl.core.JmIdParser
import com.jmdl.core.PageOrdering
import com.jmdl.data.SettingsStore
import com.jmdl.data.Task
import com.jmdl.data.TaskRepository
import com.jmdl.data.TaskStatus
import com.jmdl.download.DownloadService
import com.jmdl.download.Storage
import com.jmdl.engine.JmEngine
import com.jmdl.util.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

data class PendingChapterAlbum(
    val albumId: String,
    val title: String,
    val authors: List<String>,
    val chapters: List<JmEngine.ChapterInfo>,
)

class TaskViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = TaskRepository.get(app)
    private val settings = SettingsStore(app)

    val tasks: StateFlow<List<Task>> = repo.tasks

    private val _saveUri = MutableStateFlow(settings.saveTreeUri)
    val saveUri: StateFlow<String?> = _saveUri.asStateFlow()

    data class Background(val color: Int?, val imageUri: String?)

    private val _background = MutableStateFlow(Background(settings.bgColor, settings.bgImageUri))
    val background: StateFlow<Background> = _background.asStateFlow()

    private val _bgImageScale = MutableStateFlow(settings.bgImageScale)
    val bgImageScale: StateFlow<String> = _bgImageScale.asStateFlow()

    private val _themeColor = MutableStateFlow(Color(settings.themeColor))
    val themeColor: StateFlow<Color> = _themeColor.asStateFlow()

    private val _maxConcurrent = MutableStateFlow(settings.maxConcurrent)
    val maxConcurrent: StateFlow<Int> = _maxConcurrent.asStateFlow()

    private val _lastViewedTaskId = MutableStateFlow<String?>(null)
    val lastViewedTaskId: StateFlow<String?> = _lastViewedTaskId.asStateFlow()

    data class ImportResult(val success: Int, val failed: Int, val skipped: Int)
    private val _importResult = MutableStateFlow<ImportResult?>(null)
    val importResult: StateFlow<ImportResult?> = _importResult.asStateFlow()

    private val authorLookupAttempted = mutableSetOf<String>()
    private val authorLookupLock = Any()
    private val authorLookupSemaphore = Semaphore(1)
    private val addMutex = Mutex()

    private val _pendingChapterSelection = MutableStateFlow<List<PendingChapterAlbum>?>(null)
    val pendingChapterSelection: StateFlow<List<PendingChapterAlbum>?> = _pendingChapterSelection.asStateFlow()
    private var chapterSelectionDeferred: CompletableDeferred<Map<String, Set<String>>?>? = null

    fun confirmChapterSelection(selected: Map<String, Set<String>>) {
        chapterSelectionDeferred?.complete(selected)
    }

    fun cancelChapterSelection() {
        chapterSelectionDeferred?.complete(null)
    }

    fun clearImportResult() {
        _importResult.value = null
    }

    /** Backfills authors for tasks saved before author metadata was persisted. */
    fun ensureAuthors(taskId: String) {
        val task = repo.byId(taskId) ?: return
        if (task.status != TaskStatus.DONE || task.authors.isNotEmpty()) return
        if (!task.jmId.all { it.isDigit() }) return
        val shouldFetch = synchronized(authorLookupLock) {
            authorLookupAttempted.add(task.id)
        }
        if (!shouldFetch) return

        viewModelScope.launch(Dispatchers.IO) {
            authorLookupSemaphore.withPermit {
                runCatching { JmEngine.getAlbumInfo(task.jmId) }
                    .onSuccess { info ->
                        if (info.authors.isNotEmpty()) {
                            repo.update(task.id) {
                                if (it.authors.isEmpty()) it.copy(authors = info.authors) else it
                            }
                        }
                    }
                    .onFailure {
                        AppLogger.w("Author backfill failed jmId=${task.jmId}: ${it.message}")
                    }
            }
        }
    }

    init {
        if (repo.hasPending()) DownloadService.start(app)
    }

    fun setLastViewedTaskId(taskId: String?) {
        _lastViewedTaskId.value = taskId
    }

    fun setSaveUri(uri: Uri) {
        val s = uri.toString()
        settings.saveTreeUri = s
        _saveUri.value = s
        AppLogger.i("settings saveUri changed -> $s")
    }

    fun clearSaveUri() {
        settings.saveTreeUri = null
        _saveUri.value = null
        AppLogger.i("settings saveUri reset to default")
    }

    fun setBgColor(argb: Int) {
        settings.bgColor = argb
        settings.bgImageUri = null
        _background.value = Background(argb, null)
        AppLogger.i("settings background color changed")
    }

    fun setBgImage(uri: Uri) {
        val s = uri.toString()
        settings.bgImageUri = s
        settings.bgColor = null
        _background.value = Background(null, s)
        AppLogger.i("settings background image changed -> $s")
    }

    fun clearBg() {
        settings.bgColor = null
        settings.bgImageUri = null
        _background.value = Background(null, null)
        AppLogger.i("settings background reset")
    }

    fun setBgImageScale(value: String) {
        settings.bgImageScale = value
        _bgImageScale.value = settings.bgImageScale
        AppLogger.i("settings bg image scale changed -> ${settings.bgImageScale}")
    }

    fun setThemeColor(argb: Int) {
        settings.themeColor = argb
        _themeColor.value = Color(argb)
        AppLogger.i("settings theme color changed")
    }

    fun setMaxConcurrent(count: Int) {
        settings.maxConcurrent = count
        _maxConcurrent.value = count
        AppLogger.i("settings maxConcurrent changed -> $count")
    }

    suspend fun addTask(input: String): String? {
        val ids = JmIdParser.parseAll(input)
        if (ids.isEmpty()) return "识别不到车号。用法：JM 350234（也可直接粘贴带链接的文本）"

        // Insert placeholders before any network call so the list reacts immediately.
        // This is done outside addMutex: a second add must not wait behind a slow
        // first one (e.g. a chapter-selection dialog left open).
        // PREPARING is never picked up by DownloadService, so no worker can race ahead.
        val placeholders = ids.associateWith { id ->
            val placeholderId = UUID.randomUUID().toString()
            repo.add(
                Task(
                    id = placeholderId,
                    jmId = id,
                    status = TaskStatus.PREPARING,
                    createdAt = System.currentTimeMillis(),
                )
            )
            placeholderId
        }

        return addMutex.withLock {
            // Skip ids whose placeholder was already removed (e.g. cancelled).
            val pendingIds = ids.filter { id ->
                placeholders[id]?.let { repo.byId(it) != null } ?: false
            }
            if (pendingIds.isEmpty()) {
                return@withLock "已取消添加"
            }

            // Fetch album metadata concurrently but with a small cap: a long input
            // of IDs should not fire dozens of requests at once.
            val metadataSemaphore = Semaphore(4)
            val resolved: List<Pair<String, JmEngine.AlbumInfo?>> = coroutineScope {
                pendingIds.map { id ->
                    async(Dispatchers.IO) {
                        metadataSemaphore.withPermit {
                            id to runCatching { JmEngine.getAlbumInfo(id) }.getOrNull()
                        }
                    }
                }.awaitAll()
            }
            val multiAlbums = resolved.mapNotNull { (id, info) ->
                val placeholderId = placeholders[id]
                val placeholderAlive = placeholderId != null && repo.byId(placeholderId) != null
                if (placeholderAlive && info != null && info.chapters.size > 1 &&
                    repo.tasks.value.none {
                        it.jmId == id && it.chapterId == null &&
                            it.id != placeholderId && it.status != TaskStatus.PREPARING
                    }
                ) {
                    PendingChapterAlbum(id, info.title, info.authors, info.chapters)
                } else {
                    null
                }
            }
            val selected: Map<String, Set<String>>? = if (multiAlbums.isNotEmpty()) {
                val deferred = CompletableDeferred<Map<String, Set<String>>?>()
                chapterSelectionDeferred = deferred
                _pendingChapterSelection.value = multiAlbums
                try {
                    deferred.await()
                } finally {
                    _pendingChapterSelection.value = null
                    chapterSelectionDeferred = null
                }
            } else {
                emptyMap()
            }
            if (multiAlbums.isNotEmpty() && selected == null) {
                placeholders.values.forEach { repo.remove(it) }
                return@withLock "已取消添加"
            }

            var added = 0
            val skipped = mutableListOf<String>()
            resolved.forEach { (id, info) ->
                val err = addResolvedTask(
                    id = id,
                    info = info,
                    selectedChapterIds = selected?.get(id),
                    placeholderId = placeholders[id],
                )
                if (err != null) skipped.add(err) else added++
            }
            // Only wake the download service when a task actually entered the queue.
            if (added > 0) {
                DownloadService.start(getApplication())
            }

            when {
                added > 0 && skipped.isEmpty() -> null  // 全部成功，不提示
                added > 0 -> "添加 $added 个，${skipped.joinToString("，")}"  // 部分成功
                else -> skipped.joinToString("，")  // 全部失败
            }
        }
    }

    private fun addResolvedTask(
        id: String,
        info: JmEngine.AlbumInfo?,
        selectedChapterIds: Set<String>?,
        placeholderId: String?,
    ): String? {
        // The placeholder is the user's instant feedback. If it is gone, the user
        // deleted/cancelled it while metadata was loading — report cancellation
        // rather than a false success with an empty list.
        if (placeholderId != null && repo.byId(placeholderId) == null) {
            AppLogger.w("placeholder gone before upgrade jmId=$id taskId=$placeholderId")
            return "JM$id 已取消添加"
        }

        // Exclude exactly our own placeholder (by id) and any stale PREPARING ones;
        // comparing only on status would also hide a real queued duplicate.
        val existingSingle = repo.tasks.value.firstOrNull {
            it.jmId == id && it.chapterId == null &&
                it.id != placeholderId && it.status != TaskStatus.PREPARING
        }
        if (existingSingle != null) {
            if (placeholderId != null) repo.remove(placeholderId)
            when (existingSingle.status) {
                TaskStatus.DONE -> return "JM$id 已下载完成"
                TaskStatus.RUNNING, TaskStatus.ZIPPING, TaskStatus.QUEUED, TaskStatus.PAUSED -> return "JM$id 已在列表中"
                TaskStatus.FAILED -> {
                    resetFailedTask(existingSingle)
                    return null
                }
                TaskStatus.PREPARING -> Unit // unreachable, filtered above
            }
        }

        val chapters = info?.chapters.orEmpty()
        if (chapters.size <= 1) {
            if (placeholderId != null) {
                // Upgrade the placeholder in place so the row never disappears
                // or duplicates while the metadata request was in flight.
                repo.update(placeholderId) {
                    // Respect a pause issued while metadata was still loading.
                    val upgradedStatus = if (it.status == TaskStatus.PREPARING) TaskStatus.QUEUED else it.status
                    it.copy(
                        title = info?.title,
                        authors = info?.authors ?: emptyList(),
                        albumTitle = info?.title,
                        chapterCount = info?.chapters?.size?.takeIf { it > 0 },
                        status = upgradedStatus,
                    )
                }
                AppLogger.i("placeholder upgraded to task jmId=$id taskId=$placeholderId")
            } else {
                val taskId = UUID.randomUUID().toString()
                repo.add(
                    Task(
                        id = taskId,
                        jmId = id,
                        title = info?.title,
                        authors = info?.authors ?: emptyList(),
                        albumTitle = info?.title,
                        chapterCount = info?.chapters?.size?.takeIf { it > 0 },
                        status = TaskStatus.QUEUED,
                        createdAt = System.currentTimeMillis(),
                    )
                )
                AppLogger.i("task created jmId=$id taskId=$taskId")
            }
            return null
        }

        val selected = selectedChapterIds.orEmpty()
        val chosen = chapters.filter { it.id in selected }
        if (chosen.isEmpty()) {
            if (placeholderId != null) repo.remove(placeholderId)
            return "JM$id 未选择章节"
        }

        // Multi-chapter albums expand into several chapter tasks; the single
        // placeholder no longer represents the final shape, so drop it first.
        // Remember a pause issued while the chapter dialog was open so the new
        // chapter tasks don't silently bypass it.
        val placeholderPaused = placeholderId?.let { repo.byId(it)?.status == TaskStatus.PAUSED } ?: false
        if (placeholderId != null) repo.remove(placeholderId)
        val chapterStatus = if (placeholderPaused) TaskStatus.PAUSED else TaskStatus.QUEUED
        val baseTime = System.currentTimeMillis()
        val albumTitle = info?.title ?: "JM$id"
        val albumAuthors = info?.authors ?: emptyList()
        var added = 0
        var requeued = 0
        chosen.forEachIndexed { index, chapter ->
            val existing = repo.tasks.value.firstOrNull { it.jmId == id && it.chapterId == chapter.id }
            if (existing != null) {
                when (existing.status) {
                    TaskStatus.DONE, TaskStatus.RUNNING, TaskStatus.ZIPPING,
                    TaskStatus.QUEUED, TaskStatus.PAUSED, TaskStatus.PREPARING -> Unit
                    TaskStatus.FAILED -> {
                        resetFailedTask(existing)
                        requeued++
                    }
                }
                return@forEachIndexed
            }
            repo.add(
                Task(
                    id = UUID.randomUUID().toString(),
                    jmId = id,
                    title = chapter.title,
                    authors = albumAuthors,
                    albumTitle = albumTitle,
                    chapterId = chapter.id,
                    chapterTitle = chapter.title,
                    chapterIndex = chapter.sortOrder,
                    chapterCount = chapters.size,
                    status = chapterStatus,
                    createdAt = baseTime + index,
                )
            )
            added++
        }
        AppLogger.i("chapter tasks created jmId=$id added=$added requeued=$requeued selected=${chosen.size}/${chapters.size}")
        return if (added > 0 || requeued > 0) null else "JM$id 的章节已在列表中"
    }

    private fun resetFailedTask(t: Task) {
        repo.update(t.id) {
            it.copy(
                status = TaskStatus.QUEUED,
                done = 0, total = 0, failed = 0,
                message = null, zipName = null, fileUri = null,
                createdAt = System.currentTimeMillis(),
            )
        }
        AppLogger.i("failed task requeued taskId=${t.id}")
    }

    /** Deletes the old zip before re-queuing so the download can never race the delete. */
    private suspend fun retryOneTask(t: Task) {
        if (t.fileUri != null || t.zipName != null) {
            withContext(Dispatchers.IO) {
                Storage.deleteFile(getApplication(), t)
            }
            AppLogger.i("deleted file for retry taskId=${t.id}")
        }
        repo.update(t.id) {
            it.copy(
                status = TaskStatus.QUEUED,
                done = 0, total = 0, failed = 0,
                message = null, zipName = null, fileUri = null,
                createdAt = System.currentTimeMillis(),
            )
        }
        AppLogger.i("task retried taskId=${t.id}")
    }

    fun retry(taskId: String) {
        val task = repo.byId(taskId) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            retryOneTask(task)
            DownloadService.start(getApplication())
        }
    }

    fun retryAll(taskIds: List<String>) {
        AppLogger.i("retryAll called, count=${taskIds.size}")
        viewModelScope.launch(Dispatchers.IO) {
            taskIds.forEach { id -> repo.byId(id)?.let { retryOneTask(it) } }
            DownloadService.start(getApplication())
        }
    }

    fun remove(taskId: String) {
        val task = repo.byId(taskId)
        if (task?.status == TaskStatus.RUNNING || task?.status == TaskStatus.ZIPPING) {
            DownloadService.cancelTask(getApplication(), taskId)
        }
        repo.remove(taskId)
    }

    /**
     * Cancels and removes all unfinished tasks of one album (queued/running/zipping/paused).
     * Completed chapters are kept. Returns how many tasks were cancelled.
     */
    fun cancelActiveTasks(jmId: String): Int {
        val active = repo.tasks.value.filter {
            it.jmId == jmId && it.status in setOf(
                TaskStatus.PREPARING,
                TaskStatus.QUEUED,
                TaskStatus.RUNNING,
                TaskStatus.ZIPPING,
                TaskStatus.PAUSED,
            )
        }
        active.forEach { task ->
            if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.ZIPPING) {
                DownloadService.cancelTask(getApplication(), task.id)
            }
            repo.remove(task.id)
        }
        if (active.isNotEmpty()) {
            AppLogger.i("cancel active tasks jmId=$jmId count=${active.size}")
        }
        return active.size
    }

    fun pause(taskId: String) {
        repo.pauseTask(taskId)
        AppLogger.i("task paused taskId=$taskId")
        DownloadService.pauseTask(getApplication(), taskId)
    }

    fun resume(taskId: String) {
        repo.resumeTask(taskId)
        AppLogger.i("task resumed taskId=$taskId")
        DownloadService.start(getApplication())
    }

    fun pauseAll() {
        repo.pauseAll()
        AppLogger.i("pauseAll called")
        DownloadService.pauseTask(getApplication(), "")
    }

    fun resumeAll() {
        repo.resumeAll()
        AppLogger.i("resumeAll called")
        DownloadService.start(getApplication())
    }

    private var pagePersistJob: Job? = null

    fun updatePage(taskId: String, page: Int, pageCount: Int) {
        // The reader calls this on every page change. Writing tasks.json synchronously
        // here would block the UI thread while flipping/swiping, so update the in-memory
        // snapshot immediately and persist after the user stops turning pages.
        repo.update(taskId, persist = false) { it.copy(currentPage = page, pageCount = pageCount) }
        pagePersistJob?.cancel()
        pagePersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(800)
            repo.persistNow()
        }
    }

    /** Writes the last page immediately when the viewer closes. */
    fun flushPage() {
        pagePersistJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) { repo.persistNow() }
    }

    fun removeWithFile(task: Task) {
        if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.ZIPPING) {
            DownloadService.cancelTask(getApplication(), task.id)
        }
        viewModelScope.launch(Dispatchers.IO) {
            Storage.deleteFile(getApplication(), task)
            repo.remove(task.id)
        }
    }

    fun removeTasks(ids: Set<String>, deleteFiles: Boolean) {
        val targets = repo.tasks.value.filter { it.id in ids }
        targets.forEach { task ->
            if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.ZIPPING) {
                DownloadService.cancelTask(getApplication(), task.id)
            }
        }

        // Remove rows immediately so deleting a whole collection feels instant,
        // then delete files in the background when requested.
        ids.forEach { repo.remove(it) }
        if (!deleteFiles) return

        viewModelScope.launch(Dispatchers.IO) {
            for (t in targets) {
                Storage.deleteFile(getApplication(), t)
            }
        }
    }

    fun moveTasks(ids: Set<String>, dest: Uri) {
        val targets = repo.tasks.value.filter { it.id in ids && it.zipName != null }
        val destStr = dest.toString()
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val destDir = DocumentFile.fromTreeUri(app, dest) ?: return@launch
            val cr = app.contentResolver
            for (t in targets) {
                val name = t.zipName ?: continue
                if (t.saveTreeUri == destStr) continue
                runCatching {
                    val finalName = uniqueDocName(destDir, name)
                    val newDoc = destDir.createFile("application/zip", finalName)
                        ?: return@runCatching
                    Storage.openInput(app, t).use { inp ->
                        cr.openOutputStream(newDoc.uri)?.use { out -> inp.copyTo(out) }
                    }
                    Storage.deleteFile(app, t)
                    repo.update(t.id) {
                        it.copy(saveTreeUri = destStr, fileUri = newDoc.uri.toString(), zipName = finalName)
                    }
                }
            }
        }
    }

    fun importLocalZips(uris: List<Uri>) {
        val app = getApplication<Application>()
        val cr = app.contentResolver
        
        viewModelScope.launch(Dispatchers.IO) {
            var successCount = 0
            var failedCount = 0
            var skippedCount = 0
            
            AppLogger.i("Starting import of ${uris.size} files")
            
            for (uri in uris) {
                val docFile = DocumentFile.fromSingleUri(app, uri)
                val fileName = docFile?.name ?: continue
                
                val jmId = extractJmIdFromFileName(fileName)
                    ?: fileName.substringBeforeLast('.')  // non-JM files: use filename as ID

                val existing = repo.tasks.value.firstOrNull {
                    it.jmId == jmId || it.zipName == fileName
                }
                if (existing != null) {
                    AppLogger.w("Import skipped: already exists (jmId=$jmId, file=$fileName)")
                    skippedCount++
                    continue
                }

                runCatching {
                    // If the URI is file-backed, reading the ZIP central directory is
                    // much cheaper than decompressing every entry with ZipInputStream.
                    val pageCount = Storage.localFileOf(app, uri)
                        ?.let { local -> countImagesInZip(local) }
                        ?: countImagesInZip(app, uri)

                    val saved = Storage.copyFileToSaveLocation(
                        app, uri, fileName, settings.saveTreeUri
                    )
                    
                    val taskId = UUID.randomUUID().toString()
                    val title = if (jmId.all { it.isDigit() }) {
                        fileName.substringBeforeLast('.').replace("JM$jmId-", "")
                    } else {
                        fileName.substringBeforeLast('.')
                    }
                    repo.add(
                        Task(
                            id = taskId,
                            jmId = jmId,
                            title = title,
                            status = TaskStatus.DONE,
                            total = pageCount,
                            pageCount = pageCount,
                            zipName = saved.name,
                            fileUri = saved.fileUri,
                            saveTreeUri = settings.saveTreeUri,
                            createdAt = System.currentTimeMillis(),
                            finishedAt = System.currentTimeMillis(),
                        )
                    )
                    AppLogger.i("Import successful: $jmId ($pageCount pages)")
                    successCount++
                }.onFailure { e ->
                    if (e is Storage.DuplicateFileException) {
                        AppLogger.i("Import skipped: file exists ${e.fileName}")
                        skippedCount++
                    } else {
                        AppLogger.e("Import failed: $fileName", e)
                        failedCount++
                    }
                }
            }
            
            AppLogger.i("Import completed: $successCount success, $failedCount failed, $skippedCount skipped")
            _importResult.value = ImportResult(successCount, failedCount, skippedCount)
        }
    }

    private fun extractJmIdFromFileName(fileName: String): String? {
        val regex = Regex("JM(\\d{3,})", RegexOption.IGNORE_CASE)
        return regex.find(fileName)?.groupValues?.get(1)
    }

    private fun countImagesInZip(file: File): Int? = runCatching {
        ZipFile(file).use { zip ->
            zip.entries().asSequence().count { entry ->
                !entry.isDirectory && PageOrdering.isImageName(entry.name)
            }
        }
    }.getOrNull()

    private fun countImagesInZip(context: Context, uri: Uri): Int {
        var count = 0
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && PageOrdering.isImageName(entry.name)) {
                            count++
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }
        return count
    }

    private fun uniqueDocName(dir: DocumentFile, name: String): String {
        if (dir.findFile(name) == null) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot >= 0) name.substring(0, dot) else name
        val ext = if (dot >= 0) name.substring(dot) else ""
        var i = 1
        while (dir.findFile("$base ($i)$ext") != null) i++
        return "$base ($i)$ext"
    }
}