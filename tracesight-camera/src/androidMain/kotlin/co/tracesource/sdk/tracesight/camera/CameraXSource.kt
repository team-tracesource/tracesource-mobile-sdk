package co.tracesource.sdk.tracesight.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import co.tracesource.sdk.tracesight.flow.CameraOpening
import co.tracesource.sdk.tracesight.flow.CameraSource
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.upright
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The back camera, shown in [view]. Call [close] when the screen goes. */
public class CameraXSource(private val owner: LifecycleOwner, public val view: PreviewView) : CameraSource {
    private val context: Context = view.context.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    /** Lets go of what this camera uses, and leaves alone what the app itself shows. */
    private var unbind = {}
    private var camera: Camera? = null
    private var capture: ImageCapture? = null

    /** Someone waiting for the next frame. Other frames are let go at once. */
    private val asked = AtomicReference<Asked?>(null)
    private class Asked(val size: PhotoSize, val answer: CompletableDeferred<Pixels?>)

    // Preview, live frames and photo all have the sensor's own shape, so the middle of one is the middle of all.
    private val shape = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)).build()

    override suspend fun open(): CameraOpening = withContext(Dispatchers.Main) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return@withContext CameraOpening.NoPermission
        val found = ProcessCameraProvider.getInstance(context).result() ?: return@withContext CameraOpening.NoCamera
        val photo = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(ImageCapture.FLASH_MODE_OFF).setResolutionSelector(shape).build()
        val live = ImageAnalysis.Builder().setResolutionSelector(shape).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
        live.setAnalyzer(worker, ::answer)
        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        val preview = Preview.Builder().setResolutionSelector(shape).build().also { it.surfaceProvider = view.surfaceProvider }
        try {
            unbind()
            unbind = { found.unbind(preview, live, photo) }
            camera = found.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, live, photo)
            capture = photo
            CameraOpening.Open
        } catch (_: IllegalArgumentException) { CameraOpening.NoCamera } catch (_: IllegalStateException) { CameraOpening.NoCamera }
    }

    override suspend fun look(size: PhotoSize): Pixels? {
        val question = Asked(size, CompletableDeferred())
        asked.set(question)
        return withTimeoutOrNull(FRAME_WAIT) { question.answer.await() }
    }

    private fun answer(frame: ImageProxy) = frame.use {
        val question = asked.getAndSet(null) ?: return@use
        val bitmap = it.toBitmap()
        question.answer.complete(bitmap.upright(it.imageInfo.rotationDegrees, question.size))
        bitmap.recycle()
    }

    override suspend fun take(): RawPhoto? = suspendCancellableCoroutine { waiting ->
        val capture = capture ?: return@suspendCancellableCoroutine waiting.resume(null)
        // Into memory only: no file, no gallery, no place.
        capture.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) = image.use {
                val buffer = it.planes[0].buffer
                val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                if (waiting.isActive) waiting.resume(RawPhoto(bytes, it.imageInfo.rotationDegrees))
            }
            override fun onError(exception: ImageCaptureException) { if (waiting.isActive) waiting.resume(null) }
        })
    }

    override suspend fun lock(): Boolean = withContext(Dispatchers.Main) {
        val camera = camera ?: return@withContext false
        val middle = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
        val focus = FocusMeteringAction.Builder(middle, FocusMeteringAction.FLAG_AF).disableAutoCancel().build()
        val isHeld = camera.cameraInfo.isFocusMeteringSupported(focus) &&
            withTimeoutOrNull(LOCK_WAIT) { camera.cameraControl.startFocusAndMetering(focus).result() }?.isFocusSuccessful == true
        // Light only after focus. A phone that cannot hold light just goes on measuring it.
        if (isHeld) holdLight(camera, true)
        isHeld
    }

    override suspend fun unlock() {
        withContext(Dispatchers.Main) {
            val camera = camera ?: return@withContext
            holdLight(camera, false)
            camera.cameraControl.cancelFocusAndMetering().result()
        }
    }

    // CameraX can hold focus by itself, but exposure and white balance only through Camera2.
    @OptIn(ExperimentalCamera2Interop::class)
    private suspend fun holdLight(camera: Camera, isHeld: Boolean) {
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, isHeld)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, isHeld)
            .build()
        Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(options).result()
    }

    override fun close() {
        unbind()
        unbind = {}
        camera = null
        capture = null
        worker.shutdown()
    }

    /** Null when it failed or was cancelled. */
    private suspend fun <T> ListenableFuture<T>.result(): T? = suspendCancellableCoroutine { waiting ->
        addListener({ waiting.resume(try { get() } catch (_: ExecutionException) { null } catch (_: CancellationException) { null }) }, ContextCompat.getMainExecutor(context))
    }

    private companion object {
        val FRAME_WAIT = 2.seconds
        val LOCK_WAIT = 3.seconds
    }
}
