package com.phoneai.convo.assist

enum class CaptureSelectionMode {
    Rectangle,
    Freeform,
}

data class CapturePoint(
    val x: Float,
    val y: Float,
)

data class CaptureSelection(
    val mode: CaptureSelectionMode,
    val points: List<CapturePoint>,
    val viewWidth: Int,
    val viewHeight: Int,
    val viewLeftOnScreen: Float,
    val viewTopOnScreen: Float,
    val screenWidth: Int,
    val screenHeight: Int,
)
