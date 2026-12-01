package com.jmdl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.jmdl.data.Task
import com.jmdl.data.TaskStatus
import com.jmdl.util.CoverCache

internal data class TaskGroup(
    val albumId: String,
    val albumTitle: String,
    val authors: List<String>,
    val tasks: List<Task>,
    val chapterCount: Int,
) {
    val isMultiChapter: Boolean get() = chapterCount > 1 || tasks.size > 1
}

internal fun buildTaskGroups(tasks: List<Task>): List<TaskGroup> {
    val grouped = LinkedHashMap<String, MutableList<Task>>()
    tasks.forEach { task ->
        grouped.getOrPut(task.jmId) { mutableListOf() }.add(task)
    }
    return grouped.map { (albumId, list) ->
        val sorted = list.sortedWith(
            compareBy<Task> { it.chapterIndex ?: Int.MAX_VALUE }
                .thenBy { it.createdAt }
        )
        val first = sorted.firstOrNull { it.chapterId == null } ?: sorted.first()
        TaskGroup(
            albumId = albumId,
            albumTitle = first.albumTitle ?: first.title ?: "JM$albumId",
            authors = first.authors,
            tasks = sorted,
            chapterCount = maxOf(
                sorted.size,
                sorted.maxOfOrNull { it.chapterCount ?: 0 } ?: 0,
            ),
        )
    }
}

@Composable
internal fun TaskGroupRow(
    group: TaskGroup,
    expanded: Boolean,
    lastViewedId: String?,
    onToggle: () -> Unit,
    onOpen: (Task) -> Unit,
    onToggleSelect: (Task) -> Unit,
    onEnterSelect: (Task) -> Unit,
    onCopyText: (String) -> Unit,
    onSearchAuthor: (String) -> Unit,
    onRequestAuthors: (Task) -> Unit,
    onRetry: (Task) -> Unit,
    onPause: (Task) -> Unit,
    onResume: (Task) -> Unit,
    onRemove: (Task) -> Unit,
    onRemoveGroup: () -> Unit,
) {
    val themeColor = LocalThemeColor.current
    val context = LocalContext.current
    val coverSource = group.tasks.firstOrNull {
        it.isChapter && it.status == TaskStatus.DONE && it.fileUri != null
    }
    val groupCoverFile = remember(coverSource?.id, coverSource?.fileUri) {
        CoverCache.getCoverFile(context, group.albumId, "_group_${coverSource?.id ?: "none"}")
    }
    var coverReady by remember(coverSource?.id, coverSource?.fileUri) {
        mutableStateOf(groupCoverFile.exists())
    }
    LaunchedEffect(coverSource?.id, coverSource?.fileUri) {
        val source = coverSource
        if (source == null) {
            coverReady = false
            return@LaunchedEffect
        }
        if (!groupCoverFile.exists()) {
            val extracted = CoverCache.extractAndCache(
                context,
                source.fileUri!!,
                group.albumId,
                "_group_${source.id}",
            )
            coverReady = extracted?.exists() == true
        } else {
            coverReady = true
        }
    }

    val done = group.tasks.count { it.status == TaskStatus.DONE }
    val running = group.tasks.count {
        it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED || it.status == TaskStatus.ZIPPING
    }
    val paused = group.tasks.count { it.status == TaskStatus.PAUSED }
    val failed = group.tasks.count { it.status == TaskStatus.FAILED }
    val totalPages = group.tasks.sumOf { it.pageCount ?: it.total }
    val donePages = group.tasks.sumOf { it.done }
    val summary = buildString {
        append("$done/${group.tasks.size} 章完成")
        if (running > 0) append(" · $running 章下载中")
        if (paused > 0) append(" · $paused 章暂停")
        if (failed > 0) append(" · $failed 章失败")
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = appCardColors(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (coverReady) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(groupCoverFile)
                            .crossfade(true)
                            .build(),
                        contentDescription = "封面",
                        modifier = Modifier
                            .size(width = 56.dp, height = 76.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(width = 56.dp, height = 76.dp)
                            .background(
                                themeColor.copy(alpha = 0.1f),
                                RoundedCornerShape(6.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "JM",
                            style = MaterialTheme.typography.labelSmall,
                            color = themeColor,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = group.albumTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = " · ${group.chapterCount}章",
                            style = MaterialTheme.typography.labelSmall,
                            color = themeColor,
                        )
                    }
                    if (group.authors.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            group.authors.take(3).forEach { author ->
                                AuthorTag(
                                    author = author,
                                    themeColor = themeColor,
                                    onSearch = onSearchAuthor,
                                    onCopy = onCopyText,
                                )
                            }
                            if (group.authors.size > 3) {
                                Text(
                                    text = "+${group.authors.size - 3}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Text(
                        text = if (totalPages > 0) "$summary · $donePages/$totalPages 页" else summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onRemoveGroup,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除整个合集",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
                TextButton(onClick = onToggle) {
                    Text(if (expanded) "收起" else "展开", color = themeColor)
                }
            }

            if (running > 0 && totalPages > 0) {
                LinearProgressIndicator(
                    progress = { donePages.toFloat() / totalPages.toFloat() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    color = themeColor,
                )
            }

            if (expanded) {
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    items(group.tasks, key = { it.id }) { task ->
                        TaskRow(
                            t = task,
                            isLastViewed = task.id == lastViewedId,
                            selectionMode = false,
                            selected = false,
                            compact = true,
                            onOpen = { onOpen(task) },
                            onToggleSelect = { onToggleSelect(task) },
                            onEnterSelect = { onEnterSelect(task) },
                            onCopyText = onCopyText,
                            onSearchAuthor = onSearchAuthor,
                            onRequestAuthors = { onRequestAuthors(task) },
                            onRetry = { onRetry(task) },
                            onPause = { onPause(task) },
                            onResume = { onResume(task) },
                            onRemove = { onRemove(task) },
                        )
                    }
                }
            }
        }
    }
}
