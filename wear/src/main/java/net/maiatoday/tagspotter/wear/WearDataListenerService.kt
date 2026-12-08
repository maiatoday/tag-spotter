package net.maiatoday.tagspotter.wear

import android.util.Log
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import net.maiatoday.tagspotter.wear.appfunctions.SharedPrefsWearSpotCache
import net.maiatoday.tagspotter.wear.appfunctions.WearNearbySpotsResponseBus

class WearDataListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d("WearDataListenerService", "onMessageReceived: path=${messageEvent.path}")

        if (messageEvent.path == "/nearby_spots_response") {
            try {
                val json = String(messageEvent.data, Charsets.UTF_8)
                Log.d("WearDataListenerService", "Received nearby spots response: $json")
                
                // Cache the spots JSON and update timestamp in SharedPreferences
                val sharedPref = applicationContext.getSharedPreferences(
                    SharedPrefsWearSpotCache.PREFS_NAME,
                    MODE_PRIVATE
                )
                sharedPref.edit {
                    putString(SharedPrefsWearSpotCache.KEY_CACHED_SPOTS_JSON, json)
                    putLong(SharedPrefsWearSpotCache.KEY_CACHED_SPOTS_UPDATED_AT, System.currentTimeMillis())
                }

                // Notify any awaiting WearPhoneBridge request
                WearNearbySpotsResponseBus.publish(json)
                
                // Trigger a Tile refresh
                Log.d("WearDataListenerService", "Requesting tile update for StarredSpotsTileService")
                TileService.getUpdater(applicationContext)
                    .requestUpdate(StarredSpotsTileService::class.java)
                    
            } catch (e: Exception) {
                Log.e("WearDataListenerService", "Error caching spots and updating tile", e)
                e.printStackTrace()
            }
        }
    }
}
