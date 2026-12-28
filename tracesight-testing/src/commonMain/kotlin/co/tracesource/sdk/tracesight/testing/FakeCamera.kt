package co.tracesource.sdk.tracesight.testing

import co.tracesource.sdk.tracesight.flow.CameraOpening
import co.tracesource.sdk.tracesight.flow.CameraSource
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.writeJpeg

/** A camera that looks at a drawn item. Change [item] to move it, darken it or blur it. */
public class FakeCamera(public var item: DrawnItem = DrawnItem()) : CameraSource {
    public var opening: CameraOpening = CameraOpening.Open
    public var canLock: Boolean = true

    public var isLocked: Boolean = false
        private set
    public var isOpen: Boolean = false
        private set

    /** What a preview can show. */
    public fun preview(): ByteArray = writeJpeg(item.draw(PREVIEW), QUALITY)

    override suspend fun open(): CameraOpening = opening.also { isOpen = it == CameraOpening.Open }
    override suspend fun look(size: PhotoSize): Pixels? = item.takeIf { isOpen }?.draw(size)
    override suspend fun take(): RawPhoto? = item.takeIf { isOpen }?.let { RawPhoto(writeJpeg(it.draw(DrawnItem.SIZE), QUALITY)) }
    override suspend fun lock(): Boolean = canLock.also { isLocked = it }
    override suspend fun unlock() { isLocked = false }
    override fun close() { isOpen = false; isLocked = false }

    private companion object {
        val PREVIEW = PhotoSize(800, 600)
        const val QUALITY = 92
    }
}
