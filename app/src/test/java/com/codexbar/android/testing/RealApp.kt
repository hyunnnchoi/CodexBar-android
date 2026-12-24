package com.codexbar.android.testing

import android.os.Looper
import org.robolectric.Shadows.shadowOf

/** Waits for work that the app does on background threads and finishes on the main one. */
fun waitUntil(what: String, condition: () -> Boolean) {
    repeat(250) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        Thread.sleep(20)
    }
    throw AssertionError("Timed out: $what")
}
