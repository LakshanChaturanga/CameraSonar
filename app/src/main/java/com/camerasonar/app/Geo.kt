package com.camerasonar.app

/**
 * Camera/world geometry. Android rotation matrices (row-major 3x3) map DEVICE -> WORLD coordinates.
 * Device frame (portrait): x = right, y = up, z = out of the screen, so the back camera looks along -z.
 * A pixel offset (u right, v down, in px from the image centre) has the device-frame ray (u/f, -v/f, -1).
 */
object Geo {
    val I = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    fun mulR(r: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(
        r[0] * x + r[1] * y + r[2] * z,
        r[3] * x + r[4] * y + r[5] * z,
        r[6] * x + r[7] * y + r[8] * z
    )

    /** World -> device (multiply by the transpose). */
    fun mulRT(r: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(
        r[0] * x + r[3] * y + r[6] * z,
        r[1] * x + r[4] * y + r[7] * z,
        r[2] * x + r[5] * y + r[8] * z
    )

    /**
     * Where (in px, relative to the image centre) a static scene point that sat at the image centre
     * in orientation [from] appears under orientation [to]. Used to pre-shift boxes before matching
     * and to keep the overlay glued to the live preview while the phone is panning.
     */
    fun panShift(from: FloatArray, to: FloatArray, f: Float): FloatArray {
        val w = floatArrayOf(-from[2], -from[5], -from[8])
        val d = mulRT(to, w[0], w[1], w[2])
        if (d[2] > -0.2f) return floatArrayOf(0f, 0f)
        return floatArrayOf(-f * d[0] / d[2], f * d[1] / d[2])
    }
}
