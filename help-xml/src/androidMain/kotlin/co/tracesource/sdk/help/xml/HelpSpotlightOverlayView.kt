package co.tracesource.sdk.help.xml

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import co.tracesource.sdk.help.HelpAnswerSource
import co.tracesource.sdk.help.HelpFeedbackEvent
import co.tracesource.sdk.help.HelpHubPresenter
import co.tracesource.sdk.help.HelpHubState
import co.tracesource.sdk.help.HelpProblem
import co.tracesource.sdk.help.HelpReportStatus
import co.tracesource.sdk.help.HelpTab
import co.tracesource.sdk.help.HelpTargetBounds

/**
 * Custom Android View attached to `activity.window.decorView` that draws:
 * - The `#111111 @ 28%` scrim with a `PorterDuff.Mode.CLEAR` rounded spotlight hole and warm peach
 *   glowing highlight ring around the active walkthrough target.
 * - The smart-positioned floating HI3 Coach Card (`Step X of Y`, progress dots, Back/Skip/Next/Done).
 * - The bottom-right floating `Help` / `Help · Walkthrough X/Y` pill button.
 * - The floating Help Hub sheet (`Guide · Walkthroughs · Report`), styled from the host Activity theme.
 */
public class HelpSpotlightOverlayView(
    context: Context,
    private val presenter: HelpHubPresenter,
) : FrameLayout(context) {

    private val palette = resolvePalette(context)
    private val density = resources.displayMetrics.density
    private val overlayLocation = IntArray(2)
    private val cutoutRect = RectF()

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(71, 0x11, 0x11, 0x11) // #111111 @ 28%
        style = Paint.Style.FILL
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val peachGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(107, 0xFD, 0xBA, 0x74)
        style = Paint.Style.STROKE
        strokeWidth = dp(8f)
    }
    private val peachRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xFB, 0x92, 0x3C)
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private var currentState: HelpHubState = HelpHubState()
    private var lastHubSignature: HubRenderSignature? = null

    private val coachCard: LinearLayout
    private val coachStepText: TextView
    private val coachDotsRow: LinearLayout
    private val coachTitleText: TextView
    private val coachBodyText: TextView
    private val coachBackButton: Button
    private val coachSkipButton: Button
    private val coachNextButton: Button

    private val helpPill: Button

    private val sheetScrim: FrameLayout
    private val sheetCard: LinearLayout
    private val tabGuideButton: Button
    private val tabWalkthroughsButton: Button
    private val tabReportButton: Button
    private val problemBanner: TextView
    private val tabBodyContainer: FrameLayout

    private var questionDraft: String = ""
    private var reportSummaryDraft: String = ""
    private var reportDetailsDraft: String = ""

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null)

        // 1. Floating Coach Card
        coachCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(palette.card, dp(16f), palette.line, dp(1f).toInt())
            elevation = dp(10f)
            setPadding(dpInt(16), dpInt(16), dpInt(16), dpInt(16))
            visibility = View.GONE
        }
        val coachHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        coachStepText = TextView(context).apply {
            setTextColor(palette.quietText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        coachDotsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        coachHeader.addView(coachStepText)
        coachHeader.addView(coachDotsRow)
        coachCard.addView(coachHeader)

        coachTitleText = TextView(context).apply {
            setTextColor(palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dpInt(8), 0, dpInt(4))
        }
        coachCard.addView(coachTitleText)

        coachBodyText = TextView(context).apply {
            setTextColor(palette.quietText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, 0, dpInt(12))
        }
        coachCard.addView(coachBodyText)

        val coachActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        coachBackButton = makeTextButton(context.getString(R.string.tracesource_help_xml_back), palette.text) {
            presenter.previousStep()
        }
        coachSkipButton = makeTextButton(context.getString(R.string.tracesource_help_xml_skip_guide), palette.quietText) {
            presenter.skipWalkthrough()
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        coachNextButton = makePrimaryButton(context.getString(R.string.tracesource_help_xml_next_step)) {
            presenter.nextStep()
        }
        coachActions.addView(coachBackButton)
        coachActions.addView(coachSkipButton)
        coachActions.addView(spacer)
        coachActions.addView(coachNextButton)
        coachCard.addView(coachActions)

        addView(
            coachCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dpInt(16)
                rightMargin = dpInt(16)
            },
        )

        // 2. Bottom-right Floating Help Pill
        helpPill = Button(context).apply {
            isAllCaps = false
            text = context.getString(R.string.tracesource_help_xml_pill)
            setTextColor(palette.onAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = roundedDrawable(palette.accent, dp(24f))
            minHeight = dpInt(48)
            minimumHeight = dpInt(48)
            setPadding(dpInt(18), dpInt(10), dpInt(18), dpInt(10))
            elevation = dp(8f)
            setOnClickListener { presenter.open() }
        }
        addView(
            helpPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dpInt(16)
                bottomMargin = dpInt(20)
            },
        )

        // 3. Floating Help Hub Sheet (Guide · Walkthroughs · Report)
        sheetScrim = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(90, 0x11, 0x11, 0x11))
            visibility = View.GONE
            setOnClickListener { presenter.close() }
        }
        sheetCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedTopDrawable(palette.background, dp(24f))
            elevation = dp(16f)
            isClickable = true
            setPadding(dpInt(16), dpInt(14), dpInt(16), dpInt(16))
        }
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(context).apply {
            text = context.getString(R.string.tracesource_help_xml_title)
            setTextColor(palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = makeTextButton(context.getString(R.string.tracesource_help_xml_close), palette.quietText) {
            presenter.close()
        }
        headerRow.addView(titleView)
        headerRow.addView(closeBtn)
        sheetCard.addView(headerRow)

        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpInt(8), 0, dpInt(10))
        }
        tabGuideButton = makeTabButton(context.getString(R.string.tracesource_help_xml_tab_guide)) {
            presenter.selectTab(HelpTab.GUIDE)
        }
        tabWalkthroughsButton = makeTabButton(context.getString(R.string.tracesource_help_xml_tab_walkthroughs)) {
            presenter.selectTab(HelpTab.WALKTHROUGHS)
        }
        tabReportButton = makeTabButton(context.getString(R.string.tracesource_help_xml_tab_report)) {
            presenter.selectTab(HelpTab.REPORT)
        }
        tabsRow.addView(tabGuideButton, tabParams(endMargin = dpInt(6)))
        tabsRow.addView(tabWalkthroughsButton, tabParams(endMargin = dpInt(6)))
        tabsRow.addView(tabReportButton, tabParams(endMargin = 0))
        sheetCard.addView(tabsRow)

        problemBanner = TextView(context).apply {
            setTextColor(palette.onNotice)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = roundedDrawable(palette.notice, dp(12f))
            setPadding(dpInt(12), dpInt(10), dpInt(12), dpInt(10))
            visibility = View.GONE
            setOnClickListener { presenter.dismissProblem() }
        }
        sheetCard.addView(
            problemBanner,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpInt(8)
            },
        )

        tabBodyContainer = FrameLayout(context)
        sheetCard.addView(
            tabBodyContainer,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f),
        )

        val sheetHeight = (resources.displayMetrics.heightPixels * 0.72f).toInt().coerceAtLeast(dpInt(360))
        sheetScrim.addView(
            sheetCard,
            LayoutParams(LayoutParams.MATCH_PARENT, sheetHeight, Gravity.BOTTOM),
        )
        addView(sheetScrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Applies the latest [HelpHubState] snapshot from [HelpHubPresenter]. */
    public fun render(state: HelpHubState) {
        currentState = state

        val active = state.activeWalkthrough
        val step = state.currentStep

        // Pill state
        helpPill.visibility = if (state.isOpen) View.GONE else View.VISIBLE
        if (active != null) {
            helpPill.text = context.getString(
                R.string.tracesource_help_xml_pill_walkthrough,
                state.currentStepIndex + 1,
                active.steps.size,
            )
            helpPill.setTextColor(palette.text)
            helpPill.background = roundedDrawable(palette.card, dp(24f), palette.line, dp(1f).toInt())
        } else {
            helpPill.text = context.getString(R.string.tracesource_help_xml_pill)
            helpPill.setTextColor(palette.onAccent)
            helpPill.background = roundedDrawable(palette.accent, dp(24f))
        }

        // Spotlight Coach Card
        if (active != null && step != null && !state.isOpen) {
            coachCard.visibility = View.VISIBLE
            val total = active.steps.size
            val isLast = state.currentStepIndex >= total - 1
            coachStepText.text = context.getString(
                R.string.tracesource_help_xml_step_of,
                state.currentStepIndex + 1,
                total,
            )
            rebuildDots(total, state.currentStepIndex)
            coachTitleText.text = step.title
            coachBodyText.text = step.body
            coachBackButton.visibility = if (state.currentStepIndex > 0) View.VISIBLE else View.GONE
            coachNextButton.text = context.getString(
                if (isLast) R.string.tracesource_help_xml_done else R.string.tracesource_help_xml_next_step,
            )
            positionCoachCard(state.activeTargetBounds)
        } else {
            coachCard.visibility = View.GONE
        }

        // Hub Sheet
        sheetScrim.visibility = if (state.isOpen) View.VISIBLE else View.GONE
        if (state.isOpen) {
            styleTab(tabGuideButton, state.activeTab == HelpTab.GUIDE)
            styleTab(tabWalkthroughsButton, state.activeTab == HelpTab.WALKTHROUGHS)
            styleTab(tabReportButton, state.activeTab == HelpTab.REPORT)

            val problemText = state.problem?.let(::problemMessage)
            if (problemText != null) {
                problemBanner.text = problemText
                problemBanner.visibility = View.VISIBLE
            } else {
                problemBanner.visibility = View.GONE
            }

            val signature = HubRenderSignature(
                tab = state.activeTab,
                turns = state.turns,
                isAsking = state.isAsking,
                walkthroughs = state.walkthroughs,
                completedIds = state.completedIds,
                reportStatus = state.reportStatus,
            )
            if (signature != lastHubSignature) {
                lastHubSignature = signature
                renderTabBody(state)
            }
        }

        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Pass touches straight through to the host Activity when neither spotlight nor sheet is open.
        val interceptScrim = currentState.isOpen || currentState.activeWalkthrough != null
        return interceptScrim || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val active = currentState.activeWalkthrough
        if (active == null || currentState.isOpen) return

        val saveCount = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        val bounds = localTargetBounds(currentState.activeTargetBounds)
        if (bounds != null) {
            val pad = dp(6f)
            val corner = dp(14f)
            cutoutRect.set(
                (bounds.left - pad).coerceAtLeast(0f),
                (bounds.top - pad).coerceAtLeast(0f),
                (bounds.right + pad).coerceAtMost(width.toFloat()),
                (bounds.bottom + pad).coerceAtMost(height.toFloat()),
            )
            canvas.drawRoundRect(cutoutRect, corner, corner, clearPaint)
            canvas.drawRoundRect(cutoutRect, corner, corner, peachGlowPaint)
            canvas.drawRoundRect(cutoutRect, corner, corner, peachRingPaint)
        }
        canvas.restoreToCount(saveCount)
    }

    private fun localTargetBounds(windowBounds: HelpTargetBounds?): HelpTargetBounds? {
        if (windowBounds == null || !windowBounds.isValid) return null
        getLocationInWindow(overlayLocation)
        return HelpTargetBounds(
            left = windowBounds.left - overlayLocation[0],
            top = windowBounds.top - overlayLocation[1],
            right = windowBounds.right - overlayLocation[0],
            bottom = windowBounds.bottom - overlayLocation[1],
        )
    }

    private fun positionCoachCard(windowBounds: HelpTargetBounds?) {
        val lp = coachCard.layoutParams as LayoutParams
        val bounds = localTargetBounds(windowBounds)
        val totalHeight = if (height > 0) height else resources.displayMetrics.heightPixels
        val estCardHeight = if (coachCard.height > 0) coachCard.height else dpInt(200)
        val clearance = dpInt(84)
        val margin = dpInt(16)
        val maxTop = (totalHeight - estCardHeight - clearance).coerceAtLeast(margin)

        val topPx = if (bounds != null) {
            val below = (bounds.bottom + dp(20f)).toInt()
            val above = (bounds.top - dp(20f) - estCardHeight).toInt()
            when {
                below + estCardHeight <= totalHeight - clearance -> below
                above >= margin -> above
                else -> below.coerceIn(margin, maxTop)
            }
        } else {
            maxTop
        }
        lp.gravity = Gravity.TOP
        lp.topMargin = topPx
        coachCard.layoutParams = lp
    }

    private fun rebuildDots(total: Int, activeIndex: Int) {
        coachDotsRow.removeAllViews()
        for (i in 0 until total) {
            val isActive = i == activeIndex
            val sizePx = dpInt(if (isActive) 8 else 6)
            val dot = View(context).apply {
                background = roundedDrawable(if (isActive) palette.accent else palette.line, sizePx / 2f)
            }
            coachDotsRow.addView(
                dot,
                LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    if (i > 0) leftMargin = dpInt(5)
                },
            )
        }
    }

    private fun renderTabBody(state: HelpHubState) {
        tabBodyContainer.removeAllViews()
        val view = when (state.activeTab) {
            HelpTab.GUIDE -> buildGuideTab(state)
            HelpTab.WALKTHROUGHS -> buildWalkthroughsTab(state)
            HelpTab.REPORT -> buildReportTab(state)
        }
        tabBodyContainer.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun buildGuideTab(state: HelpHubState): View {
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpInt(6), 0, dpInt(12))
        }

        if (state.turns.isEmpty()) {
            list.addView(
                TextView(context).apply {
                    text = context.getString(R.string.tracesource_help_xml_empty_guide)
                    setTextColor(palette.quietText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dpInt(4), 0, dpInt(12))
                },
            )
            state.walkthroughs.take(3).forEach { wt ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedDrawable(palette.card, dp(14f), palette.line, dp(1f).toInt())
                    setPadding(dpInt(14), dpInt(12), dpInt(14), dpInt(12))
                    setOnClickListener { presenter.startWalkthrough(wt) }
                }
                row.addView(
                    TextView(context).apply {
                        text = wt.title
                        setTextColor(palette.text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(typeface, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                row.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.tracesource_help_xml_start)
                        setTextColor(palette.accent)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                    },
                )
                list.addView(
                    row,
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpInt(8)
                    },
                )
            }
        } else {
            state.turns.forEach { turn ->
                val qView = TextView(context).apply {
                    text = turn.question
                    setTextColor(palette.onAccent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = roundedDrawable(palette.accent, dp(14f))
                    setPadding(dpInt(14), dpInt(10), dpInt(14), dpInt(10))
                }
                list.addView(
                    qView,
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.END
                        bottomMargin = dpInt(6)
                    },
                )

                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedDrawable(palette.card, dp(14f), palette.line, dp(1f).toInt())
                    setPadding(dpInt(14), dpInt(12), dpInt(14), dpInt(12))
                }
                card.addView(
                    TextView(context).apply {
                        text = context.getString(
                            if (turn.source == HelpAnswerSource.LOCAL_MATCH) {
                                R.string.tracesource_help_xml_source_local
                            } else {
                                R.string.tracesource_help_xml_source_remote
                            },
                        )
                        setTextColor(palette.onNotice)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        background = roundedDrawable(palette.notice, dp(10f))
                        setPadding(dpInt(8), dpInt(3), dpInt(8), dpInt(3))
                    },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpInt(8)
                    },
                )
                card.addView(
                    TextView(context).apply {
                        text = turn.answer
                        setTextColor(palette.text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    },
                )
                turn.suggestedWalkthrough?.let { wt ->
                    card.addView(
                        makePrimaryButton(context.getString(R.string.tracesource_help_xml_start_walkthrough)) {
                            presenter.startWalkthrough(wt)
                        },
                        LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dpInt(10)
                        },
                    )
                }
                if (turn.feedbackGiven == null) {
                    val fbRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    fbRow.addView(
                        makeTextButton(context.getString(R.string.tracesource_help_xml_helpful), palette.quietText) {
                            presenter.recordFeedback(HelpFeedbackEvent.HELPFUL, turn.suggestedWalkthrough?.id, turn.id)
                        },
                    )
                    fbRow.addView(
                        makeTextButton(context.getString(R.string.tracesource_help_xml_not_helpful), palette.quietText) {
                            presenter.recordFeedback(HelpFeedbackEvent.NOT_HELPFUL, turn.suggestedWalkthrough?.id, turn.id)
                        },
                    )
                    card.addView(fbRow)
                } else {
                    card.addView(
                        TextView(context).apply {
                            text = context.getString(R.string.tracesource_help_xml_thanks)
                            setTextColor(palette.quietText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dpInt(6), 0, 0)
                        },
                    )
                }
                list.addView(
                    card,
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpInt(12)
                    },
                )
            }
        }

        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpInt(8), 0, 0)
        }
        val input = EditText(context).apply {
            hint = context.getString(R.string.tracesource_help_xml_ask_hint)
            setText(questionDraft)
            setTextColor(palette.text)
            setHintTextColor(palette.quietText)
            background = roundedDrawable(palette.card, dp(12f), palette.line, dp(1f).toInt())
            setPadding(dpInt(12), dpInt(10), dpInt(12), dpInt(10))
            isSingleLine = true
        }
        val send = makePrimaryButton(context.getString(R.string.tracesource_help_xml_ask_send)) {
            val q = input.text?.toString()?.trim().orEmpty()
            if (q.isNotEmpty()) {
                questionDraft = ""
                input.setText("")
                presenter.ask(q)
            }
        }.apply {
            isEnabled = !state.isAsking
        }
        inputRow.addView(
            input,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dpInt(8) },
        )
        inputRow.addView(send)
        root.addView(inputRow)
        return root
    }

    private fun buildWalkthroughsTab(state: HelpHubState): View {
        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpInt(6), 0, dpInt(12))
        }
        if (state.walkthroughs.isEmpty()) {
            list.addView(
                TextView(context).apply {
                    text = context.getString(R.string.tracesource_help_xml_no_walkthroughs)
                    setTextColor(palette.quietText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dpInt(16), 0, dpInt(16))
                },
            )
        } else {
            state.walkthroughs.forEach { wt ->
                val done = wt.id in state.completedIds
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedDrawable(palette.card, dp(14f), palette.line, dp(1f).toInt())
                    setPadding(dpInt(14), dpInt(14), dpInt(14), dpInt(14))
                }
                val titleRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(
                    TextView(context).apply {
                        text = wt.title
                        setTextColor(palette.text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTypeface(typeface, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                if (done) {
                    titleRow.addView(
                        TextView(context).apply {
                            text = context.getString(R.string.tracesource_help_xml_completed)
                            setTextColor(palette.good)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = roundedDrawable(palette.goodTint, dp(10f))
                            setPadding(dpInt(8), dpInt(3), dpInt(8), dpInt(3))
                        },
                    )
                }
                card.addView(titleRow)
                if (wt.description.isNotBlank()) {
                    card.addView(
                        TextView(context).apply {
                            text = wt.description
                            setTextColor(palette.quietText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            setPadding(0, dpInt(4), 0, dpInt(10))
                        },
                    )
                }
                card.addView(
                    makePrimaryButton(
                        context.getString(if (done) R.string.tracesource_help_xml_replay else R.string.tracesource_help_xml_start),
                    ) { presenter.startWalkthrough(wt) },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.END
                    },
                )
                list.addView(
                    card,
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpInt(10)
                    },
                )
            }
        }
        scroll.addView(list)
        return scroll
    }

    private fun buildReportTab(state: HelpHubState): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpInt(8), 0, dpInt(8))
        }
        if (state.reportStatus == HelpReportStatus.SUBMITTED) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedDrawable(palette.goodTint, dp(14f))
                setPadding(dpInt(16), dpInt(16), dpInt(16), dpInt(16))
            }
            card.addView(
                TextView(context).apply {
                    text = context.getString(R.string.tracesource_help_xml_report_sent)
                    setTextColor(palette.good)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTypeface(typeface, Typeface.BOLD)
                },
            )
            card.addView(
                makeTextButton(context.getString(R.string.tracesource_help_xml_report_new), palette.good) {
                    reportSummaryDraft = ""
                    reportDetailsDraft = ""
                    presenter.resetReportStatus()
                },
            )
            root.addView(card)
            return root
        }

        if (state.reportStatus == HelpReportStatus.FAILED) {
            root.addView(
                TextView(context).apply {
                    text = context.getString(R.string.tracesource_help_xml_report_failed)
                    setTextColor(palette.wrong)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    background = roundedDrawable(palette.wrongTint, dp(12f))
                    setPadding(dpInt(12), dpInt(10), dpInt(12), dpInt(10))
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpInt(10)
                },
            )
        }

        val summaryInput = EditText(context).apply {
            hint = context.getString(R.string.tracesource_help_xml_report_summary_hint)
            setText(reportSummaryDraft)
            setTextColor(palette.text)
            setHintTextColor(palette.quietText)
            background = roundedDrawable(palette.card, dp(12f), palette.line, dp(1f).toInt())
            setPadding(dpInt(12), dpInt(12), dpInt(12), dpInt(12))
            isSingleLine = true
        }
        val detailsInput = EditText(context).apply {
            hint = context.getString(R.string.tracesource_help_xml_report_details_hint)
            setText(reportDetailsDraft)
            setTextColor(palette.text)
            setHintTextColor(palette.quietText)
            background = roundedDrawable(palette.card, dp(12f), palette.line, dp(1f).toInt())
            setPadding(dpInt(12), dpInt(12), dpInt(12), dpInt(12))
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        val submitButton = makePrimaryButton(context.getString(R.string.tracesource_help_xml_report_submit)) {
            val summary = summaryInput.text?.toString()?.trim().orEmpty()
            val details = detailsInput.text?.toString()?.trim().orEmpty()
            reportSummaryDraft = summary
            reportDetailsDraft = details
            if (summary.isNotEmpty()) {
                presenter.submitReport(summary, details)
            }
        }.apply {
            isEnabled = state.reportStatus != HelpReportStatus.SUBMITTING
        }

        root.addView(
            summaryInput,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpInt(10)
            },
        )
        root.addView(
            detailsInput,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpInt(14)
            },
        )
        root.addView(submitButton, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return root
    }

    private fun problemMessage(problem: HelpProblem): String = context.getString(
        when (problem) {
            HelpProblem.OFFLINE -> R.string.tracesource_help_xml_problem_offline
            HelpProblem.SERVER_ERROR -> R.string.tracesource_help_xml_problem_server
            HelpProblem.SIGNED_OUT -> R.string.tracesource_help_xml_problem_signed_out
            HelpProblem.OTHER -> R.string.tracesource_help_xml_problem_other
        },
    )

    private fun makePrimaryButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
        isAllCaps = false
        text = label
        setTextColor(palette.onAccent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        background = roundedDrawable(palette.accent, dp(24f))
        minHeight = dpInt(48)
        minimumHeight = dpInt(48)
        setPadding(dpInt(16), dpInt(10), dpInt(16), dpInt(10))
        setOnClickListener { onClick() }
    }

    private fun makeTextButton(label: String, color: Int, onClick: () -> Unit): Button = Button(context).apply {
        isAllCaps = false
        text = label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background = null
        minHeight = dpInt(48)
        minimumHeight = dpInt(48)
        setPadding(dpInt(10), dpInt(8), dpInt(10), dpInt(8))
        setOnClickListener { onClick() }
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
        isAllCaps = false
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        minHeight = dpInt(44)
        minimumHeight = dpInt(44)
        setPadding(dpInt(8), dpInt(8), dpInt(8), dpInt(8))
        setOnClickListener { onClick() }
    }

    private fun styleTab(button: Button, selected: Boolean) {
        if (selected) {
            button.setTextColor(palette.onAccent)
            button.setTypeface(null, Typeface.BOLD)
            button.background = roundedDrawable(palette.accent, dp(22f))
        } else {
            button.setTextColor(palette.text)
            button.setTypeface(null, Typeface.NORMAL)
            button.background = roundedDrawable(palette.card, dp(22f), palette.line, dp(1f).toInt())
        }
    }

    private fun tabParams(endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = endMargin }

    private fun roundedDrawable(fill: Int, radius: Float, strokeColor: Int = 0, strokeWidth: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    private fun roundedTopDrawable(fill: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        setColor(fill)
    }

    private fun dp(value: Float): Float = value * density
    private fun dpInt(value: Int): Int = (value * density).toInt()

    private data class HubRenderSignature(
        val tab: HelpTab,
        val turns: List<co.tracesource.sdk.help.HelpTurn>,
        val isAsking: Boolean,
        val walkthroughs: List<co.tracesource.sdk.help.HelpWalkthrough>,
        val completedIds: Set<String>,
        val reportStatus: HelpReportStatus,
    )

    private class Palette(
        val background: Int,
        val card: Int,
        val text: Int,
        val quietText: Int,
        val line: Int,
        val accent: Int,
        val onAccent: Int,
        val notice: Int,
        val onNotice: Int,
        val good: Int,
        val goodTint: Int,
        val wrong: Int,
        val wrongTint: Int,
    )

    private companion object {
        fun resolvePalette(context: Context): Palette {
            val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val accent = resolveColorAttr(context, android.R.attr.colorPrimary)
                ?: if (isDark) 0xFF60A5FA.toInt() else 0xFF0F766E.toInt()
            val bg = resolveColorAttr(context, android.R.attr.colorBackground)
                ?: if (isDark) 0xFF121212.toInt() else 0xFFF7F7F8.toInt()
            val card = if (isDark) 0xFF1E1E22.toInt() else 0xFFFFFFFF.toInt()
            val text = if (isDark) 0xFFF4F4F5.toInt() else 0xFF18181B.toInt()
            val quiet = if (isDark) 0xFFA1A1AA.toInt() else 0xFF52525B.toInt()
            val line = if (isDark) 0xFF3F3F46.toInt() else 0xFFE4E4E7.toInt()
            val onAccent = if (isColorLight(accent)) Color.BLACK else Color.WHITE
            return Palette(
                background = bg,
                card = card,
                text = text,
                quietText = quiet,
                line = line,
                accent = accent,
                onAccent = onAccent,
                notice = if (isDark) 0xFF4A2F10.toInt() else 0xFFFDE9D0.toInt(),
                onNotice = if (isDark) 0xFFFDE68A.toInt() else 0xFF7C2D12.toInt(),
                good = if (isDark) 0xFF86EFAC.toInt() else 0xFF15803D.toInt(),
                goodTint = if (isDark) 0xFF14351F.toInt() else 0xFFDCFCE7.toInt(),
                wrong = if (isDark) 0xFFFDA4AF.toInt() else 0xFFBE123C.toInt(),
                wrongTint = if (isDark) 0xFF4C1420.toInt() else 0xFFFFE4E6.toInt(),
            )
        }

        fun resolveColorAttr(context: Context, attr: Int): Int? {
            val typed = TypedValue()
            return if (context.theme.resolveAttribute(attr, typed, true) && typed.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
                typed.data
            } else {
                null
            }
        }

        fun isColorLight(color: Int): Boolean {
            val r = Color.red(color) / 255.0
            val g = Color.green(color) / 255.0
            val b = Color.blue(color) / 255.0
            return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.55
        }
    }
}
