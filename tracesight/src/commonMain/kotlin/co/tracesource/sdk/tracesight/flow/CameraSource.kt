package co.tracesource.sdk.tracesight.flow

import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RawPhoto

public enum class CameraOpening { Open, NoPermission, NoCamera }

/** A camera, as thin as it can be. Nothing here throws: what cannot be done is null or false. */
public interface CameraSource {
    /** Opens the back camera. It never asks for permission; the screen does. */
    public suspend fun open(): CameraOpening

    /** What it sees now, upright and cut to the middle like the photo will be, in exactly this [size]. */
    public suspend fun look(size: PhotoSize): Pixels?

    /** Takes a photo. It stays in memory and never reaches the gallery. */
    public suspend fun take(): RawPhoto?

    /** Holds focus and exposure as they are. False when this phone cannot. */
    public suspend fun lock(): Boolean

    public suspend fun unlock()

    public fun close()
}
