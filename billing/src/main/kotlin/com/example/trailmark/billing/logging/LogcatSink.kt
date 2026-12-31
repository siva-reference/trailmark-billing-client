package com.example.trailmark.billing.logging

import android.util.Log

/** Debug output. Replace it with your telemetry pipeline in release builds. */
object LogcatSink : LogSink {
    private const val TAG = "TrailmarkBilling"

    override fun write(level: Level, fields: Map<String, Any>) {
        val line = fields.entries.joinToString(" ") { (key, value) -> "$key=$value" }
        when (level) {
            Level.INFO -> Log.i(TAG, line)
            Level.WARN -> Log.w(TAG, line)
            Level.ERROR -> Log.e(TAG, line)
        }
    }
}
