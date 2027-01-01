package co.tracesource.sdk.help.xml

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import co.tracesource.sdk.Session
import co.tracesource.sdk.help.HelpConfig
import co.tracesource.sdk.help.HelpHubPresenter
import co.tracesource.sdk.help.HelpPlatform
import co.tracesource.sdk.help.HelpTab
import co.tracesource.sdk.help.HelpTransport
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.help.HttpHelpTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * 1-line drop-in entry point for Android XML Views apps.
 *
 * Call [attach] once inside `Activity.onCreate()` after `setContentView(...)`.
 */
public object TraceSourceHelp {
    public fun attach(
        activity: Activity,
        siteKey: String,
        baseUrl: String = HelpConfig.DEFAULT_BASE_URL,
        walkthroughs: List<HelpWalkthrough> = emptyList(),
        route: String = activity.javaClass.simpleName,
        screenTitle: String = activity.title?.toString().orEmpty(),
        autoDiscover: Boolean = true,
        transport: HelpTransport? = null,
        session: Session? = null,
    ): HelpXmlHandle {
        val decorView = activity.window.decorView as ViewGroup
        val scope = CoroutineScope(SupervisorJob() + AndroidMainDispatcher)
        val config = HelpConfig(siteKey = siteKey, baseUrl = baseUrl, autoDiscover = autoDiscover)
        val presenter = HelpHubPresenter(
            config = config,
            scope = scope,
            platform = HelpPlatform.ANDROID_XML,
            initialWalkthroughs = walkthroughs,
            transport = transport ?: HttpHelpTransport(config),
            session = session,
        )
        presenter.updateScreen(route = route, screenTitle = screenTitle)

        val overlay = HelpSpotlightOverlayView(activity, presenter)
        decorView.addView(
            overlay,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        var scanning = false
        fun scanTargets() {
            if (scanning) return
            scanning = true
            try {
                val found = HelpXmlTargetScanner.scan(
                    root = decorView,
                    autoDiscover = autoDiscover,
                    skipView = overlay,
                )
                presenter.replaceTargets(found)
            } finally {
                scanning = false
            }
        }

        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { scanTargets() }
        decorView.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)

        val handle = HelpXmlHandle(
            presenter = presenter,
            overlayView = overlay,
            decorView = decorView,
            scope = scope,
            layoutListener = layoutListener,
            rescan = ::scanTargets,
        )

        overlay.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    scanTargets()
                }

                override fun onViewDetachedFromWindow(v: View) {
                    handle.detach()
                }
            },
        )

        scope.launch {
            presenter.state.collect { state -> overlay.render(state) }
        }
        scanTargets()

        return handle
    }
}

/** Live handle returned by [TraceSourceHelp.attach] for controlling or detaching the Help overlay. */
public class HelpXmlHandle internal constructor(
    public val presenter: HelpHubPresenter,
    public val overlayView: HelpSpotlightOverlayView,
    private val decorView: ViewGroup,
    private val scope: CoroutineScope,
    private val layoutListener: ViewTreeObserver.OnGlobalLayoutListener,
    private val rescan: () -> Unit,
) {
    private var detached = false

    public fun refreshTargets() {
        if (!detached) rescan()
    }

    public fun open(tab: HelpTab? = null) {
        if (!detached) {
            rescan()
            presenter.open(tab)
        }
    }

    public fun close() {
        if (!detached) presenter.close()
    }

    public fun startWalkthrough(walkthroughId: String): Boolean {
        if (detached) return false
        rescan()
        return presenter.startWalkthrough(walkthroughId)
    }

    public fun clearSession() {
        presenter.clearSession()
    }

    public fun detach() {
        if (detached) return
        detached = true
        if (decorView.viewTreeObserver.isAlive) {
            decorView.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        }
        if (overlayView.parent === decorView) {
            decorView.removeView(overlayView)
        }
        scope.cancel()
    }
}

internal object AndroidMainDispatcher : CoroutineDispatcher() {
    private val handler = Handler(Looper.getMainLooper())

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block.run()
        } else {
            handler.post(block)
        }
    }
}
