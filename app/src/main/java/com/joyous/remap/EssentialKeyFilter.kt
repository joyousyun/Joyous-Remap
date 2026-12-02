package com.joyous.remap

import android.view.KeyEvent

internal object EssentialKeyFilter {
    private var callback: ((Int) -> Unit)? = null
    private var down: Int? = null

    fun matches(phone3: Boolean, keyCode: Int, scanCode: Int, selectedScan: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_UNKNOWN && (!phone3 || (scanCode > 0 && scanCode == selectedScan))

    fun begin(onCaptured: (Int) -> Unit) { down = null; callback = onCaptured }
    fun cancel() { down = null; callback = null }

    fun capture(event: KeyEvent): Boolean {
        val cb = callback ?: return false
        if (event.keyCode != KeyEvent.KEYCODE_UNKNOWN || event.scanCode <= 0) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) down = event.scanCode
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && down == event.scanCode) {
            val scan = event.scanCode
            cancel()
            cb(scan)
            return true
        }
        return false
    }
}
