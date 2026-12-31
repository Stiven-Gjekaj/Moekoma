package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Size
import io.github.stivengjekaj.moekoma.data.CropBorders
import io.github.stivengjekaj.moekoma.data.RemoteImage
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette

/** A page from the network, with the headers that its server asks for, such as the password of a catalog. */
data class RemotePage(val url: String, val headers: Map<String, String> = emptyMap())

/** What shows in the place of a page that is not there yet. A page of the device loads at once, so it shows nothing. */
@Composable
fun RemoteState(file: Any, failed: Boolean, modifier: Modifier, onRetry: () -> Unit) {
    if (file !is RemotePage && file !is RemoteImage) return
    if (failed) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("The page did not load", style = MaterialTheme.typography.titleMedium)
            PillButton("Try again", onRetry)
        }
    } else {
        CircularProgressIndicator(color = LocalPalette.current.accent, modifier = modifier)
    }
}

/**
 * The image of a page at two times the long side of the screen, for the zoom. A large page keeps the memory low. In
 * the vertical reader, a page is a [strip] that fills the width of the screen. A strip of a webtoon is much taller than
 * it is wide, so its width, not its long side, sets its size, and the strip stays sharp.
 */
@Composable
fun pageRequest(file: Any, strip: Boolean = false, crop: Boolean = false): ImageRequest {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val longSide = with(density) { maxOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx() }
    val width = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val pixels = (longSide * 2).coerceAtMost(4096)
    return remember(file, pixels, width, strip, crop) {
        val builder = ImageRequest.Builder(context)
        // The crop reads the pixels of the page, so the page does not come as a hardware bitmap.
        if (crop) builder.transformations(CropBorders()).allowHardware(false)
        // Coil keeps a bitmap at 4096 pixels on each side. A strip can be taller, up to the limit of a bitmap that Android draws.
        if (strip) builder.size(Size(Dimension(width), Dimension.Undefined)).maxBitmapSize(Size(width, 16384)) else builder.size(pixels, pixels)
        if (file is RemotePage) {
            builder.data(file.url).httpHeaders(NetworkHeaders.Builder().apply { file.headers.forEach { (key, value) -> set(key, value) } }.build())
        } else {
            builder.data(file)
        }
        builder.build()
    }
}
