@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package co.tracesource.sdk.tracesight.picture

import co.tracesource.sdk.InternalTraceSourceApi
import kotlin.math.PI
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextRotateCTM
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.CoreGraphics.kCGInterpolationHigh
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSMutableData
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.numberWithDouble
import platform.Foundation.numberWithInt
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.posix.memcpy

@InternalTraceSourceApi
public fun bytesOf(data: NSData): ByteArray =
    ByteArray(data.length.toInt()).also { bytes -> if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) } }

@InternalTraceSourceApi
public fun dataOf(bytes: ByteArray): NSData =
    if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }

@InternalTraceSourceApi
public actual fun readUpright(photo: RawPhoto, size: PhotoSize): Pixels? = Held().use { held ->
    val data = held.keep(CFBridgingRetain(dataOf(photo.bytes))) as CFDataRef
    val source = held.keep(CGImageSourceCreateWithData(data, null)) ?: return@use null
    val facts = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0u, null)) as? Map<*, *> ?: return@use null
    fun fact(name: String) = (facts[name] as? NSNumber)?.intValue
    val whole = PhotoSize(fact("PixelWidth") ?: return@use null, fact("PixelHeight") ?: return@use null)
    // From 5 on, the photo says that it lies on its side.
    val isSideways = photo.turn?.isSideways() ?: ((fact("Orientation") ?: 1) >= 5)
    val longest = maxOf(whole.width, whole.height) / whole.turned(isSideways).shrinkFor(size)
    val options = held.options(
        kCGImageSourceCreateThumbnailFromImageAlways to kCFBooleanTrue,
        // Turned by the photo's own word, unless the camera told us.
        kCGImageSourceCreateThumbnailWithTransform to if (photo.turn == null) kCFBooleanTrue else kCFBooleanFalse,
        kCGImageSourceThumbnailMaxPixelSize to held.keep(CFBridgingRetain(NSNumber.numberWithInt(longest))),
    )
    val image = CGImageSourceCreateThumbnailAtIndex(source, 0u, options) ?: return@use null
    try { image.upright(photo.turn ?: 0, size) } finally { CGImageRelease(image) }
}

private fun CGImageRef.upright(turn: Int, size: PhotoSize): Pixels? {
    val width = CGImageGetWidth(this).toInt()
    val height = CGImageGetHeight(this).toInt()
    val middle = PhotoSize(width, height).turned(turn.isSideways()).middleFor(size)
    val bytes = ByteArray(size.width * size.height * 4)
    val isDrawn = onCanvas(bytes, size) { canvas ->
        CGContextSetInterpolationQuality(canvas, kCGInterpolationHigh)
        CGContextTranslateCTM(canvas, size.width / 2.0, size.height / 2.0)
        CGContextScaleCTM(canvas, size.width.toDouble() / middle.width, size.height.toDouble() / middle.height)
        // This canvas counts from the bottom, so clockwise is minus.
        CGContextRotateCTM(canvas, -turn * PI / 180)
        CGContextDrawImage(canvas, CGRectMake(-width / 2.0, -height / 2.0, width.toDouble(), height.toDouble()), this)
        true
    }
    return if (isDrawn == true) Pixels(bytes, size.width, size.height) else null
}

@InternalTraceSourceApi
public actual fun writeJpeg(pixels: Pixels, quality: Int): ByteArray {
    val out = NSMutableData()
    Held().use { held ->
        val image = onCanvas(pixels.data, pixels.size) { CGBitmapContextCreateImage(it) } ?: return@use
        val to = held.keep(CFBridgingRetain(out)) as CFMutableDataRef
        val type = held.keep(CFBridgingRetain("public.jpeg")) as CFStringRef
        val writer = held.keep(CGImageDestinationCreateWithData(to, type, 1u, null))
        val share = held.keep(CFBridgingRetain(NSNumber.numberWithDouble(quality / 100.0)))
        CGImageDestinationAddImage(writer, image, held.options(kCGImageDestinationLossyCompressionQuality to share))
        CGImageDestinationFinalize(writer)
        CGImageRelease(image)
    }
    return bytesOf(out)
}

/** RGBA in sRGB, straight onto [bytes]. */
private fun <T> onCanvas(bytes: ByteArray, size: PhotoSize, use: (CGContextRef) -> T): T? = bytes.usePinned { pinned ->
    val colours = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
    val canvas = CGBitmapContextCreate(
        pinned.addressOf(0), size.width.toULong(), size.height.toULong(), 8u, (size.width * 4).toULong(), colours,
        CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
    )
    try { canvas?.let(use) } finally { CGContextRelease(canvas); CGColorSpaceRelease(colours) }
}

/** Core Foundation objects to let go of at the end. */
private class Held {
    private val refs = mutableListOf<CFTypeRef>()

    fun <T : CFTypeRef> keep(ref: T?): T? = ref?.also(refs::add)

    fun options(vararg entries: Pair<CFStringRef?, CFTypeRef?>): CFDictionaryRef? {
        val dictionary = keep(CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr))
        entries.forEach { (key, value) -> CFDictionarySetValue(dictionary, key, value) }
        return dictionary
    }

    fun <T> use(block: (Held) -> T): T = try { block(this) } finally { refs.asReversed().forEach(::CFRelease) }
}
