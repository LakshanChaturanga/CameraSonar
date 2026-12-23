package com.camerasonar.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF

object ColorNamer {
    /** Average colour of the central part of the box, converted to a plain colour name. */
    fun name(bmp: Bitmap, r: RectF): String {
        val x0 = (r.left + r.width() * 0.3f).toInt().coerceIn(0, bmp.width - 1)
        val x1 = (r.right - r.width() * 0.3f).toInt().coerceIn(x0 + 1, bmp.width)
        val y0 = (r.top + r.height() * 0.3f).toInt().coerceIn(0, bmp.height - 1)
        val y1 = (r.bottom - r.height() * 0.3f).toInt().coerceIn(y0 + 1, bmp.height)
        var rs = 0L; var gs = 0L; var bs = 0L; var n = 0
        val sx = maxOf(1, (x1 - x0) / 8); val sy = maxOf(1, (y1 - y0) / 8)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = bmp.getPixel(x, y)
                rs += Color.red(p); gs += Color.green(p); bs += Color.blue(p); n++
                x += sx
            }
            y += sy
        }
        if (n == 0) return "-"
        val hsv = FloatArray(3)
        Color.RGBToHSV((rs / n).toInt(), (gs / n).toInt(), (bs / n).toInt(), hsv)
        val h = hsv[0]; val s = hsv[1]; val v = hsv[2]
        return when {
            v < 0.18f -> "Black"
            s < 0.15f -> if (v > 0.82f) "White" else "Grey"
            h < 15f || h >= 345f -> if (v < 0.45f) "Dark red" else "Red"
            h < 40f -> if (v < 0.55f) "Brown" else "Orange"
            h < 70f -> "Yellow"
            h < 165f -> "Green"
            h < 200f -> "Teal"
            h < 255f -> "Blue"
            h < 290f -> "Purple"
            else -> "Pink"
        }
    }
}
