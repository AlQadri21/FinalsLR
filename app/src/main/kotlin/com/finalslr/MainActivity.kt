package com.finals.lr

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(
            TextView(this).apply {
                text = "FinalsLR setup foundation"
                textSize = 20f
                setPadding(32, 32, 32, 32)
            },
        )
    }
}
