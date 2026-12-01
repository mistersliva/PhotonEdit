package com.photon.edit.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** На ПК места много: ряд переносится на новые строки. */
@Composable
fun ChipRow(gap: Int = 8, content: @Composable RowScope.() -> Unit) =
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = if (gap == 0) 10.dp else 16.dp), Arrangement.spacedBy(gap.dp), Arrangement.spacedBy(if (gap == 0) 0.dp else 8.dp)) { content() }

class TileScope(val grid: LazyGridScope) {
    fun <T> items(items: List<T>, key: ((T) -> Any)? = null, content: @Composable (T) -> Unit) = grid.gridItems(items, key) { Box(contentAlignment = Alignment.Center) { content(it) } }
    fun <T> itemsIndexed(items: List<T>, content: @Composable (Int, T) -> Unit) = grid.gridItemsIndexed(items) { i, t -> Box(contentAlignment = Alignment.Center) { content(i, t) } }
}

@Composable
fun ColumnScope.TileList(reset: Any? = null, content: TileScope.() -> Unit) {
    val st = rememberLazyGridState()
    LaunchedEffect(reset) { st.scrollToItem(0) }
    LazyVerticalGrid(
        GridCells.Adaptive(82.dp), Modifier.weight(1f, false).heightIn(max = 620.dp), st, PaddingValues(16.dp, 2.dp, 16.dp, 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) { TileScope(this).content() }
}
