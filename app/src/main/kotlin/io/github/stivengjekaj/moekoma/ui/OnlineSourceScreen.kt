package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import io.github.stivengjekaj.moekoma.AppContainer
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SearchHit
import io.github.stivengjekaj.moekoma.core.SourceOption
import io.github.stivengjekaj.moekoma.data.RemoteImage
import io.github.stivengjekaj.moekoma.ui.theme.Gutter
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette

/** The list of one source on the screen. The route of the screen keeps it, so Back from a title shows the same list. */
class SourceListState {
    var latest by mutableStateOf(false)
    var query by mutableStateOf("")
    var searching by mutableStateOf("")
    /** The values of the filters that the user applied. Empty means the list of the source with no filters. */
    var applied by mutableStateOf<Map<String, OptionValue>>(emptyMap())
    var canLatest by mutableStateOf(false)
    val scroll = LazyGridState()
    // Many sites give one title two times, on one page or on two pages.
    val pages = PageLoader<List<OnlineSeries>, Int> { list, more -> (list + more).distinctBy { it.id }.takeIf { it.size > list.size } }
    /** The list, the search, the filters, and the count of the changes of the settings of [pages]. */
    var loaded: Any? = null
}

/** One installed source: its popular and latest lists, its search, its filters, and its settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineSourceScreen(
    container: AppContainer, installed: InstalledSource, openTitle: (TitleRoute) -> Unit, openSettings: () -> Unit, onBack: () -> Unit,
    state: SourceListState = remember { SourceListState() },
) {
    val palette = LocalPalette.current
    val scope = container.scope
    val pages = state.pages
    val searching = state.searching
    val applied = state.applied
    var filters by remember { mutableStateOf<List<SourceOption>>(emptyList()) }
    var showFilters by remember { mutableStateOf(false) }
    var hasSettings by remember { mutableStateOf(false) }
    LaunchedEffect(installed.id) {
        val source = runCatching { container.sources.load(installed) }.getOrNull() ?: return@LaunchedEffect
        filters = runCatching { source.filterOptions() }.getOrDefault(emptyList())
        hasSettings = runCatching { source.hasSettingsForm() || source.settingOptions().isNotEmpty() }.getOrDefault(false)
    }

    suspend fun answer(number: Int): PageLoader.Page<List<OnlineSeries>, Int> {
        val source = container.sources.load(installed)
        state.canLatest = source.canShowLatest
        val result = when {
            applied.isNotEmpty() -> source.browse(number, searching, applied)
            searching.isNotEmpty() -> source.search(searching, number)
            state.latest && source.canShowLatest -> source.latest(number)
            else -> source.popular(number)
        }
        return PageLoader.Page(result.items.distinctBy { it.id }, (number + 1).takeIf { result.hasMore && result.items.isNotEmpty() })
    }
    // A change of a setting can change the list of the source.
    val changes = container.sources.settingChanges.collectAsState().value[installed.id] ?: 0
    LaunchedEffect(state.latest, searching, applied, changes) {
        val list = listOf(state.latest, searching, applied, changes)
        if (state.loaded == list) return@LaunchedEffect
        state.loaded = list
        pages.load(scope) { answer(1) }
    }
    // A passed browser check asks again for the page that failed.
    val passes by BrowserChecks.passes.collectAsState()
    LaunchedEffect(passes) { pages.tryAgain() }

    SubScreen(installed.info.name, onBack, actions = {
        if (filters.isNotEmpty()) IconButton(onClick = { showFilters = true }) {
            Icon(if (applied.isEmpty()) Icons.Outlined.FilterList else Icons.Filled.FilterList, contentDescription = tr("Filters, " + if (applied.isEmpty()) "off" else "on"), tint = palette.accent)
        }
        if (hasSettings) IconButton(onClick = openSettings) { Icon(Icons.Outlined.Settings, contentDescription = tr("Source settings")) }
    }) {
        if (showFilters) {
            ModalBottomSheet(onDismissRequest = { showFilters = false }, containerColor = palette.surface) {
                FilterSheet(filters, applied) { values -> state.applied = values; showFilters = false }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp), state = state.scroll,
            contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(
                    value = state.query, onValueChange = { state.query = it; if (it.isEmpty()) state.searching = "" }, singleLine = true,
                    placeholder = { Text("Search ${installed.info.name}") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { state.searching = state.query.trim() }),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.accent, cursorColor = palette.accent),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
            if (searching.isEmpty() && applied.isEmpty() && state.canLatest) item(span = { GridItemSpan(maxLineSpan) }) {
                Chips(listOf("Popular", "Latest"), if (state.latest) 1 else 0, { state.latest = it == 1 })
            }
            if (pages.content?.isEmpty() == true) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyArt("Nothing here", if (searching.isEmpty()) "The source gave no books." else "No results for \"$searching\".")
            }
            items(pages.content.orEmpty(), key = { it.id }) { series ->
                TitleTile(series.title, null, series.cover?.let { RemoteImage.cover(installed.id, it) }) {
                    openTitle(TitleRoute(listOf(SearchHit(installed.id, series)), findOthers = true))
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { PageEnd(pages, "The source did not answer") { pages.loadMore(scope, ::answer) } }
        }
    }
}
