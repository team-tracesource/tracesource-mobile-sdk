package co.tracesource.sdk.tracesight.picture

/** What a photo has to meet. The server sets every number; the phone never does. */
public data class CameraLimits(
    val blurMinVariance: Double,
    val glareLevel: Int,
    val glareMaxShare: Double,
    val exposureMin: Int,
    val exposureMax: Int,
    val framingContrast: Int,
    val framingMinMargin: Double,
    val framingMinIou: Double,
    /** Where the item has to be. */
    val guide: Box?,
)
