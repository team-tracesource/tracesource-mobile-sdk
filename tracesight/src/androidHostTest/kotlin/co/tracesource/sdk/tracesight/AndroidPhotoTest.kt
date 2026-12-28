package co.tracesource.sdk.tracesight

import androidx.exifinterface.media.ExifInterface
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.Person
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.readUpright
import co.tracesource.sdk.tracesight.picture.withoutMetadata
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.robolectric.RuntimeEnvironment

class AndroidPhotoTest : PictureTest() {
    private fun withExif(change: ExifInterface.() -> Unit): ByteArray {
        val file = File.createTempFile("photo", ".jpg").apply { writeBytes(GOOD_JPEG) }
        ExifInterface(file).apply(change).saveAttributes()
        return file.readBytes().also { file.delete() }
    }

    @Test
    fun takesOutARealPlace() {
        val bytes = withExif { setLatLong(59.33, 18.07) }
        assertNotNull(ExifInterface(bytes.inputStream()).latLong)
        assertNull(ExifInterface(assertNotNull(withoutMetadata(bytes)).inputStream()).latLong)
    }

    @Test
    fun readsTheTurnFromThePhoto() {
        val bytes = withExif { setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}") }
        val size = PhotoSize(300, 400)
        assertContentEquals(readUpright(RawPhoto(GOOD_JPEG, turn = 90), size)!!.data, readUpright(RawPhoto(bytes), size)!!.data)
    }

    @Test
    fun savesOnlyInsideTheAppAndNeverInABackup() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val sdk = TraceSource(context, TraceSourceConfig("https://api.example.com", DataMode.Test)) { error("no token") }
        sdk.session(Person("customer-1", "person-1")).tracesight.check(PRODUCT, ReadyPhoto(GOOD_JPEG)).assertWaitsFor<TraceSourceException.TokenUnavailable>()
        val saved = context.dataDir.walk().filter { it.extension == "jpg" }.toList()
        assertTrue(saved.single().startsWith(context.noBackupFilesDir))
    }
}
