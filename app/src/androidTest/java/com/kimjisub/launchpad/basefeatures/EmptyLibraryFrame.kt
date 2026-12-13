package com.kimjisub.launchpad.basefeatures

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect

/** The saved frame, not just the semantics tree, must contain the primary action in landscape. */
internal fun emptyLibraryFrameIsVisible(frame: Bitmap, expectedSize: Pair<Int, Int>, primary: Rect): Boolean {
    if (frame.width != expectedSize.first || frame.height != expectedSize.second ||
        frame.width <= frame.height || primary.isEmpty || primary.left < 0 || primary.top < 0 ||
        primary.right > frame.width || primary.bottom > frame.height) return false
    var orange = 0
    // The label and icon are dark, so sample across the whole fill rather than its centre.
    for (row in 0 until 5) for (column in 0 until 9) {
        val x = primary.left + ((column + .5f) * primary.width() / 9).toInt()
        val y = primary.top + ((row + .5f) * primary.height() / 5).toInt()
        val pixel = frame.getPixel(x, y)
        // Accept both the sRGB brand colour and its Display P3 encoding on Samsung screenshots.
        if (Color.red(pixel) > 180 && Color.green(pixel) in 70..200 && Color.blue(pixel) < 100) orange++
    }
    return orange > 45 / 2
}
