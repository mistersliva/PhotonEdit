package com.photon.edit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.itemsIndexed as rowItemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Ряд кнопок: листается вбок. На ПК вместо этого перенос строк. */
@Composable
fun ChipRow(gap: Int = 8, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (gap == 0) 10.dp else 16.dp), Arrangement.spacedBy(gap.dp), Alignment.CenterVertically, content)

class TileScope(val list: LazyListScope) {
    fun <T> items(items: List<T>, key: ((T) -> Any)? = null, content: @Composable (T) -> Unit) = list.rowItems(items, key) { content(it) }
    fun <T> itemsIndexed(items: List<T>, content: @Composable (Int, T) -> Unit) = list.rowItemsIndexed(items) { i, t -> content(i, t) }
}

/** Карточки: на телефоне ряд, на ПК сетка. reset меняется — список возвращается в начало. */
@Composable
fun ColumnScope.TileList(reset: Any? = null, content: TileScope.() -> Unit) {
    val st = rememberLazyListState()
    LaunchedEffect(reset) { st.scrollToItem(0) }
    LazyRow(state = st, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { TileScope(this).content() }
}
