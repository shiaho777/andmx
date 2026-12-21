package com.andmx.computeruse

import kotlin.math.roundToInt

internal class CaptureGeometry(val width: Int, val height: Int, val rotation: Int) {
    private val ratio = minOf(1.0, ScreenCaptor.MAX_EDGE.toDouble() / maxOf(width, height))
    val imageWidth = (width * ratio).roundToInt().coerceAtLeast(1)
    val imageHeight = (height * ratio).roundToInt().coerceAtLeast(1)

    fun screenPoint(x: Int, y: Int): Pair<Int, Int>? {
        if (x !in 0 until imageWidth || y !in 0 until imageHeight) return null
        return ((x + 0.5) * width / imageWidth).toInt() to ((y + 0.5) * height / imageHeight).toInt()
    }
}

internal class CapturedScreen(val dataUrl: String, val geometry: CaptureGeometry, val stamp: WindowStamp?)
