package ua.svitlo.study

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/** A controlled, non-private screen for emulator projection tests. Debug variant only. */
class SampleActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply {
            gravity = Gravity.CENTER
            text = "Question Alpha"
            textSize = 34f
            setBackgroundColor(Color.WHITE)
            setTextColor(Color.BLACK)
            setOnClickListener { text = "Question Beta" }
        })
    }
}
