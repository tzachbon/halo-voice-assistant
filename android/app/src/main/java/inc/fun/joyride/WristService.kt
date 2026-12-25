package inc.`fun`.joyride

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.Wrist
import java.util.concurrent.TimeUnit

/**
 * Hears from Halo on the user's watch. Google Play services only passes on an app with the same name and signature. The user turns this on,
 * and until then Android can't start it at all.
 */
class WristService : WearableListenerService() {
    companion object {
        const val PATH = "/halo/talk"
        private const val OPEN_S = 10L

        fun available(context: Context) = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

        private fun component(context: Context) = ComponentName(context, WristService::class.java)
        fun on(context: Context) = context.packageManager.getComponentEnabledSetting(component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        fun turn(context: Context, on: Boolean) {
            context.packageManager.setComponentEnabledSetting(component(context),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            // What runs from the watch now ends with it.
            if (!on) SkydiveForeground.active?.let { if (it.wrist != null) it.end() }
        }
    }

    /** On a thread of this service. */
    override fun onChannelOpened(channel: ChannelClient.Channel) {
        val client = Wearable.getChannelClient(this)
        if (channel.path != PATH || !on(this)) { client.close(channel); return }
        try {
            val from = Tasks.await(client.getInputStream(channel), OPEN_S, TimeUnit.SECONDS)
            val to = Tasks.await(client.getOutputStream(channel), OPEN_S, TimeUnit.SECONDS)
            val app = applicationContext
            val wrist = Wrist(from, to) { on(app) }
            if (!wrist.greet()) return
            Handler(Looper.getMainLooper()).post {
                // The user can have turned it off meanwhile.
                if (on(app)) SkydiveForeground.start(app, wrist) else wrist.refuse("")
            }
        } catch (e: Exception) {
            Log.w("Joyride", "The watch could not connect: " + e.javaClass.simpleName)
            client.close(channel)
        }
    }
}
