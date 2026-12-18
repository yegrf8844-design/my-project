package ua.svitlo.study

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputFilter
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import kotlin.math.roundToInt

object Ink {
    val bg = Color.rgb(12, 17, 27)
    val panel = Color.rgb(21, 30, 45)
    val raised = Color.rgb(34, 46, 65)
    val line = Color.rgb(51, 66, 86)
    val white = Color.rgb(242, 246, 255)
    val quiet = Color.rgb(178, 194, 215)
    val mint = Color.rgb(140, 240, 208)
    val lilac = Color.rgb(197, 182, 255)
    val bad = Color.rgb(255, 170, 170)
}

fun Context.dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
fun View.pad(h: Int, v: Int = h) = setPadding(context.dp(h),context.dp(v),context.dp(h),context.dp(v))
fun Context.round(fill: Int, radius: Int = 18, border: Int = 0) = GradientDrawable().apply {
    cornerRadius = dp(radius).toFloat()
    setColor(fill)
    if (border != 0) setStroke(dp(1), border)
}
fun Context.stack(horizontal: Boolean = false) = LinearLayout(this).apply {
    orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    if (horizontal) gravity = Gravity.CENTER_VERTICAL
}
fun <T: View> LinearLayout.put(view: T, gap: Int = 0, share: Float = 0f): T {
    val row = orientation == LinearLayout.HORIZONTAL
    val width = if (!row) -1 else if (share > 0) 0 else -2
    addView(view, LinearLayout.LayoutParams(width, -2, share).apply {
        if (row) marginStart = context.dp(gap) else topMargin = context.dp(gap)
    })
    return view
}
fun Context.label(value: String, size: Int = 15, color: Int = Ink.white, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        setLineSpacing(dp(2).toFloat(), 1f)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
fun Context.action(title: String, primary: Boolean = false, onTap: () -> Unit) =
    Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) Ink.bg else Ink.white)
        minHeight = dp(48)
        minimumHeight = dp(48)
        minWidth = dp(48)
        minimumWidth = dp(48)
        pad(10, 10)
        stateListAnimator = null
        background = RippleDrawable(ColorStateList.valueOf(0x33000000),
            round(if (primary) Ink.mint else Ink.raised, 15), null)
        setOnClickListener { onTap() }
    }
fun Context.field(hintText: String, secret: Boolean = false, multiline: Boolean = false) = EditText(this).apply {
    hint = hintText
    textSize = 16f
    setTextColor(Ink.white)
    setHintTextColor(Ink.quiet)
    background = round(Ink.bg, 13, Ink.line)
    pad(13)
    gravity = Gravity.TOP or Gravity.START
    isSingleLine = !multiline
    inputType = InputType.TYPE_CLASS_TEXT or when {
        secret -> InputType.TYPE_TEXT_VARIATION_PASSWORD
        multiline -> InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        else -> InputType.TYPE_TEXT_VARIATION_URI
    }
    if (multiline) { minLines = 3; maxLines = 6 }
    minimumHeight = dp(50)
    filters = arrayOf(InputFilter.LengthFilter(if (multiline) Protocol.LIMIT else 1024))
    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    isSaveEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
}
fun Context.card() = stack().apply { background = round(Ink.panel, 23, Ink.line); pad(18) }
fun Context.brand() = stack(true).apply {
    put(ImageView(context).apply {
        setImageResource(R.drawable.spark)
        adjustViewBounds = true
        maxWidth = context.dp(34)
        maxHeight = context.dp(34)
    })
    put(label("Світло", 24, Ink.white, true), 9, 1f)
}
fun Context.toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
