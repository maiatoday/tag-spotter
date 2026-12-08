package net.maiatoday.tagspotter.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import net.maiatoday.tagspotter.feature.appfunctions.AppFunctionIntentFactory
import net.maiatoday.tagspotter.feature.main.MainActivity

class AndroidAppFunctionIntentFactory(
    private val context: Context
) : AppFunctionIntentFactory {

    override fun createOpenSpotIntent(spotUuid: String): PendingIntent {
        val trimmedUuid = spotUuid.trim()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.Builder()
                .scheme("tagspotter")
                .authority("spot")
                .appendPath(trimmedUuid)
                .build()
            putExtra(MainActivity.EXTRA_SPOT_UUID, trimmedUuid)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            trimmedUuid.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun createOpenTagAlongIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("tagspotter://tagalong")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_TAGALONG,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private companion object {
        const val REQUEST_CODE_OPEN_TAGALONG = 1002
    }
}
