package io.github.ernestit.podbridge.popup

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ernestit.podbridge.R
import io.github.ernestit.podbridge.aap.BatteryReading
import io.github.ernestit.podbridge.model.PodsRepo
import io.github.ernestit.podbridge.model.PodsState

/**
 * The card that slides up from the bottom of the screen with left, right and case
 * battery. Drawn over other apps, so it needs the "display over other apps" permission.
 */
class BatteryPopup(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private val hide = Runnable { dismiss() }

    val isShowing: Boolean get() = view != null

    /** Returns false when the card could not be put on screen. */
    fun show(state: PodsState): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            PodsRepo.log("Battery card not shown: allow \"display over other apps\" for PodBridge")
            return false
        }
        dismiss()
        val card = build(state)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.BOTTOM
        params.y = dp(24)
        params.windowAnimations = android.R.style.Animation_InputMethod
        try {
            windowManager.addView(card, params)
            view = card
            handler.postDelayed(hide, 6000)
            return true
        } catch (e: Exception) {
            PodsRepo.log("Could not show the battery card: " + e.message)
            return false
        }
    }

    fun dismiss() {
        handler.removeCallbacks(hide)
        val v = view ?: return
        view = null
        try {
            windowManager.removeView(v)
        } catch (_: Exception) {
        }
    }

    private fun build(state: PodsState): View {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val background = if (night) Color.rgb(0x24, 0x24, 0x28) else Color.WHITE
        val primary = if (night) Color.WHITE else Color.rgb(0x1B, 0x1B, 0x1F)
        val secondary = if (night) Color.rgb(0xB0, 0xB0, 0xB8) else Color.rgb(0x60, 0x60, 0x68)

        val outer = LinearLayout(context)
        outer.setPadding(dp(16), 0, dp(16), 0)

        val card = LinearLayout(context)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(24), dp(20), dp(24), dp(24))
        card.background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(background)
        }
        card.elevation = dp(8).toFloat()
        card.setOnClickListener { dismiss() }

        val title = TextView(context)
        title.text = state.deviceName ?: state.modelName ?: context.getString(R.string.app_name)
        title.textSize = 18f
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        title.setTextColor(primary)
        title.gravity = Gravity.CENTER
        card.addView(title)

        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(16), 0, 0)
        row.addView(column(context.getString(R.string.left), state.left, primary, secondary))
        row.addView(column(context.getString(R.string.right), state.right, primary, secondary))
        row.addView(column(context.getString(R.string.case_label), state.case, primary, secondary))
        card.addView(row)

        outer.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return outer
    }

    private fun column(label: String, reading: BatteryReading?, primary: Int, secondary: Int): View {
        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL

        val value = TextView(context)
        value.text = if (reading == null) "–" else reading.level.toString() + "%"
        value.textSize = 26f
        value.setTextColor(primary)
        value.gravity = Gravity.CENTER
        col.addView(value)

        val status = TextView(context)
        status.text = if (reading?.charging == true) "⚡ " + context.getString(R.string.charging) else " "
        status.textSize = 12f
        status.setTextColor(Color.rgb(0x2E, 0xA0, 0x4F))
        status.gravity = Gravity.CENTER
        col.addView(status)

        val name = TextView(context)
        name.text = label
        name.textSize = 13f
        name.setTextColor(secondary)
        name.gravity = Gravity.CENTER
        col.addView(name)

        col.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        return col
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
