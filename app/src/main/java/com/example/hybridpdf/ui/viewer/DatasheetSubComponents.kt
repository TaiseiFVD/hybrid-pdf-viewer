package com.example.hybridpdf.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.hybridpdf.pdf.PdfOutlineNode
import com.example.hybridpdf.pdf.PdfSearchHit
import kotlin.math.roundToInt

/**
 * 仕様3.4-3: 目次（Outline / しおり）ツリー表示用サイドドロワー
 */
@Composable
fun OutlineTreeDrawerSheet(
    outlineNodes: List<PdfOutlineNode>,
    currentPage: Int,
    onJumpToPage: (Int) -> Unit,
    onCloseDrawer: () -> Unit
) {
    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    ModalDrawerSheet(
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.BookmarkBorder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "目次 / アウトライン",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "タップして任意の章・節へジャンプ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onCloseDrawer) {
                    Icon(Icons.Default.Close, contentDescription = "閉じる")
                }
            }

            HorizontalDivider()

            if (outlineNodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "目次情報がありません",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(outlineNodes, key = { "${it.pageIndex}_${it.title}" }) { node ->
                        OutlineNodeItemRow(
                            node = node,
                            depth = 0,
                            currentPage = currentPage,
                            expandedMap = expandedMap,
                            onJumpToPage = onJumpToPage
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OutlineNodeItemRow(
    node: PdfOutlineNode,
    depth: Int,
    currentPage: Int,
    expandedMap: MutableMap<String, Boolean>,
    onJumpToPage: (Int) -> Unit
) {
    val nodeKey = "${depth}_${node.pageIndex}_${node.title}"
    val isExpanded = expandedMap[nodeKey] ?: false
    val isCurrentSection = currentPage == node.pageIndex

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (isCurrentSection) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        Color.Transparent
                    }
                )
                .clickable { onJumpToPage(node.pageIndex) }
                .padding(
                    start = (16 + depth * 16).dp,
                    end = 12.dp,
                    top = 10.dp,
                    bottom = 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (node.children.isNotEmpty()) {
                IconButton(
                    onClick = { expandedMap[nodeKey] = !isExpanded },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "展開切替"
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = node.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isCurrentSection) FontWeight.Bold else FontWeight.Normal,
                color = if (isCurrentSection) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "P.${node.pageIndex + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (node.children.isNotEmpty() && isExpanded) {
            node.children.forEach { child ->
                OutlineNodeItemRow(
                    node = child,
                    depth = depth + 1,
                    currentPage = currentPage,
                    expandedMap = expandedMap,
                    onJumpToPage = onJumpToPage
                )
            }
        }
    }
}

/**
 * 仕様3.4-4: インクリメンタルテキスト検索バー（ピン名・型番・レジスタ名等のハイライト＆次/前へジャンプ）
 */
@Composable
fun DatasheetIncrementalSearchBar(
    query: String,
    isSearching: Boolean,
    searchResults: List<PdfSearchHit>,
    activeResultIndex: Int,
    onQueryChange: (String) -> Unit,
    onPrevHit: () -> Unit,
    onNextHit: () -> Unit,
    onCloseSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color(0xEE1E2024),
        contentColor = Color.White,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            "ピン名・型番・レジスタ名を検索 (例: VCC, GND, I2C)...",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.6f)
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = Color.White)
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(6.dp))

                IconButton(
                    onClick = onPrevHit,
                    enabled = searchResults.isNotEmpty()
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "前の一致箇所")
                }

                IconButton(
                    onClick = onNextHit,
                    enabled = searchResults.isNotEmpty()
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "次の一致箇所")
                }

                IconButton(onClick = onCloseSearch) {
                    Icon(Icons.Default.Close, contentDescription = "検索を閉じる")
                }
            }

            if (isSearching) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (query.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                val activeHit = searchResults.getOrNull(activeResultIndex)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (searchResults.isEmpty()) {
                            "一致するテキストが見つかりませんでした"
                        } else {
                            "${activeResultIndex + 1} / ${searchResults.size} 件ヒット (P.${(activeHit?.pageIndex ?: 0) + 1})"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (searchResults.isEmpty()) {
                            Color(0xFFFF8A80)
                        } else {
                            Color(0xFFFFEB3B)
                        },
                        fontWeight = FontWeight.Bold
                    )
                    if (activeHit != null) {
                        Text(
                            text = activeHit.snippet,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .weight(1f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 仕様3.4-5: リファレンス用ピン留め（フローティング小窓 / サブ画面）
 * ピン配置図や回路図ブロックを画面隅の小窓にピン留め表示し、ドラッグ移動・ピンチ拡大・スプリット切替が可能。
 */
@Composable
fun PinnedReferenceFloatingWindow(
    pinnedPageIndex: Int,
    documentUri: String,
    rotationAngle: Int,
    cacheRevision: Int,
    isSplitScreenMode: Boolean,
    onRequestRenderPage: suspend (Int) -> Bitmap?,
    onJumpToPinnedPage: (Int) -> Unit,
    onToggleSplitMode: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pinnedBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = documentUri,
        key2 = pinnedPageIndex,
        key3 = rotationAngle * 10000 + cacheRevision
    ) {
        value = onRequestRenderPage(pinnedPageIndex)
    }

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var isExpandedWindow by remember { mutableStateOf(false) }

    var pinZoom by remember(pinnedPageIndex) { mutableFloatStateOf(1f) }
    var pinPanX by remember(pinnedPageIndex) { mutableFloatStateOf(0f) }
    var pinPanY by remember(pinnedPageIndex) { mutableFloatStateOf(0f) }

    val cardWidth = if (isExpandedWindow) 310.dp else 210.dp
    val cardHeight = if (isExpandedWindow) 380.dp else 260.dp

    Card(
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xF21E2126)),
        modifier = modifier
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .size(width = cardWidth, height = cardHeight)
            .border(
                width = 1.5.dp,
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ドラッグ可能なヘッダーバー
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF2B3038))
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            dragOffsetX += dragAmount.x
                            dragOffsetY += dragAmount.y
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "ピン留め P.${pinnedPageIndex + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                // スプリットビュー（2画面分割）切替ボタン
                IconButton(
                    onClick = onToggleSplitMode,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ViewSidebar,
                        contentDescription = "スプリットビュー切替",
                        tint = if (isSplitScreenMode) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // 小窓サイズ拡大/縮小トグル
                IconButton(
                    onClick = { isExpandedWindow = !isExpandedWindow },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInFull,
                        contentDescription = "小窓サイズ切替",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }

                // ピン留め解除
                IconButton(
                    onClick = onUnpin,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "ピン留め解除",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // ピン留めページ描画領域（小窓内でも独自にピンチイン拡大・パン可能）
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
                    .background(Color.Black)
                    .pointerInput(pinnedPageIndex) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (pinZoom * zoom).coerceIn(1f, 6f)
                            pinZoom = newScale
                            if (newScale > 1.01f) {
                                val maxDx = (size.width * (newScale - 1f)) / 2f
                                val maxDy = (size.height * (newScale - 1f)) / 2f
                                pinPanX = (pinPanX + pan.x).coerceIn(-maxDx, maxDx)
                                pinPanY = (pinPanY + pan.y).coerceIn(-maxDy, maxDy)
                            } else {
                                pinPanX = 0f
                                pinPanY = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = pinnedBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Pinned Page ${pinnedPageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = pinZoom
                                scaleY = pinZoom
                                translationX = pinPanX
                                translationY = pinPanY
                            }
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        color = Color.White
                    )
                }
            }

            // 下部クイックアクションバー
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF23272E))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        pinZoom = 1f
                        pinPanX = 0f
                        pinPanY = 0f
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Text("倍率リセット", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(
                    onClick = { onJumpToPinnedPage(pinnedPageIndex) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Text("このページへ移動", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
