package co.tracesource.sdk.help.xml

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Switch
import android.widget.TextView
import co.tracesource.sdk.help.HelpPrivacySanitizer
import co.tracesource.sdk.help.HelpRegisteredTarget
import co.tracesource.sdk.help.HelpScreenTarget
import co.tracesource.sdk.help.HelpTargetBounds

/**
 * Traverses an Android View hierarchy to discover spotlight targets and compute their window bounds.
 *
 * Discovery rules:
 * 1. Explicit views tagged with `android:tag="ts:<id>"` (or `"ts:<id>|<label>|<section>"`) or
 *    `view.setTag(R.id.tracesource_help_target_id, id)` are always included.
 * 2. When [autoDiscover] is true, clickable views with short `contentDescription` or [Button.getText]
 *    are safely included.
 * 3. Privacy invariant: [EditText.getText] and password/email/phone input fields are NEVER read.
 */
public object HelpXmlTargetScanner {
    public const val TAG_PREFIX: String = "ts:"

    private val NON_ID_CHARS = Regex("[^A-Za-z0-9._:-]+")

    /** Scans [root] (typically `activity.window.decorView`) and returns up to 40 sanitized targets. */
    public fun scan(
        root: View,
        autoDiscover: Boolean = true,
        skipView: View? = null,
    ): List<HelpRegisteredTarget> {
        val results = ArrayList<HelpRegisteredTarget>()
        val seenIds = LinkedHashSet<String>()
        val location = IntArray(2)
        traverse(root, autoDiscover, skipView, location, seenIds, results)
        return results
    }

    /** Parses an `android:tag="ts:<id>[|<label>[|<section>]]"` attribute into structural metadata. */
    public fun parseTag(tag: Any?): ParsedTargetTag? {
        val raw = (tag as? String)?.trim() ?: return null
        if (!raw.startsWith(TAG_PREFIX)) return null
        val body = raw.removePrefix(TAG_PREFIX)
        val parts = body.split('|')
        val id = HelpPrivacySanitizer.sanitizeTargetId(parts.getOrNull(0).orEmpty()) ?: return null
        val label = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        val section = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
        return ParsedTargetTag(id = id, label = label, section = section)
    }

    private fun traverse(
        view: View,
        autoDiscover: Boolean,
        skipView: View?,
        location: IntArray,
        seenIds: MutableSet<String>,
        out: MutableList<HelpRegisteredTarget>,
    ) {
        if (out.size >= HelpPrivacySanitizer.MAX_TARGETS) return
        if (view === skipView || view is HelpSpotlightOverlayView) return
        if (view.visibility != View.VISIBLE) return

        if (view.width > 0 && view.height > 0) {
            extractTarget(view, autoDiscover)?.let { target ->
                val clean = HelpPrivacySanitizer.sanitizeTarget(target)
                if (clean != null && seenIds.add(clean.id)) {
                    view.getLocationInWindow(location)
                    val bounds = HelpTargetBounds(
                        left = location[0].toFloat(),
                        top = location[1].toFloat(),
                        right = (location[0] + view.width).toFloat(),
                        bottom = (location[1] + view.height).toFloat(),
                    )
                    if (bounds.isValid) {
                        out.add(HelpRegisteredTarget(clean, bounds))
                    }
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (out.size >= HelpPrivacySanitizer.MAX_TARGETS) break
                traverse(view.getChildAt(i), autoDiscover, skipView, location, seenIds, out)
            }
        }
    }

    private fun extractTarget(view: View, autoDiscover: Boolean): HelpScreenTarget? {
        val explicitId = (view.getTag(R.id.tracesource_help_target_id) as? String)?.trim()
        val parsedTag = parseTag(view.tag)
        val role = roleFor(view)

        if (explicitId != null || parsedTag != null) {
            val id = explicitId ?: parsedTag!!.id
            val rawLabel = (view.getTag(R.id.tracesource_help_target_label) as? String)
                ?: parsedTag?.label
                ?: safeAccessibleLabel(view)
                ?: humanizeId(id)
            val section = (view.getTag(R.id.tracesource_help_target_section) as? String)
                ?: parsedTag?.section
            return HelpScreenTarget(id = id, label = rawLabel, role = role, section = section)
        }

        if (!autoDiscover) return null
        if (!view.isClickable || !view.isEnabled) return null
        if (view is EditText || isSensitiveTextView(view)) return null

        val rawLabel = safeAccessibleLabel(view)?.trim() ?: return null
        if (rawLabel.isEmpty() || rawLabel.length > HelpPrivacySanitizer.MAX_LABEL_LENGTH) return null
        val sanitizedLabel = HelpPrivacySanitizer.sanitizeText(rawLabel)
        if (sanitizedLabel.isBlank()) return null

        val id = resourceIdName(view) ?: slugId(sanitizedLabel) ?: return null
        return HelpScreenTarget(id = id, label = sanitizedLabel, role = role)
    }

    /**
     * Reads ONLY safe structural labels (`contentDescription`, non-sensitive [Button.getText], or
     * [EditText.getHint]). NEVER reads [EditText.getText] or password/email/phone input values.
     */
    private fun safeAccessibleLabel(view: View): String? {
        val contentDesc = view.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (contentDesc != null) return contentDesc

        if (view is EditText) {
            // NEVER read EditText.text — only static hint if non-sensitive.
            if (isSensitiveTextView(view)) return null
            return view.hint?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }

        if (view is Button && !isSensitiveTextView(view)) {
            return view.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }

        return null
    }

    private fun isSensitiveTextView(view: View): Boolean {
        if (view !is TextView) return false
        val inputType = view.inputType
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_PHONE) return true
        if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true
        if (cls == InputType.TYPE_CLASS_TEXT) {
            when (variation) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
                -> return true
            }
        }
        return false
    }

    private fun roleFor(view: View): String = when (view) {
        is Switch -> "switch"
        is CheckBox -> "checkbox"
        is CompoundButton -> "toggle"
        is EditText -> "input"
        is ImageButton, is Button -> "button"
        else -> "button"
    }

    private fun resourceIdName(view: View): String? {
        if (view.id == View.NO_ID) return null
        val entry = runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull() ?: return null
        return HelpPrivacySanitizer.sanitizeTargetId(entry)
    }

    private fun slugId(label: String): String? {
        val slug = label.lowercase().replace(NON_ID_CHARS, "_").trim('_').take(56)
        if (slug.isEmpty()) return null
        return HelpPrivacySanitizer.sanitizeTargetId("auto_$slug")
    }

    private fun humanizeId(id: String): String =
        id.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercase() }

    /** Structural fields parsed from `android:tag="ts:..."`. */
    public data class ParsedTargetTag(
        public val id: String,
        public val label: String? = null,
        public val section: String? = null,
    )
}
