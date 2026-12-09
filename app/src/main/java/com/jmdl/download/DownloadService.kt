package com.jmdl.download

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.jmdl.core.FilenameSanitizer
import com.jmdl.data.SettingsStore
import com.jmdl.data.TaskRepository
import com.jmdl.data.TaskStatus
import com.jmdl.engine.JmEngine
import com.jmdl.util.AppLogger
import com.jmdl.util.CoverCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drainMutex = Mutex()
    @Volatile private var activeTaskIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeWorkers = ConcurrentHashMap<String, Future<*>>()
    @Volatile private var drainRunning = false

    private val repo by lazy { TaskRepository.get(this) }
    private val settings by lazy { SettingsStore(this) }

    // Every task's last progress tick, owned by the worker but read by the
    // watchdog so a stalled download is detected even when no callback fires.
    private val progressTicks = ConcurrentHashMap<String, AtomicLong>()
    private var watchdogJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkOnline = true

    // Tasks that failed with a transient network error and are waiting for a
    // delayed automatic retry: taskId -> (attempts so far, retry-at timestamp).
    private val pendingAutoRetry = ConcurrentHashMap<String, Pair<Int, Long>>()
    private var autoRetryJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JMDownloader:download")
            ?.apply { setReferenceCounted(false) }
        registerNetworkCallback()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && (intent.action == ACTION_CANCEL || intent.action == ACTION_PAUSE)) {
            // These commands arrive through startForegroundService(), so the service
            // must be promoted even if its only job is to cancel/pause a worker.
            Notifications.ensureChannel(this)
            startForegroundCompat("准备下载…", "", 0, 0, indeterminate = true)
            if (intent.action == ACTION_CANCEL) handleCancel(intent) else handlePause(intent)
            if (!drainRunning && activeTaskIds.isEmpty()) stopSelfSafely()
            return START_NOT_STICKY
        }

        AppLogger.i("Download service started, drainRunning=$drainRunning")
        Notifications.ensureChannel(this)

        if (drainRunning) {
            AppLogger.i("Download service start ignored: drain already running")
            return START_NOT_STICKY
        }
        drainRunning = true
        AppLogger.i("Drain loop starting")

        acquireWakeLock()
        startWatchdog()
        startAutoRetryScanner()
        startForegroundCompat("准备下载…", "", 0, 0, indeterminate = true)
        scope.launch {
            drainMutex.withLock { drainLoop() }
            drainRunning = false
            stopWatchdog()
            stopAutoRetryScanner()
            releaseWakeLock()
            AppLogger.i("Drain loop finished, drainRunning=false")
            if (repo.nextQueued() == null && activeTaskIds.isEmpty()) {
                val hasFailed = repo.tasks.value.any { it.status == TaskStatus.FAILED }
                if (repo.tasks.value.any { it.status == TaskStatus.DONE || it.status == TaskStatus.FAILED }) {
                    notifyDone(if (hasFailed) "有任务失败，点击查看详情" else "所有任务已完成")
                }
                // Always stop: keeping a dataSync foreground service alive just because
                // a task failed leaks the service (and its notification) indefinitely.
                stopSelfSafely()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleCancel(intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
        if (taskId.isEmpty()) return
        val worker = activeWorkers.remove(taskId)
        AppLogger.i("Download cancel requested taskId=$taskId workerFound=${worker != null} active=${activeTaskIds.size}")
        worker?.cancel(true)
    }

    private fun handlePause(intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
        if (taskId.isEmpty()) {
            val ids = activeTaskIds.toList()
            ids.forEach { id ->
                repo.pauseTask(id)
                val worker = activeWorkers.remove(id)
                AppLogger.i("Pause requested taskId=$id workerFound=${worker != null}")
                worker?.cancel(true)
            }
            AppLogger.i("Pausing all active tasks, count=${ids.size}")
        } else {
            repo.pauseTask(taskId)
            val worker = activeWorkers.remove(taskId)
            AppLogger.i("Download pause requested taskId=$taskId workerFound=${worker != null} active=${activeTaskIds.size}")
            worker?.cancel(true)
        }
    }

    private suspend fun drainLoop() {
        AppLogger.i("DrainLoop starting")
        repo.failOtherActiveTasks(activeTaskIds.toSet())

        while (true) {
            // Wait for connectivity instead of claiming tasks that would fail
            // immediately. onAvailable() starts a fresh drain pass on recovery.
            if (!networkOnline) {
                AppLogger.w("DrainLoop waiting for network")
                delay(1000)
                continue
            }
            val maxConcurrent = settings.maxConcurrent
            if (activeTaskIds.size >= maxConcurrent) {
                delay(500)
                continue
            }
            val task = repo.claimNextQueued()
            if (task == null) {
                if (activeTaskIds.isEmpty()) break
                delay(500)
                continue
            }
            activeTaskIds.add(task.id)
            AppLogger.i("Task claimed taskId=${task.id} jmId=${task.jmId} active=${activeTaskIds.size}/$maxConcurrent queued=${repo.tasks.value.count { it.status == TaskStatus.QUEUED }}")
            scope.launch {
                try {
                    AppLogger.i("Worker coroutine started taskId=${task.id} active=${activeTaskIds.size}")
                    processTask(task.id)
                } catch (e: Exception) {
                    AppLogger.e("processTask failed taskId=${task.id}", e)
                }
            }
        }
        AppLogger.i("DrainLoop all tasks completed")
    }

    private fun processTask(taskId: String) {
        val task = repo.byId(taskId) ?: run { activeTaskIds.remove(taskId); return }
        val jmId = task.jmId
        val workDir = File(cacheDir, "work/$taskId")
        runCatching { workDir.deleteRecursively() }

        AppLogger.i("Download start taskId=$taskId jmId=$jmId activeCount=${activeTaskIds.size}")
        updateAggregateNotif()

        try {
            requireRunning(taskId)
            val isChapter = task.chapterId != null
            AppLogger.i("Task phase=INFO taskId=$taskId jmId=$jmId chapterId=${task.chapterId}")
            val info = if (isChapter) null else {
                runWithTimeout(taskId, TITLE_TIMEOUT_MS) { JmEngine.getAlbumInfo(jmId) }
            }
            val title = if (isChapter) {
                task.chapterTitle ?: task.title ?: "第1章"
            } else {
                info!!.title
            }
            val albumTitle = if (isChapter) {
                task.albumTitle ?: task.title ?: "JM$jmId"
            } else {
                title
            }
            repo.update(taskId) {
                it.copy(
                    title = title,
                    authors = info?.authors ?: it.authors,
                    albumTitle = albumTitle,
                    chapterCount = info?.chapters?.size ?: it.chapterCount,
                )
            }

            requireRunning(taskId)
            AppLogger.i("Task phase=DOWNLOAD taskId=$taskId jmId=$jmId title=$title chapter=${task.chapterId}")
            // Start the no-progress clock only once the real download begins.
            progressTicks[taskId] = AtomicLong(System.currentTimeMillis())
            AppLogger.i("Download images begin taskId=$taskId jmId=$jmId")
            val outcome = runWithTimeout(taskId, DOWNLOAD_TIMEOUT_MS) {
                var lastTick = 0L
                var lastProgressAt = System.currentTimeMillis()
                var lastReportedDone = 0
                var lastReportedTotal = 0
                var lastLogAt = System.currentTimeMillis()
                var lastLoggedDone = 0

                val onProgress: (Int, Int) -> Unit = { done, total ->
                    if (taskId !in activeTaskIds) {
                        AppLogger.w("Download stopped, taskId=$taskId is no longer active")
                        throw CancellationException("Download cancelled for taskId=$taskId")
                    }
                    val now = System.currentTimeMillis()
                    val (safeDone, safeTotal) = JmEngine.calculateSafeProgress(done, total, lastReportedDone, lastReportedTotal)

                    if (safeTotal != lastReportedTotal && lastReportedTotal > 0) {
                        AppLogger.w("Download total changed taskId=$taskId: $lastReportedTotal -> $safeTotal")
                    }

                    if (now - lastTick > 300) {
                        lastTick = now
                        repo.update(taskId, persist = false) {
                            if (it.status != TaskStatus.RUNNING) it
                            else it.copy(done = safeDone, total = safeTotal)
                        }
                        if (now - lastNotifUpdate > NOTIF_UPDATE_INTERVAL) {
                            lastNotifUpdate = now
                            updateAggregateNotif()
                        }
                    }

                    if (safeDone > lastReportedDone || safeTotal != lastReportedTotal) {
                        lastProgressAt = now
                        progressTicks[taskId]?.set(now)
                        lastReportedDone = safeDone
                        lastReportedTotal = safeTotal
                        // Throttle progress lines: at most one every 5s or every
                        // 10 images, so a long chapter doesn't flood the log.
                        if (now - lastLogAt >= 5_000L || safeDone - lastLoggedDone >= 10) {
                            lastLogAt = now
                            lastLoggedDone = safeDone
                            AppLogger.i("Download progress taskId=$taskId: $safeDone/$safeTotal")
                        }
                    }
                    // Stall detection now lives in the watchdog so it still fires
                    // when the network freezes and no progress callback arrives.
                }

                if (isChapter) {
                    JmEngine.downloadPhoto(task.chapterId!!, workDir, onProgress)
                } else {
                    JmEngine.download(jmId, workDir, onProgress)
                }
            }

            AppLogger.i("Task phase=DOWNLOAD_DONE taskId=$taskId outcome=$outcome")
            repo.update(taskId) { it.copy(done = outcome.success, total = outcome.total) }

            if (outcome.success == 0) {
                val errorMsg = "下载失败（0 张成功）"
                AppLogger.w(errorMsg)
                repo.update(taskId) { it.copy(status = TaskStatus.FAILED, message = errorMsg, finishedAt = System.currentTimeMillis()) }
                return
            }

            repo.update(taskId) { it.copy(status = TaskStatus.ZIPPING) }
            updateAggregateNotif()

            val zipName = if (isChapter) {
                FilenameSanitizer.chapterZipName(jmId, albumTitle, title)
            } else {
                FilenameSanitizer.zipName(jmId, title)
            }
            val treeUriStr = settings.saveTreeUri
            val saved = Storage.saveZip(this, workDir, zipName, treeUriStr)

            val note = if (outcome.failed > 0) "完成（${outcome.failed} 张失败）" else "完成"
            repo.update(taskId) {
                it.copy(
                    status = TaskStatus.DONE,
                    zipName = saved.name,
                    saveTreeUri = treeUriStr,
                    fileUri = saved.fileUri,
                    failed = outcome.failed,
                    message = note,
                    finishedAt = System.currentTimeMillis(),
                )
            }
            AppLogger.i("Download completed taskId=$taskId outcome=$outcome")
            scope.launch { CoverCache.extractAndCache(this@DownloadService, saved.fileUri, jmId) }

        } catch (e: TimeoutException) {
            handleTimeout(taskId, e)
        } catch (e: CancellationException) {
            handleCancellation(taskId)
        } catch (e: Storage.DuplicateFileException) {
            AppLogger.i("Download skipped, file exists taskId=$taskId name=${e.fileName}")
            val existingUri = Storage.findExistingFile(this, e.fileName, settings.saveTreeUri)
            repo.update(taskId) {
                it.copy(
                    status = TaskStatus.DONE,
                    zipName = e.fileName,
                    saveTreeUri = settings.saveTreeUri,
                    fileUri = existingUri,
                    message = "文件已存在，跳过下载",
                    finishedAt = System.currentTimeMillis(),
                )
            }
            scope.launch {
                existingUri?.let { uri -> CoverCache.extractAndCache(this@DownloadService, uri, jmId) }
            }
        } catch (e: Exception) {
            handleError(taskId, e)
        } finally {
            AppLogger.i("Download finished taskId=$taskId status=${repo.byId(taskId)?.status}")
            cleanup(taskId, workDir)
        }
    }

    private fun handleTimeout(taskId: String, e: TimeoutException) {
        AppLogger.e("Download timeout taskId=$taskId", e)
        try {
            val willRetry = scheduleAutoRetry(taskId, e)
            repo.update(taskId) {
                if (repo.isPaused(it.id) || it.status != TaskStatus.RUNNING) {
                    it
                } else {
                    it.copy(
                        status = TaskStatus.FAILED,
                        message = (e.message ?: "任务超时（长时间无响应）") +
                            if (willRetry) "（等待自动重试）" else "",
                        finishedAt = System.currentTimeMillis(),
                    )
                }
            }
        } catch (ex: Exception) {
            AppLogger.e("handleTimeout failed taskId=$taskId", ex)
        }
    }

    private fun handleCancellation(taskId: String) {
        val current = repo.byId(taskId)
        // The watchdog/network handler may have already marked this task FAILED
        // with a specific reason before cancelling the worker; don't overwrite it.
        if (current?.status == TaskStatus.FAILED) {
            AppLogger.i("Download cancelled taskId=$taskId, keeping existing FAILED state")
            return
        }
        val paused = repo.isPaused(taskId)
        if (paused) {
            AppLogger.i("Download stopped by pause taskId=$taskId, keeping PAUSED")
            return
        }
        if (current?.status != TaskStatus.RUNNING) {
            AppLogger.i("Download cancelled taskId=$taskId, status already ${current?.status}, keeping it")
            return
        }
        AppLogger.w("Download cancelled taskId=$taskId, marking FAILED")
        try {
            repo.update(taskId) {
                if (repo.isPaused(it.id) || it.status != TaskStatus.RUNNING) {
                    it
                } else {
                    it.copy(status = TaskStatus.FAILED, message = "已取消", finishedAt = System.currentTimeMillis())
                }
            }
        } catch (ex: Exception) {
            AppLogger.e("handleCancellation failed taskId=$taskId", ex)
        }
    }

    private fun handleError(taskId: String, e: Exception) {
        AppLogger.e("Download error taskId=$taskId, setting FAILED", e)
        try {
            val willRetry = scheduleAutoRetry(taskId, e)
            repo.update(taskId) {
                if (repo.isPaused(it.id) || it.status != TaskStatus.RUNNING) {
                    it
                } else {
                    it.copy(
                        status = TaskStatus.FAILED,
                        message = friendlyErrorMessage(e) +
                            if (willRetry) "（等待自动重试）" else "",
                        finishedAt = System.currentTimeMillis(),
                    )
                }
            }
        } catch (ex: Exception) {
            AppLogger.e("handleError failed taskId=$taskId", ex)
        }
    }

    private fun requireRunning(taskId: String) {
        val task = repo.byId(taskId) ?: throw CancellationException("任务不存在")
        if (task.status != TaskStatus.RUNNING) {
            AppLogger.w("Task $taskId is not RUNNING (${task.status}), aborting")
            throw CancellationException("任务已暂停或取消")
        }
    }

    private fun cleanup(taskId: String, workDir: File) {
        AppLogger.i("Worker cleanup begin taskId=$taskId activeBefore=${activeTaskIds.size} workerPresent=${activeWorkers.containsKey(taskId)}")
        activeTaskIds.remove(taskId)
        activeWorkers.remove(taskId)
        progressTicks.remove(taskId)
        AppLogger.i("Worker cleanup end taskId=$taskId activeAfter=${activeTaskIds.size} queued=${repo.tasks.value.count { it.status == TaskStatus.QUEUED }}")
        updateAggregateNotif()
        runCatching { workDir.deleteRecursively() }
            .onFailure { AppLogger.w("Failed to delete workDir: ${workDir.path}", it) }
    }

    private fun <T> runWithTimeout(taskId: String, timeoutMs: Long, action: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        val future = executor.submit<T> {
            AppLogger.i("Worker thread entered taskId=$taskId")
            action()
        }
        activeWorkers[taskId] = future

        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw e
        } catch (e: InterruptedException) {
            future.cancel(true)
            throw e
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            throw if (cause is Exception) cause else e
        } catch (e: Exception) {
            throw e
        } finally {
            executor.shutdownNow()
            activeWorkers.remove(taskId, future)
            AppLogger.i("Worker executor shutdown requested taskId=$taskId terminated=${executor.isTerminated}")
        }
    }

    private fun updateAggregateNotif() {
        val count = activeTaskIds.size
        if (count == 0) return
        var aggregateDone = 0
        var aggregateTotal = 0
        val titles = mutableListOf<String>()
        for (id in activeTaskIds) {
            val task = repo.byId(id) ?: continue
            if (task.status == TaskStatus.RUNNING) {
                aggregateDone += task.done
                aggregateTotal += task.total
                if (!task.title.isNullOrEmpty()) titles.add(task.title)
            }
        }
        val title = if (count == 1) {
            titles.firstOrNull() ?: "下载中"
        } else {
            "下载中 ($count 个任务)"
        }
        val text = if (aggregateTotal > 0) "$aggregateDone/$aggregateTotal" else ""
        val indeterminate = aggregateTotal == 0
        updateNotif(title, text, aggregateDone, aggregateTotal, indeterminate)
    }

    private fun startForegroundCompat(
        title: String, text: String, done: Int, total: Int, indeterminate: Boolean,
    ) {
        val notif = Notifications.build(this, title, text, done, total, indeterminate)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(Notifications.NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(Notifications.NOTIF_ID, notif)
        }
    }

    private fun updateNotif(title: String, text: String, done: Int, total: Int, indeterminate: Boolean) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(Notifications.NOTIF_ID, Notifications.build(this, title, text, done, total, indeterminate))
    }

    private fun notifyDone(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(Notifications.DONE_NOTIF_ID, Notifications.buildDone(this, "下载完成", text))
    }

    private fun stopSelfSafely() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopWatchdog()
        stopAutoRetryScanner()
        releaseWakeLock()
        unregisterNetworkCallback()
        scope.cancel()
        AppLogger.i("Download service destroyed")
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: return
        if (!lock.isHeld) {
            runCatching { lock.acquire(WAKELOCK_TIMEOUT_MS) }
                .onSuccess { AppLogger.i("WakeLock acquired") }
                .onFailure { AppLogger.w("WakeLock acquire failed", it) }
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release() }
                .onSuccess { AppLogger.i("WakeLock released") }
                .onFailure { AppLogger.w("WakeLock release failed", it) }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val stalled = activeTaskIds.filter { id ->
                    val last = progressTicks[id]?.get() ?: return@filter false
                    now - last > STALLED_PROGRESS_MS
                }
                stalled.forEach { id ->
                    AppLogger.e("Watchdog: taskId=$id stalled for ${now - (progressTicks[id]?.get() ?: now)}ms")
                    // Mark the failure first so the subsequent worker cancellation
                    // doesn't overwrite the reason with a generic "已取消".
                    handleTimeout(id, TimeoutException("下载卡住，${STALLED_PROGRESS_MS / 1000}秒无进度"))
                    activeWorkers[id]?.cancel(true)
                    progressTicks.remove(id)
                }
            }
        }
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun startAutoRetryScanner() {
        autoRetryJob?.cancel()
        autoRetryJob = scope.launch {
            while (isActive) {
                delay(5_000)
                if (!networkOnline) continue
                val now = System.currentTimeMillis()
                var requeued = false
                pendingAutoRetry.forEach { (taskId, state) ->
                    val (attempts, retryAt) = state
                    if (now < retryAt) return@forEach
                    pendingAutoRetry.remove(taskId)
                    val task = repo.byId(taskId)
                    if (task == null || task.status != TaskStatus.FAILED) return@forEach
                    AppLogger.i("Auto-retry taskId=$taskId attempt=${attempts + 1}/$AUTO_RETRY_MAX")
                    repo.update(taskId) {
                        it.copy(
                            status = TaskStatus.QUEUED,
                            message = "自动重试 ${attempts + 1}/$AUTO_RETRY_MAX",
                            createdAt = now,
                            finishedAt = null,
                        )
                    }
                    requeued = true
                }
                // Only kick the service when a task was actually requeued. Calling
                // start() on every tick just floods the log with "drain running".
                if (requeued) start(this@DownloadService)
            }
        }
    }

    private fun stopAutoRetryScanner() {
        autoRetryJob?.cancel()
        autoRetryJob = null
    }

    /** Schedule a delayed retry for transient failures; returns true if scheduled. */
    private fun scheduleAutoRetry(taskId: String, e: Exception): Boolean {
        if (e !is TimeoutException && !e.isTransientNetworkError()) return false
        val attempts = (pendingAutoRetry[taskId]?.first ?: 0) + 1
        if (attempts > AUTO_RETRY_MAX) {
            AppLogger.w("Auto-retry exhausted taskId=$taskId after $AUTO_RETRY_MAX attempts")
            pendingAutoRetry.remove(taskId)
            return false
        }
        val retryAt = System.currentTimeMillis() + AUTO_RETRY_DELAY_MS
        pendingAutoRetry[taskId] = attempts to retryAt
        AppLogger.w("Scheduled auto-retry taskId=$taskId attempt=$attempts/$AUTO_RETRY_MAX in ${AUTO_RETRY_DELAY_MS / 1000}s: ${e.message?.take(120)}")
        return true
    }

    private fun Exception.isTransientNetworkError(): Boolean {
        val messages = StringBuilder()
        var current: Throwable? = this
        while (current != null) {
            current.message?.let { messages.append(it).append(' ') }
            current = current.cause?.takeIf { it !== current }
        }
        val text = messages.toString()
        return listOf("421", "misdirected request", "429", "500", "502", "503", "504",
            "timeout", "timed out", "ssl", "connection reset", "failed to connect",
            "unexpected end of stream", "connection closed")
            .any { text.contains(it, ignoreCase = true) }
    }

    /** Turn library-specific exceptions into short, user-facing messages. */
    private fun friendlyErrorMessage(e: Exception): String {
        var current: Throwable? = e
        while (current != null) {
            val name = current.javaClass.simpleName
            val msg = current.message.orEmpty()
            if (name.contains("PhotoNotFound", ignoreCase = true) ||
                name.contains("ResourceNotFound", ignoreCase = true) ||
                msg.contains("请求的资源不存在") ||
                msg.contains("请求的章节") && msg.contains("不存在") ||
                msg.contains("album_missing", ignoreCase = true)
            ) {
                return "章节不存在或已下架"
            }
            current = current.cause?.takeIf { it !== current }
        }
        return e.message ?: e.javaClass.simpleName
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        networkOnline = isNetworkOnline(cm)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val wasOffline = !networkOnline
                networkOnline = true
                AppLogger.i("Network available, wasOffline=$wasOffline")
                if (wasOffline && repo.hasPending()) {
                    // A fresh drain pass retries tasks that were requeued on disconnect.
                    start(this@DownloadService)
                }
            }

            override fun onLost(network: Network) {
                networkOnline = isNetworkOnline(cm)
                AppLogger.w("Network lost, online=$networkOnline")
                if (!networkOnline) requeueActiveTasks()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val wasOffline = !networkOnline
                networkOnline = hasInternet
                if (wasOffline && hasInternet && repo.hasPending()) {
                    AppLogger.i("Network capabilities restored, resuming downloads")
                    start(this@DownloadService)
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess { networkCallback = cb }
            .onFailure { AppLogger.w("Network callback registration failed", it) }
    }

    private fun unregisterNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun isNetworkOnline(cm: ConnectivityManager): Boolean {
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Network dropped mid-download: requeue running tasks instead of failing them. */
    private fun requeueActiveTasks() {
        activeTaskIds.toList().forEach { id ->
            activeWorkers[id]?.cancel(true)
            repo.update(id) {
                if (it.status == TaskStatus.RUNNING) {
                    it.copy(status = TaskStatus.QUEUED, message = null, createdAt = System.currentTimeMillis())
                } else it
            }
        }
        AppLogger.w("Requeued ${activeTaskIds.size} active tasks after network loss")
    }

    companion object {
        private const val ACTION_CANCEL = "com.jmdl.CANCEL_TASK"
        private const val ACTION_PAUSE = "com.jmdl.PAUSE_TASK"
        private const val EXTRA_TASK_ID = "task_id"
        // A whole album can legitimately take much longer than 5 minutes on mobile
        // data. The 60s no-progress watchdog still catches real stalls; this outer
        // timeout is only a last-resort guard for a hung client.
        private const val DOWNLOAD_TIMEOUT_MS = 30 * 60 * 1000L
        private const val TITLE_TIMEOUT_MS = 2 * 60 * 1000L
        private const val STALLED_PROGRESS_MS = 60_000L
        private const val WATCHDOG_INTERVAL_MS = 10_000L
        // Safety cap so a forgotten release can never keep the CPU awake forever.
        private const val WAKELOCK_TIMEOUT_MS = 60 * 60 * 1000L
        private const val AUTO_RETRY_MAX = 2
        private const val AUTO_RETRY_DELAY_MS = 30_000L
        @Volatile private var lastNotifUpdate = 0L
        private const val NOTIF_UPDATE_INTERVAL = 1000L

        fun start(context: Context) {
            val i = Intent(context, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun cancelTask(context: Context, taskId: String) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun pauseTask(context: Context, taskId: String) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, taskId)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }
    }
}