package co.tracesource.sdk.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.Session
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.scheduling.SchedulingClient
import co.tracesource.sdk.scheduling.SwapOffer
import co.tracesource.sdk.scheduling.scheduling
import co.tracesource.sdk.scheduling.ui.MyShiftsScreen
import co.tracesource.sdk.scheduling.ui.ShiftNames
import co.tracesource.sdk.tracesight.tracesight
import kotlinx.coroutines.launch
import java.io.IOException

/** Your own names for your own ids. */
private val names = ShiftNames(
    role = { mapOf("front-desk" to "Front desk", "night-porter" to "Night porter", "breakfast" to "Breakfast")[it] ?: it },
    site = { mapOf("stockholm-city" to "Stockholm City", "helsinki-harbour" to "Helsinki Harbour")[it] ?: it },
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                var session by remember { mutableStateOf<Session?>(null) }
                session?.let { Sample(it, onSignedOut = { session = null }) } ?: SignIn { session = it }
            }
        }
    }
}

@Composable
private fun SignIn(onSignedIn: (Session) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    Scaffold { padding ->
        Column(Modifier.padding(padding).padding(16.dp)) {
            listOf("Anna", "Noor").forEach { name ->
                TextButton(onClick = {
                    scope.launch {
                        try {
                            onSignedIn(SampleApp.signIn(context, name.lowercase()))
                        } catch (_: IOException) {
                            message = "Could not reach the server"
                        }
                    }
                }) { Text("Sign in as $name") }
            }
            message?.let { Text(it) }
        }
    }
}

/** Never drops what was not sent without asking. */
@Composable
private fun SignOutButton(session: Session, onSignedOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<SignOut.Waiting?>(null) }

    fun signOut(sendFirst: Boolean = false, delete: Boolean = false) = scope.launch {
        if (sendFirst) {
            listOf<suspend () -> Unit>({ session.scheduling.sendWaitingClocks() }, { session.tracesight.sendWaiting() }).forEach { send ->
                try {
                    send()
                } catch (_: TraceSourceException) {
                    // No connection. It still waits, so we ask again.
                }
            }
        }
        try {
            waiting = session.signOut(deleteUnsent = delete) as? SignOut.Waiting
            if (waiting == null) onSignedOut()
        } catch (_: TraceSourceException.StorageFailed) {
            // Still signed in: the person can press again.
        }
    }
    TextButton(onClick = { signOut() }) { Text("Sign out") }
    waiting?.let {
        AlertDialog(
            onDismissRequest = { waiting = null },
            title = { Text("Not sent yet") },
            text = { Text("Clock times: ${it.taps + it.refusedTaps}, photos: ${it.photos}") },
            confirmButton = { TextButton(onClick = { signOut(sendFirst = true) }) { Text("Send and sign out") } },
            dismissButton = { TextButton(onClick = { signOut(delete = true) }) { Text("Delete") } },
        )
    }
}

@Composable
private fun Sample(session: Session, onSignedOut: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
            SignOutButton(session, onSignedOut)
            SecondaryTabRow(tab) {
                listOf("My shifts", "Swaps", "Checks").forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
                }
            }
            when (tab) {
                0 -> MyShiftsScreen(session.scheduling, names = names)
                1 -> Swaps(session.scheduling)
                else -> Checks(session.tracesight)
            }
        }
    }
}

/** A screen of your own, straight on the calls. */
@Composable
private fun Swaps(scheduling: SchedulingClient) {
    val scope = rememberCoroutineScope()
    var offers by remember { mutableStateOf(emptyList<SwapOffer>()) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun run(block: suspend () -> Unit) {
        message = try {
            block()
            null
        } catch (failure: TraceSourceException) {
            if (failure is TraceSourceException.Conflict) "Someone was faster" else "Could not reach the server"
        }
    }
    LaunchedEffect(scheduling) { run { offers = scheduling.swapOffers().items } }

    LazyColumn {
        message?.let { item { Text(it, Modifier.padding(16.dp)) } }
        if (offers.isEmpty() && message == null) item { Text("No swaps", Modifier.padding(16.dp)) }
        items(offers, key = { it.requestId }) { offer ->
            ListItem(
                headlineContent = { Text("${offer.shift.day} · ${names.role(offer.shift.roleId)}") },
                supportingContent = { offer.offeredByName?.let { Text(it) } },
                trailingContent = {
                    TextButton(onClick = {
                        scope.launch {
                            run {
                                scheduling.takeSwapOffer(offer.requestId)
                                offers = scheduling.swapOffers().items
                            }
                        }
                    }) { Text("Take") }
                },
            )
        }
    }
}
