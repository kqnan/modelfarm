package com.example.modelfarm.monitor

import android.app.Activity
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

/** Fullscreen changes the system bars only. Android owns screen rotation. */
@Composable
internal fun Activity.videoFullscreen(autoExpand: Boolean): Pair<Boolean, (Boolean) -> Unit> {
    var manual by rememberSaveable { mutableStateOf(false) }
    var automatic by remember(autoExpand) { mutableStateOf(autoExpand) }
    DisposableEffect(manual || automatic) {
        val controller = androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        val oldBehavior = controller.systemBarsBehavior
        val active = manual || automatic
        if (active) {
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(bars)
        }
        onDispose {
            if (active) {
                controller.show(bars)
                controller.systemBarsBehavior = oldBehavior
            }
        }
    }
    return (manual || automatic) to { enter: Boolean ->
        automatic = false
        manual = enter
    }
}
