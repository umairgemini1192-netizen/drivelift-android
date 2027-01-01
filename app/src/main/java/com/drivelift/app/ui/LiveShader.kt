package com.drivelift.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

/** One AGSL program and the brush that paints with it. */
internal class LiveShader @RequiresApi(Build.VERSION_CODES.TIRAMISU) constructor(source: String) {
    private val program = RuntimeShader(source)
    val brush = ShaderBrush(program)
    val androidShader: android.graphics.Shader get() = program

    fun set(name: String, vararg values: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) program.setFloatUniform(name, values)
    }

    fun set(name: String, color: Color) = set(name, color.red, color.green, color.blue)
}

/** The program for [source], or null before Android 13 and where the phone refuses it. */
@Composable
internal fun rememberLiveShader(source: String): LiveShader? = remember(source) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { LiveShader(source) }.getOrNull() else null
}

/** Shaders need the phone's own graphics; a picture drawn in software gets the plain drawing. */
internal fun DrawScope.shadersRun(): Boolean = drawContext.canvas.nativeCanvas.isHardwareAccelerated
