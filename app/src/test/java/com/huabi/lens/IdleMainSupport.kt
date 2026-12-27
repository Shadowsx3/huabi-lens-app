package com.huabi.lens

import android.os.Looper
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * Drives the main looper for [duration], stepping over Robolectric's
 * ViewRootImpl sync-barrier artifact. While an asynchronously detached
 * overlay window idles, ViewRootImpl can call unscheduleTraversals twice
 * and throw "The specified message queue synchronization barrier token has
 * not been posted or has already been removed"; that is the framework
 * double-removing its own traversal barrier, not app state. Retry the
 * remainder and let any other failure through unchanged.
 */
fun idleMainFor(duration: Duration) {
    repeat(8) {
        try {
            shadowOf(Looper.getMainLooper()).idleFor(duration)
            return
        } catch (e: IllegalStateException) {
            if (e.message?.contains("barrier token") != true) throw e
        }
    }
    shadowOf(Looper.getMainLooper()).idleFor(duration)
}
