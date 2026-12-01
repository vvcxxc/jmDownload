package com.jmdl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Author chip with a long-press menu. Searching an author switches to the
 * search tab and runs the keyword query, so it can be triggered from anywhere.
 */
@Composable
internal fun AuthorTag(
    author: String,
    themeColor: Color,
    onSearch: (String) -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember(author) { mutableStateOf(false) }

    Box(modifier) {
        Box(
            modifier = Modifier
                .background(
                    color = themeColor.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(4.dp),
                )
                .pointerInput(author) {
                    detectTapGestures(onLongPress = { menuOpen = true })
                }
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = author,
                style = MaterialTheme.typography.labelSmall,
                color = themeColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text("搜索作者") },
                onClick = {
                    menuOpen = false
                    onSearch(author)
                },
            )
            DropdownMenuItem(
                text = { Text("复制作者") },
                onClick = {
                    menuOpen = false
                    onCopy(author)
                },
            )
        }
    }
}
