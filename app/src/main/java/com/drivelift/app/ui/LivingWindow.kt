package com.drivelift.app.ui

import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.function.Consumer

/**
 * Whether Android blurs what is behind a window right now. Battery Saver, a developer setting or
 * the phone itself can switch it off at any time, so it is listened to and never assumed. Where it
 * is off, a panel's glass gets denser and the screen behind it darker.
 */
@Composable
fun rememberCrossWindowBlur(): State<Boolean> {
    val context = LocalContext.current
    val windows = remember(context) { runCatching { context.getSystemService(WindowManager::class.java) }.getOrNull() }
    val blurs = remember(windows) {
        mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching { windows?.isCrossWindowBlurEnabled }.getOrNull() == true)
    }
    DisposableEffect(windows) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || windows == null) return@DisposableEffect onDispose { }
        val listener = Consumer<Boolean> { blurs.value = it }
        val listening = runCatching { windows.addCrossWindowBlurEnabledListener(context.mainExecutor, listener) }.isSuccess
        onDispose { if (listening) runCatching { windows.removeCrossWindowBlurEnabledListener(listener) } }
    }
    return blurs
}
