import android.content.Context
import androidx.compose.runtime.Composable
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.scheduling.scheduling
import co.tracesource.sdk.scheduling.ui.MyShiftsScreen
import co.tracesource.sdk.tracesight.tracesight
import co.tracesource.sdk.tracesight.ui.TraceSightScreen
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

fun session(context: Context): Session = TraceSource(context, TraceSourceConfig("https://api.example.com/api/v1", DataMode.Test)) {
    error("Your server")
}.session(Person("hotel-12", "emp-101"))

suspend fun nextShift(session: Session) = Clock.System.now().let { session.scheduling.shifts(it, it + 28.days) }.shifts.firstOrNull()?.startsAt

@Composable
fun Screens(session: Session) {
    MyShiftsScreen(session.scheduling)
    TraceSightScreen(session.tracesight, "test-product", "Box")
}
