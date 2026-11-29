package com.drivelift.app.feature.cockpit

import java.util.Calendar

/**
 * A fixed time of day for widget previews in tests: 09:00 today, so the preview alarm (6 h 40 min
 * later) is on the same day and its label is "Alarm 03:40 PM". Without it the label gained a weekday
 * ("Alarm Sat 01:26 AM") whenever a build ran after about 17:20, which widened the alarm chip and
 * failed layout checks on the hour, not on the code.
 */
internal fun widgetPreviewNowMs(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 9)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis
