package com.devforgelabs.ghosttype

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small setup and test screen for the installed GhostType system keyboard. */
class MainActivity : Activity() {
    private val coral = Color.rgb(246, 108, 95)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        setContentView(createContent())
    }

    private fun createContent(): ScrollView {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(34), dp(22), dp(24))
            setBackgroundColor(Color.BLACK)
        }
        content.addView(TextView(this).apply {
            text = "GhostType"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, matchWidth(dp(44)))
        content.addView(TextView(this).apply {
            text = "The ZIP keyboard, now installed as an Android input method."
            textSize = 14f
            setTextColor(0xFFA1A1AA.toInt())
            gravity = Gravity.CENTER
        }, matchWidth(dp(48)))

        content.addView(actionButton("1  ·  Enable GhostType keyboard") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }, matchWidth(dp(50)))
        content.addView(actionButton("2  ·  Select GhostType keyboard") {
            val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            manager.showInputMethodPicker()
        }, matchWidth(dp(50)))

        content.addView(TextView(this).apply {
            text = "Tap below to test it. Once selected, GhostType will also appear in other apps whenever you focus a text field."
            textSize = 13f
            setTextColor(0xFFA1A1AA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        }, matchWidth(LinearLayout.LayoutParams.WRAP_CONTENT))

        content.addView(EditText(this).apply {
            hint = "Tap here and type with GhostType…"
            textSize = 17f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF77777F.toInt())
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundColor(0xFF18181B.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
        }, matchWidth(dp(150)))
        content.addView(TextView(this).apply {
            text = "Offline • Custom key rows • Suggestions • Auto-correction • Emoji drawer"
            textSize = 12f
            setTextColor(0xFF77777F.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }, matchWidth(LinearLayout.LayoutParams.WRAP_CONTENT))

        return ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
            addView(content, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.BLACK)
        setBackgroundColor(coral)
        setOnClickListener { action() }
    }

    private fun matchWidth(height: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        height
    ).apply { bottomMargin = dp(10) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
