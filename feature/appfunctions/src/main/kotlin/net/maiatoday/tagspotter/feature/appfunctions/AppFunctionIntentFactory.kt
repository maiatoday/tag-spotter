package net.maiatoday.tagspotter.feature.appfunctions

import android.app.PendingIntent

/**
 * Factory for creating [PendingIntent] UI handoffs into the TagSpotter Android app.
 */
interface AppFunctionIntentFactory {
    /**
     * Creates a [PendingIntent] that opens TagSpotter directly to the detail view for [spotUuid].
     */
    fun createOpenSpotIntent(spotUuid: String): PendingIntent

    /**
     * Creates a [PendingIntent] that opens TagSpotter directly to the TagAlong AI guide tab.
     */
    fun createOpenTagAlongIntent(): PendingIntent
}
