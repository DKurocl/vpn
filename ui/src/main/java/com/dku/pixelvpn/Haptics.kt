package com.dku.pixelvpn

import android.view.HapticFeedbackConstants
import android.view.View

/** Android's own confirm and reject feel (no vibration permission needed). */
object Haptics {
    fun confirm(view: View) { if (Prefs.haptics(view.context)) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    fun reject(view: View) { if (Prefs.haptics(view.context)) view.performHapticFeedback(HapticFeedbackConstants.REJECT) }
    fun tick(view: View) { if (Prefs.haptics(view.context)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
}
