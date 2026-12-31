package io.github.stivengjekaj.moekoma.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.stivengjekaj.moekoma.VolumeKeys
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette

/** The reader gets the volume keys and the page keys while it is open. */
@Composable
fun VolumeHandler(onKey: (forward: Boolean) -> Unit) {
    val current by rememberUpdatedState(onKey)
    DisposableEffect(Unit) {
        val handler: (Boolean) -> Unit = { current(it) }
        VolumeKeys.handler = handler
        onDispose { if (VolumeKeys.handler === handler) VolumeKeys.handler = null }
    }
}

/** The screen does not go dark while a book is open, when the user asks for it in Settings. */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** The icons of the system bars are dark on a light look and light on a dark look. The look of the device can be different. */
@Composable
fun SystemBarIcons() {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    val light = !LocalPalette.current.isDark
    DisposableEffect(light) {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
        onDispose { }
    }
}

/** The bars of the system show with the bars of the reader. */
@Composable
fun SystemBars(visible: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    DisposableEffect(visible) {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) controller.show(WindowInsetsCompat.Type.systemBars()) else controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
