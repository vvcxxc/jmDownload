package com.jmdl.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.jmdl.engine.JmEngine
import com.jmdl.data.Task
import com.jmdl.data.TaskStatus
import com.jmdl.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

enum class SearchMode { JM_ID, KEYWORD }

data class SearchResultItem(
    val id: String,
    val title: String?,
    val authors: List<String>?,
    val image: String?,
    val pageCount: Int = 0,
    val chapterCount: Int = 0,
)

internal data class SearchTaskState(
    val hasTask: Boolean,
    val hasActive: Boolean,
    val hasDone: Boolean,
    val hasFailed: Boolean,
)

internal fun searchTaskStateFor(statuses: List<TaskStatus>): SearchTaskState =
    SearchTaskState(
        hasTask = statuses.isNotEmpty(),
        hasActive = statuses.any {
            it == TaskStatus.QUEUED || it == TaskStatus.RUNNING ||
                it == TaskStatus.ZIPPING || it == TaskStatus.PAUSED
        },
        hasDone = statuses.any { it == TaskStatus.DONE },
        hasFailed = statuses.any { it == TaskStatus.FAILED },
    )

@Composable
fun SearchScreen(
    vm: TaskViewModel,
    snackbar: (String) -> Unit,
    searchRequest: String?,
    onSearchRequestConsumed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val themeColor = LocalThemeColor.current
    val context = LocalContext.current

    var searchInput by remember { mutableStateOf("") }
    var lastQuery by remember { mutableStateOf("") }
    var addingIds by remember { mutableStateOf(setOf<String>()) }
    var searchMode by remember { mutableStateOf(SearchMode.KEYWORD) }
    var isSearching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var hasSearched by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var totalPages by remember { mutableIntStateOf(1) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val taskStateById = remember(tasks) {
        tasks.groupBy { it.jmId }.mapValues { (_, list) ->
            searchTaskStateFor(list.map { it.status })
        }
    }
    val albumSummaries = remember { mutableStateMapOf<String, JmEngine.AlbumSummary>() }
    val albumSummaryGate = remember { Semaphore(3) }

    fun requestAlbumSummary(item: SearchResultItem) {
        if (albumSummaries.containsKey(item.id)) return
        if (item.pageCount > 0 && item.chapterCount > 0) return
        scope.launch {
            albumSummaryGate.withPermit {
                val summary = withContext(Dispatchers.IO) {
                    JmEngine.getAlbumSummary(item.id)
                }
                if (summary.pageCount > 0 || summary.chapterCount > 0) {
                    albumSummaries[item.id] = summary
                }
            }
        }
    }

    fun copySearchText(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("text", text))
        snackbar("已复制")
    }

    fun performSearch(page: Int = 1, forcedQuery: String? = null) {
        // The input is cleared after results arrive, so page 2+ must reuse the last query.
        val query = forcedQuery?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (page == 1) searchInput.trim() else lastQuery
        if (query.isBlank()) return
        if (searchMode == SearchMode.JM_ID && !query.all { it.isDigit() }) {
            searchError = "JM号必须为纯数字"
            hasSearched = true
            results = emptyList()
            return
        }
        lastQuery = query
        focus.clearFocus()
        isSearching = true
        searchError = null
        if (page == 1) {
            results = emptyList()
            hasSearched = true
        }
        searchJob?.cancel()
        searchJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when (searchMode) {
                        SearchMode.JM_ID -> {
                            val album = JmEngine.searchByAlbum(query)
                            var imageUrl = album.image
                            if (imageUrl.isNullOrBlank()) {
                                try {
                                    val searchPage = JmEngine.searchByKeyword(query, 1)
                                    imageUrl = searchPage.content.firstOrNull { it.id == query }?.image
                                    AppLogger.i("Search JM_ID: cover fallback from keyword search: $imageUrl")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    AppLogger.w("Search JM_ID: cover fallback failed: ${e.message}")
                                }
                            }
                            if (imageUrl.isNullOrBlank()) {
                                imageUrl = album.images.firstOrNull()?.url
                                AppLogger.i("Search JM_ID: cover fallback from first page image: $imageUrl")
                            }
                            if (imageUrl.isNullOrBlank()) {
                                imageUrl = JmEngine.getAlbumCoverUrl(query, "_3x4")
                                AppLogger.i("Search JM_ID: cover fallback from library cover URL: $imageUrl")
                            }
                            val item = SearchResultItem(
                                id = query,
                                title = album.title,
                                authors = album.authors,
                                image = imageUrl,
                                pageCount = album.pageCount,
                                chapterCount = album.photoMetas.size,
                            )
                            AppLogger.i("Search JM_ID: id=$query title=${album.title} cover=$imageUrl pages=${album.pageCount}")
                            withContext(Dispatchers.Main) {
                                results = listOf(item)
                                currentPage = 1
                                totalPages = 1
                                if (searchInput.trim() == query) searchInput = ""
                            }
                        }
                        SearchMode.KEYWORD -> {
                            val pageResult = JmEngine.searchByKeyword(query, page)
                            val items = pageResult.content.map { meta ->
                                SearchResultItem(
                                    id = meta.id,
                                    title = meta.title,
                                    authors = meta.authors,
                                    image = meta.image.takeUnless { it.isNullOrBlank() }
                                        ?: JmEngine.getAlbumCoverUrl(meta.id, "_3x4")
                                )
                            }
                            AppLogger.i("Search KEYWORD: '$query' page=$page -> ${items.size} results, totalPages=${pageResult.totalPages}")
                            items.forEach { meta ->
                                AppLogger.i("  item: id=${meta.id} title=${meta.title} cover=${meta.image}")
                            }
                            withContext(Dispatchers.Main) {
                                results = if (pageResult.currentPage == 1) items else results + items
                                currentPage = pageResult.currentPage
                                totalPages = pageResult.totalPages
                                if (page == 1 && items.isNotEmpty() && searchInput.trim() == query) {
                                    searchInput = ""
                                }
                            }
                        }
                    }
                }
                isSearching = false
            } catch (e: CancellationException) {
                // A newer search or leaving the screen cancelled this one; the new
                // request owns isSearching now.
                throw e
            } catch (e: Exception) {
                searchError = e.message ?: "搜索失败"
                if (searchMode == SearchMode.JM_ID) {
                    results = emptyList()
                }
                isSearching = false
            }
        }
    }

    LaunchedEffect(searchRequest) {
        val query = searchRequest?.trim().orEmpty()
        if (query.isNotEmpty()) {
            searchMode = SearchMode.KEYWORD
            searchInput = query
            selectionMode = false
            selectedIds = emptySet()
            performSearch(page = 1, forcedQuery = query)
            onSearchRequestConsumed()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        Spacer(Modifier.height(12.dp))

        Card(
            Modifier.fillMaxWidth(),
            colors = appCardColors()
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = searchMode == SearchMode.KEYWORD,
                        onClick = {
                            searchMode = SearchMode.KEYWORD
                            results = emptyList()
                            searchError = null
                            hasSearched = false
                            lastQuery = ""
                            selectionMode = false
                            selectedIds = emptySet()
                        },
                        label = { Text("标题·作者") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = themeColor.copy(alpha = 0.2f),
                            selectedLabelColor = themeColor
                        )
                    )
                    FilterChip(
                        selected = searchMode == SearchMode.JM_ID,
                        onClick = {
                            searchMode = SearchMode.JM_ID
                            results = emptyList()
                            searchError = null
                            hasSearched = false
                            lastQuery = ""
                            selectionMode = false
                            selectedIds = emptySet()
                        },
                        label = { Text("JM号") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = themeColor.copy(alpha = 0.2f),
                            selectedLabelColor = themeColor
                        )
                    )
                    Spacer(Modifier.weight(1f))
                    if (results.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                selectionMode = !selectionMode
                                if (!selectionMode) selectedIds = emptySet()
                            },
                        ) {
                            Text(if (selectionMode) "取消" else "选择", color = themeColor)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchInput,
                        onValueChange = { searchInput = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                if (searchMode == SearchMode.JM_ID) "输入JM号" else "输入标题或作者关键词",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                        },
                        singleLine = true,
                        trailingIcon = {
                            if (searchInput.isNotEmpty()) {
                                IconButton(onClick = { searchInput = "" }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "清空搜索",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { performSearch(1) }),
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = { performSearch(1) },
                        enabled = searchInput.isNotBlank() && !isSearching
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "搜索",
                            tint = if (searchInput.isNotBlank()) themeColor else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (selectionMode && results.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = themeColor.copy(alpha = 0.15f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            selectionMode = false
                            selectedIds = emptySet()
                        }) {
                            Text("取消")
                        }
                        Text(
                            "已选 ${selectedIds.size}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = themeColor
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            selectedIds = if (selectedIds.size == results.filter { it.title != null }.size)
                                emptySet()
                            else
                                results.filter { it.title != null }.map { it.id }.toSet()
                        }) {
                            Text(if (selectedIds.size == results.filter { it.title != null }.size) "取消全选" else "全选")
                        }
                        Button(
                            onClick = {
                                val toAdd = results.filter { it.id in selectedIds && it.title != null }
                                val ids = toAdd.map { it.id }.toSet()
                                AppLogger.i("Batch download: ${toAdd.size} items selected, ids=$ids")
                                addingIds = addingIds + ids
                                scope.launch {
                                    try {
                                        var added = 0
                                        var skipped = 0
                                        toAdd.forEach { item ->
                                            val err = vm.addTask(item.id)
                                            if (err == null) { added++; AppLogger.i("  added: id=${item.id}") }
                                            else { skipped++; AppLogger.w("  skip: id=${item.id} err=$err") }
                                        }
                                        val msg = buildString {
                                            if (added > 0) append("已加入 $added 个到下载列表")
                                            if (skipped > 0) {
                                                if (added > 0) append("，")
                                                append("$skipped 个已在列表中")
                                            }
                                        }
                                        if (msg.isNotEmpty()) snackbar(msg)
                                        selectionMode = false
                                        selectedIds = emptySet()
                                    } finally {
                                        addingIds = addingIds - ids
                                    }
                                }
                            },
                            enabled = selectedIds.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = themeColor),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                            Text("加入下载")
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (isSearching && results.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = themeColor)
            }
        } else if (searchError != null && results.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        searchError!!,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        } else if (hasSearched && results.isEmpty() && !isSearching) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "未找到结果",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (results.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(results.filter { it.title != null }, key = { it.id }) { item ->
                    val summary = albumSummaries[item.id]
                    SearchResultRow(
                        item = item,
                        selectionMode = selectionMode,
                        isSelected = item.id in selectedIds,
                        taskState = taskStateById[item.id],
                        pageCount = summary?.pageCount ?: item.pageCount,
                        chapterCount = summary?.chapterCount ?: item.chapterCount,
                        isAdding = item.id in addingIds,
                        themeColor = themeColor,
                        onRequestAlbumSummary = { requestAlbumSummary(item) },
                        onCopyText = ::copySearchText,
                        onSearchAuthor = { author ->
                            searchMode = SearchMode.KEYWORD
                            searchInput = author
                            selectionMode = false
                            selectedIds = emptySet()
                            performSearch(page = 1, forcedQuery = author)
                        },
                        onToggleSelect = {
                            selectedIds = if (item.id in selectedIds)
                                selectedIds - item.id
                            else
                                selectedIds + item.id
                        },
                        onEnterSelect = {
                            selectionMode = true
                            selectedIds = selectedIds + item.id
                        },
                        onCancel = {
                            val cancelled = vm.cancelActiveTasks(item.id)
                            snackbar(
                                if (cancelled > 0) "JM${item.id} 已取消未完成章节"
                                else "JM${item.id} 任务状态已变化"
                            )
                        },
                        onDownload = {
                            val wasFailed = taskStateById[item.id]?.hasFailed == true
                            AppLogger.i("Single download from search: id=${item.id} wasFailed=$wasFailed")
                            addingIds = addingIds + item.id
                            scope.launch {
                                try {
                                    val err: String? = vm.addTask(item.id)
                                    if (err == null) {
                                        snackbar(if (wasFailed) "JM${item.id} 已重新加入下载列表" else "JM${item.id} 已加入下载列表")
                                    } else {
                                        AppLogger.w("Single download failed: id=${item.id} err=$err")
                                        snackbar(err)
                                    }
                                } finally {
                                    addingIds = addingIds - item.id
                                }
                            }
                        }
                    )
                }

                if (searchMode == SearchMode.KEYWORD && currentPage < totalPages) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSearching) {
                                CircularProgressIndicator(
                                    color = themeColor,
                                    modifier = Modifier.padding(16.dp)
                                )
                            } else {
                                TextButton(onClick = { performSearch(currentPage + 1) }) {
                                    Text("加载更多 (${currentPage}/${totalPages})")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResultRow(
    item: SearchResultItem,
    selectionMode: Boolean,
    isSelected: Boolean,
    taskState: SearchTaskState?,
    pageCount: Int,
    chapterCount: Int,
    isAdding: Boolean,
    themeColor: Color,
    onRequestAlbumSummary: () -> Unit,
    onCopyText: (String) -> Unit,
    onSearchAuthor: (String) -> Unit,
    onToggleSelect: () -> Unit,
    onEnterSelect: () -> Unit,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    val hasActive = taskState?.hasActive == true
    val hasDone = taskState?.hasDone == true
    val failedOnly = taskState != null && !hasActive && !hasDone && taskState.hasFailed
    val joined = hasDone && !hasActive
    val busy = isAdding
    var showPreview by remember(item.id) { mutableStateOf(false) }
    val coverUrls = remember(item.id, item.image) {
        val generated = runCatching {
            JmEngine.getAlbumCoverCandidates(item.id, "_3x4")
        }.getOrDefault(emptyList())
        (listOfNotNull(item.image?.takeIf { it.isNotBlank() }) + generated).distinct()
    }
    var coverIndex by remember(item.id, item.image) { mutableIntStateOf(0) }
    var coverFailed by remember(item.id, item.image) { mutableStateOf(false) }
    val coverUrl = if (coverFailed) null else coverUrls.getOrNull(coverIndex)

    LaunchedEffect(item.id, pageCount, chapterCount) {
        if (pageCount <= 0 && chapterCount <= 1) onRequestAlbumSummary()
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() },
                onLongClick = { if (!selectionMode) onEnterSelect() },
            ),
        colors = appCardColors()
    ) {
        Box {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectionMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelect() },
                        colors = CheckboxDefaults.colors(checkedColor = themeColor),
                    )
                    Spacer(Modifier.width(4.dp))
                }

                if (!coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(coverUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = "封面",
                        onError = {
                            if (coverIndex < coverUrls.lastIndex) {
                                AppLogger.w(
                                    "Search cover failed id=${item.id} url=$coverUrl, trying mirror ${coverIndex + 2}/${coverUrls.size}"
                                )
                                coverIndex++
                            } else {
                                AppLogger.w("Search cover failed id=${item.id}, all mirrors exhausted")
                                coverFailed = true
                            }
                        },
                        modifier = Modifier
                            .size(width = 64.dp, height = 88.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showPreview = true },
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(10.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(width = 64.dp, height = 88.dp)
                            .background(themeColor.copy(alpha = 0.1f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("JM", style = MaterialTheme.typography.labelSmall, color = themeColor)
                    }
                    Spacer(Modifier.width(10.dp))
                }

                Column(modifier = Modifier.weight(1f).padding(bottom = if (!selectionMode) 32.dp else 0.dp)) {
                    val displayTitle = when {
                        item.title.isNullOrBlank() -> "JM${item.id}"
                        item.id.all { it.isDigit() } -> "JM${item.id} ${item.title}"
                        else -> "${item.title} · ${item.id}"
                    }
                    val copyTitle = item.title?.takeIf { it.isNotBlank() } ?: "JM${item.id}"
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.pointerInput(copyTitle) {
                            detectTapGestures(onLongPress = { onCopyText(copyTitle) })
                        },
                    )

                    if (!item.authors.isNullOrEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            item.authors.take(3).forEach { author ->
                                AuthorTag(
                                    author = author,
                                    themeColor = themeColor,
                                    onSearch = onSearchAuthor,
                                    onCopy = onCopyText,
                                )
                            }
                            if (item.authors.size > 3) {
                                Text(
                                    text = "+${item.authors.size - 3}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    val metaText = when {
                        chapterCount > 1 && pageCount > 0 -> "多章节 · ${chapterCount}章 · ${pageCount}页"
                        chapterCount > 1 -> "多章节 · ${chapterCount}章"
                        pageCount > 0 -> "${pageCount}页"
                        else -> null
                    }
                    if (metaText != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = metaText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!selectionMode) {
                Button(
                    onClick = {
                        when {
                            busy || joined -> Unit
                            hasActive -> {
                                AppLogger.i("Cancel from search: id=${item.id} title=${item.title}")
                                onCancel()
                            }
                            else -> {
                                AppLogger.i("Download from search: id=${item.id} title=${item.title} failed=$failedOnly")
                                onDownload()
                            }
                        }
                    },
                    enabled = !busy && !joined,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            hasActive -> MaterialTheme.colorScheme.error
                            joined -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            else -> themeColor
                        },
                        contentColor = when {
                            hasActive -> MaterialTheme.colorScheme.onError
                            joined -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> Color.White
                        },
                        disabledContainerColor = when {
                            busy -> themeColor.copy(alpha = 0.55f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        },
                        disabledContentColor = when {
                            busy -> Color.White
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 8.dp),
                ) {
                    when {
                        busy -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("加入中…", style = MaterialTheme.typography.labelSmall)
                        }
                        hasActive -> {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("取消", style = MaterialTheme.typography.labelSmall)
                        }
                        failedOnly -> {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("重试", style = MaterialTheme.typography.labelSmall)
                        }
                        joined -> Text("已加入", style = MaterialTheme.typography.labelSmall)
                        else -> {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("下载", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    if (showPreview && !coverUrl.isNullOrBlank()) {
        Dialog(
            onDismissRequest = { showPreview = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { showPreview = false },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(coverUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}