package com.camerasonar.app

/**
 * Typical real-world sizes (metres) for the 80 COCO classes the detector knows.
 * Distance is estimated with the pinhole model:  distance = realSize * focalLengthPx / sizeInPixels
 * It is a monocular estimate: expect roughly +/-15-25 % for upright, fully visible objects.
 */
object ObjectSizes {
    data class Ref(val meters: Float, val useWidth: Boolean = false, val known: Boolean = true)

    private val table: Map<String, Ref> = mapOf(
        "person" to Ref(1.70f), "bicycle" to Ref(1.0f), "car" to Ref(1.8f, true), "motorcycle" to Ref(1.1f),
        "airplane" to Ref(35f, true), "bus" to Ref(2.5f, true), "train" to Ref(4.0f), "truck" to Ref(2.5f, true),
        "boat" to Ref(3.0f, true), "traffic light" to Ref(0.9f), "fire hydrant" to Ref(0.7f), "stop sign" to Ref(0.75f),
        "parking meter" to Ref(1.2f), "bench" to Ref(1.5f, true), "bird" to Ref(0.25f), "cat" to Ref(0.25f),
        "dog" to Ref(0.5f), "horse" to Ref(1.6f), "sheep" to Ref(0.8f), "cow" to Ref(1.4f), "elephant" to Ref(3.0f),
        "bear" to Ref(1.2f), "zebra" to Ref(1.4f), "giraffe" to Ref(4.5f), "backpack" to Ref(0.45f),
        "umbrella" to Ref(0.9f), "handbag" to Ref(0.3f), "tie" to Ref(0.5f), "suitcase" to Ref(0.6f),
        "frisbee" to Ref(0.27f, true), "skis" to Ref(1.7f), "snowboard" to Ref(1.5f), "sports ball" to Ref(0.22f),
        "kite" to Ref(1.0f, true), "baseball bat" to Ref(0.85f), "baseball glove" to Ref(0.25f),
        "skateboard" to Ref(0.8f, true), "surfboard" to Ref(2.0f), "tennis racket" to Ref(0.68f),
        "bottle" to Ref(0.24f), "wine glass" to Ref(0.2f), "cup" to Ref(0.10f), "fork" to Ref(0.2f),
        "knife" to Ref(0.22f), "spoon" to Ref(0.18f), "bowl" to Ref(0.15f, true), "banana" to Ref(0.19f, true),
        "apple" to Ref(0.08f), "sandwich" to Ref(0.12f, true), "orange" to Ref(0.08f), "broccoli" to Ref(0.15f),
        "carrot" to Ref(0.18f, true), "hot dog" to Ref(0.15f, true), "pizza" to Ref(0.30f, true),
        "donut" to Ref(0.10f, true), "cake" to Ref(0.25f, true), "chair" to Ref(0.9f), "couch" to Ref(2.0f, true),
        "potted plant" to Ref(0.5f), "bed" to Ref(2.0f, true), "dining table" to Ref(1.5f, true),
        "toilet" to Ref(0.7f), "tv" to Ref(0.9f, true), "laptop" to Ref(0.33f, true), "mouse" to Ref(0.10f, true),
        "remote" to Ref(0.17f), "keyboard" to Ref(0.45f, true), "cell phone" to Ref(0.15f),
        "microwave" to Ref(0.48f, true), "oven" to Ref(0.6f, true), "toaster" to Ref(0.28f, true),
        "sink" to Ref(0.55f, true), "refrigerator" to Ref(1.7f), "book" to Ref(0.23f), "clock" to Ref(0.3f),
        "vase" to Ref(0.3f), "scissors" to Ref(0.18f), "teddy bear" to Ref(0.4f), "hair drier" to Ref(0.25f),
        "toothbrush" to Ref(0.19f)
    )

    fun get(label: String): Ref = table[label.lowercase()] ?: Ref(0.5f, false, known = false)
}

/** Classes that normally stand on the ground – their box bottom can be used for a ground-plane distance estimate. */
object GroundClasses {
    private val set = setOf(
        "person", "bicycle", "car", "motorcycle", "bus", "truck", "train", "bench", "chair", "couch", "dog",
        "cat", "horse", "sheep", "cow", "elephant", "zebra", "giraffe", "bear", "fire hydrant", "suitcase",
        "potted plant", "toilet", "refrigerator", "bed"
    )
    fun contains(label: String) = label.lowercase() in set
}
