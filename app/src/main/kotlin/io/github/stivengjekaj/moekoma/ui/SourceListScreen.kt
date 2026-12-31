package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import io.github.stivengjekaj.moekoma.AppContainer
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.SourceInfo
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.ui.theme.Gutter
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/** The sources of one list, such as a repository of Mihon extensions, with a button to install or remove each one. */
@Composable
fun SourceListScreen(container: AppContainer, link: SourceLink, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val library by container.model.library.collectAsState()
    val prefs by container.settings.preferences.collectAsState()
    // The list has one page.
    val list = remember { PageLoader<List<SourceInfo>, Unit> { _, _ -> null } }
    var filter by rememberSaveable { mutableStateOf("") }
    val working = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(link.id) { list.load(container.scope) { PageLoader.Page(container.sources.sources(link), null) } }
    // A passed browser check loads the list again.
    val passes by BrowserChecks.passes.collectAsState()
    LaunchedEffect(passes) { list.tryAgain() }
    val shown = list.content.orEmpty().filter { info ->
        (prefs.adult || !info.adult) && (filter.isBlank() || info.name.contains(filter, true) || info.language.contains(filter, true))
    }
    val languages = shown.map { it.language }.distinct().sortedWith(compareBy({ it != "en" }, { it }))

    SubScreen(link.name ?: link.kind?.label ?: "Sources", onBack) {
        LazyColumn(contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it }, singleLine = true,
                    placeholder = { Text("Name or language") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.accent, cursorColor = palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (list.content == null) item { PageEnd(list, "The list did not load") {} }
            for (language in languages) {
                item(key = "l:$language") {
                    Text(language.ifEmpty { "Other" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
                }
                items(shown.filter { it.language == language }, key = { "s:" + it.id }) { info ->
                    val installed = library.installed.firstOrNull { it.list == link.id && it.info.id == info.id }
                    val isOld = installed != null && installed.info.version != info.version
                    Card(padding = PaddingValues(0.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp)) {
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                                Text(info.name, style = MaterialTheme.typography.titleSmall)
                                Text(listOfNotNull((installed?.info ?: info).version.takeIf { it.isNotEmpty() }?.let { "Version $it" }, "18+".takeIf { info.adult }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                                if (isOld) Text("Version ${info.version} is available", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                            }
                            fun work(fault: String, body: suspend () -> Unit) {
                                working[info.id] = true
                                // The work goes on when the user leaves the screen.
                                container.scope.launch {
                                    try {
                                        body()
                                    } catch (e: Exception) {
                                        container.model.fault.value = "${info.name} $fault: ${e.message}"
                                    }
                                    working.remove(info.id)
                                }
                            }
                            if (working[info.id] == true) {
                                CircularProgressIndicator(color = palette.accent, modifier = Modifier.padding(12.dp).size(24.dp))
                            } else if (installed == null) {
                                TextButton(onClick = { work("did not install") { container.sources.install(info, link) } }) { Text("Install", color = palette.accent) }
                            } else {
                                if (isOld) TextButton(onClick = { work("did not update") { container.sources.update(listOf(info), link) } }) { Text("Update", color = palette.accent) }
                                TextButton(onClick = { container.sources.uninstall(installed) }) { Text("Remove", color = palette.danger) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A row of an installed source, which opens its lists. */
@Composable
fun InstalledRow(source: InstalledSource, list: String? = null, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(source.info.name, style = MaterialTheme.typography.bodyLarge)
            // Two lists can have a source with the same name, so the row names its list.
            Text(listOfNotNull(source.info.language, list).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = palette.textSecondary)
    }
}
