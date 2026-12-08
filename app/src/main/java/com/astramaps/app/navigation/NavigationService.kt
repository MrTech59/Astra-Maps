package com.astramaps.app.navigation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.astramaps.app.AstraApplication
import com.astramaps.app.MainActivity
import com.astramaps.app.R
import com.astramaps.app.data.routing.GeoPoint
import com.astramaps.app.data.routing.Route
import com.astramaps.app.data.routing.RouteProvider
import java.util.Locale

/**
 * Turn-by-turn navigation as a foreground service.
 *
 * The service type is `location` (see the manifest): the rider parks the phone
 * and gets voice guidance with the screen off, without
 * `ACCESS_BACKGROUND_LOCATION` — a user-visible location foreground service is
 * exactly the mechanism the platform provides for that, and this app never
 * collects location unattended.
 *
 * Everything here is offline by construction: the route and every reroute are
 * calculated by [RouteProvider] from the on-device routing graph, GPS works
 * with the radios off, and the voice is the on-device TTS synthesizer. No code
 * path in this service touches the network.
 *
 * Location callbacks are delivered on a dedicated handler thread, not the
 * main thread, because both the initial route calculation and a reroute block
 * for seconds inside BRouter. The single thread also makes the state machine
 * sequential by construction — fixes, reroutes and announcements can never
 * interleave.
 */
class NavigationService : Service(), LocationListener {

    private val locationThread = HandlerThread("astra-navigation-location").apply { start() }

    private var routeProvider: RouteProvider? = null
    private var engine: NavigationEngine? = null
    private var destination: GeoPoint? = null
    private var route: Route? = null

    private var offCorridorFixes = 0

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        tts =
            TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady =
                        tts?.setLanguage(Locale.getDefault()) !in listOf(
                            TextToSpeech.LANG_MISSING_DATA,
                            TextToSpeech.LANG_NOT_SUPPORTED,
                        )
                }
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val lat = intent?.getDoubleExtra(EXTRA_DESTINATION_LAT, Double.NaN) ?: Double.NaN
        val lon = intent?.getDoubleExtra(EXTRA_DESTINATION_LON, Double.NaN) ?: Double.NaN
        if (lat.isNaN() || lon.isNaN()) {
            stopSelf()
            return START_NOT_STICKY
        }
        destination = GeoPoint(lat, lon)

        startInForeground()
        requestLocationUpdates()
        return START_STICKY
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.navigation_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val notification: Notification =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_navigation)
                .setContentTitle(getString(R.string.navigation_notification_title))
                .setOngoing(true)
                .setContentIntent(contentIntent)
                .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                0
            },
        )
    }

    private fun requestLocationUpdates() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }

        val manager = getSystemService(LocationManager::class.java)
        manager.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            LOCATION_INTERVAL_MS,
            LOCATION_MIN_DISTANCE_M,
            this,
            locationThread.looper,
        )
    }

    override fun onLocationChanged(location: Location) {
        val destination = destination ?: return
        val here = GeoPoint(location.latitude, location.longitude)

        if (engine == null) {
            beginRoute(here, destination)
            return
        }

        val snapshot = engine!!.update(here)
        snapshot.announcement?.let(::speak)

        offCorridorFixes =
            if (snapshot.offCorridorMeters > engine!!.corridorToleranceMeters) {
                offCorridorFixes + 1
            } else {
                0
            }

        if (offCorridorFixes >= OFF_CORRIDOR_FIXES_BEFORE_REROUTE) {
            speak("Leaving the route. Calculating a new one.")
            beginRoute(here, destination)
        }
    }

    @Deprecated("Required by the LocationListener interface below API 30.")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun beginRoute(start: GeoPoint, end: GeoPoint) {
        val provider = routeProvider ?: resolveProvider() ?: run {
            speak("No routing data installed")
            stopSelf()
            return
        }
        routeProvider = provider

        val calculated =
            try {
                provider.routeBlocking(start, end)
            } catch (failure: Exception) {
                if (route == null) {
                    speak("Routing failed")
                    stopSelf()
                }
                return
            }

        route = calculated
        engine = NavigationEngine(calculated)
        offCorridorFixes = 0
        val kilometers = String.format(Locale.US, "%.1f", calculated.distanceMeters / 1000.0)
        speak("Route found, $kilometers kilometers")
    }

    private fun resolveProvider(): RouteProvider? {
        val container = (application as AstraApplication).container
        val data = container.routingDataLocator.locateBlocking() ?: return null
        return RouteProvider(data, profileName = PROFILE_NAME)
    }

    private fun speak(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text.hashCode().toString())
        }
    }

    override fun onDestroy() {
        getSystemService(LocationManager::class.java)?.removeUpdates(this)
        locationThread.quitSafely()
        tts?.shutdown()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.astramaps.app.navigation.STOP"
        const val EXTRA_DESTINATION_LAT = "destination_lat"
        const val EXTRA_DESTINATION_LON = "destination_lon"
        const val PROFILE_NAME = "trekking"
        const val CHANNEL_ID = "navigation"
        const val NOTIFICATION_ID = 1
        const val LOCATION_INTERVAL_MS = 1000L
        const val LOCATION_MIN_DISTANCE_M = 2f
        const val OFF_CORRIDOR_FIXES_BEFORE_REROUTE = 3
    }
}
