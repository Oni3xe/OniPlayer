package com.oni3xe.oniplayer.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Scroll positions of the app's lists, kept above the pager. A pager page (and a Library sub-tab) is disposed when
 * the user leaves it, so a `rememberLazyListState` inside it forgets where the list was; the next open starts at the
 * top and lays the list out again from there. States held here outlive the page, so a list comes back where it was.
 */
class ListScrollStates {
    private val states = HashMap<String, LazyListState>()
    fun get(key: String): LazyListState = states.getOrPut(key) { LazyListState() }
}

val LocalListScrolls = staticCompositionLocalOf { ListScrollStates() }

/** The kept scroll state for [key]. */
@Composable
fun keptListState(key: String): LazyListState = LocalListScrolls.current.get(key)
