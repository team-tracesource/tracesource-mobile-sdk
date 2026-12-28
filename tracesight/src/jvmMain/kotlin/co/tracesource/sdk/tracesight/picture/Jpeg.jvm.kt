package co.tracesource.sdk.tracesight.picture

import co.tracesource.sdk.InternalTraceSourceApi
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

// For tests on a computer only. It does not read the turn from the photo; the phones do.

@InternalTraceSourceApi
public actual fun readUpright(photo: RawPhoto, size: PhotoSize): Pixels? {
    val read = ImageIO.read(photo.bytes.inputStream()) ?: return null
    val turn = photo.turn ?: 0
    val isSideways = turn % 180 != 0
    val middle = PhotoSize(if (isSideways) read.height else read.width, if (isSideways) read.width else read.height).middleFor(size)
    val drawn = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB)
    drawn.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        drawImage(read, AffineTransform().apply {
            translate(size.width / 2.0, size.height / 2.0)
            scale(size.width.toDouble() / middle.width, size.height.toDouble() / middle.height)
            rotate(Math.toRadians(turn.toDouble()))
            translate(-read.width / 2.0, -read.height / 2.0)
        }, null)
        dispose()
    }
    val data = ByteArray(size.width * size.height * 4)
    drawn.getRGB(0, 0, size.width, size.height, null, 0, size.width).forEachIndexed { at, rgb ->
        data[at * 4] = (rgb shr 16).toByte()
        data[at * 4 + 1] = (rgb shr 8).toByte()
        data[at * 4 + 2] = rgb.toByte()
        data[at * 4 + 3] = -1
    }
    return Pixels(data, size.width, size.height)
}

@InternalTraceSourceApi
public actual fun writeJpeg(pixels: Pixels, quality: Int): ByteArray {
    val image = BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_RGB)
    val bytes = pixels.data
    val rgb = IntArray(pixels.width * pixels.height) { at ->
        (bytes[at * 4].toInt() and 0xFF shl 16) or (bytes[at * 4 + 1].toInt() and 0xFF shl 8) or (bytes[at * 4 + 2].toInt() and 0xFF)
    }
    image.setRGB(0, 0, pixels.width, pixels.height, rgb, 0, pixels.width)
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        val how = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality / 100f }
        writer.write(null, IIOImage(image, null, null), how)
    }
    writer.dispose()
    return out.toByteArray()
}
