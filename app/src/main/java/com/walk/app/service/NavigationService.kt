package com.walk.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.TaskStackBuilder
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationListener
import com.amap.api.maps.model.LatLng
import com.walk.app.R
import com.walk.app.model.NavigationState
import com.walk.app.model.WalkRoute
import com.walk.app.route.RouteGenerator
import com.walk.app.ui.MapActivity
import com.walk.app.voice.VoiceNavigator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class NavigationService : Service(), AMapLocationListener {

    companion object {
        const val CHANNEL_ID = "walk_navigation_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.walk.app.ACTION_START_NAV"
        const val ACTION_STOP = "com.walk.app.ACTION_STOP_NAV"

        private val _navigationState = MutableStateFlow(NavigationState())
        val navigationState: StateFlow<NavigationState> = _navigationState
        var walkRoute: WalkRoute? = null
        var isRunning = false
            private set
    }

    private var locationClient: AMapLocationClient? = null
    private var voiceNavigator: VoiceNavigator? = null
    private var routeGenerator = RouteGenerator()
    private var serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var startTimeMs: Long = 0L
    private var lastAnnouncedTurnIndex = -1
    private var lastDistanceAnnouncement = 0.0
    private var accumulatedDistance = 0.0
    private var lastLocation: LatLng? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        voiceNavigator = VoiceNavigator(this)
        initLocationClient()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopNavigation(); return START_NOT_STICKY }
        }
        startForeground(NOTIFICATION_ID, createNotification("散步导航准备中..."))
        isRunning = true
        startTimeMs = System.currentTimeMillis()
        startLocationUpdates()
        startTimer()
        walkRoute?.let { route ->
            voiceNavigator?.announceNavigationStart(route.totalDistanceMeters, route.estimatedTimeMinutes)
            _navigationState.value = _navigationState.value.copy(isNavigating = true, totalDistanceMeters = route.totalDistanceMeters)
            updateNotification("散步导航中 - ${String.format("%.1f", route.totalDistanceMeters / 1000)}公里")
        }
        return START_STICKY
    }

    private fun initLocationClient() {
        try {
            AMapLocationClient.updatePrivacyShow(this, true, true)
            AMapLocationClient.updatePrivacyAgree(this, true)
            locationClient = AMapLocationClient(this)
            val option = AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                interval = 1000
                isOnceLocation = false
                isNeedAddress = true
                httpTimeOut = 20000
            }
            locationClient?.setLocationOption(option)
            locationClient?.setLocationListener(this)
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun startLocationUpdates() {
        try { locationClient?.startLocation() } catch (e: Exception) { e.printStackTrace() }
    }

    override fun onLocationChanged(location: AMapLocation?) {
        if (location == null || location.errorCode != 0) return
        if (!_navigationState.value.isNavigating || _navigationState.value.isPaused) return
        val currentLatLng = LatLng(location.latitude, location.longitude)
        val route = walkRoute ?: return

        var bearing = location.bearing
        lastLocation?.let { prev ->
            val segmentDist = routeGenerator.calculateDistance(prev, currentLatLng)
            if (segmentDist < 100) accumulatedDistance += segmentDist
            if (bearing == 0f && segmentDist > 2) {
                bearing = routeGenerator.calculateBearing(prev, currentLatLng).toFloat()
            }
        }
        lastLocation = currentLatLng

        checkTurnAnnouncements(currentLatLng, route)
        checkOffRoute(currentLatLng, route)

        _navigationState.value = _navigationState.value.copy(
            walkedDistanceMeters = accumulatedDistance,
            currentSegmentIndex = findCurrentSegment(currentLatLng, route),
            currentLocation = currentLatLng,
            bearing = bearing
        )

        if (accumulatedDistance >= route.totalDistanceMeters * 0.95) {
            voiceNavigator?.announceTurn(route.turnInstructions.last())
            stopNavigation()
        }
    }

    private fun checkTurnAnnouncements(currentLocation: LatLng, route: WalkRoute) {
        val instructions = route.turnInstructions
        for ((index, instruction) in instructions.withIndex()) {
            if (index <= lastAnnouncedTurnIndex) continue
            val distToTurn = routeGenerator.calculateDistance(currentLocation, instruction.point)
            if (distToTurn in 30.0..60.0) {
                voiceNavigator?.announceApproachingTurn(instruction, distToTurn)
                lastAnnouncedTurnIndex = index
                break
            }
            if (distToTurn < 15.0) {
                voiceNavigator?.announceTurn(instruction)
                lastAnnouncedTurnIndex = index
                break
            }
        }
    }

    private fun checkOffRoute(currentLocation: LatLng, route: WalkRoute) {
        val waypoints = route.waypoints
        var minDist = Double.MAX_VALUE
        for (i in 0 until waypoints.size - 1) {
            val dist = pointToSegmentDistance(currentLocation, waypoints[i], waypoints[i + 1])
            if (dist < minDist) minDist = dist
        }
        if (minDist > 50) voiceNavigator?.announceOffRoute()
    }

    private fun pointToSegmentDistance(p: LatLng, a: LatLng, b: LatLng): Double {
        val dx = b.longitude - a.longitude
        val dy = b.latitude - a.latitude
        if (dx == 0.0 && dy == 0.0) return routeGenerator.calculateDistance(p, a)
        var t = ((p.longitude - a.longitude) * dx + (p.latitude - a.latitude) * dy) / (dx * dx + dy * dy)
        t = t.coerceIn(0.0, 1.0)
        val projLng = a.longitude + t * dx
        val projLat = a.latitude + t * dy
        return routeGenerator.calculateDistance(p, LatLng(projLat, projLng))
    }

    private fun findCurrentSegment(currentLocation: LatLng, route: WalkRoute): Int {
        val waypoints = route.waypoints
        var minDist = Double.MAX_VALUE
        var segmentIndex = 0
        for (i in 0 until waypoints.size - 1) {
            val dist = pointToSegmentDistance(currentLocation, waypoints[i], waypoints[i + 1])
            if (dist < minDist) { minDist = dist; segmentIndex = i }
        }
        return segmentIndex
    }

    private fun startTimer() {
        serviceScope.launch {
            while (isActive && isRunning) {
                if (_navigationState.value.isNavigating && !_navigationState.value.isPaused) {
                    val elapsed = (System.currentTimeMillis() - startTimeMs) / 1000
                    _navigationState.value = _navigationState.value.copy(elapsedTimeSeconds = elapsed)
                    updateNotification("散步导航中 - 已走${formatTime(elapsed)}")
                }
                delay(1000)
            }
        }
    }

    private fun formatTime(seconds: Long): String = String.format("%02d:%02d", seconds / 60, seconds % 60)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "散步导航", NotificationManager.IMPORTANCE_LOW).apply {
                description = "散步导航后台服务通知"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(text: String): Notification {
        val intent = Intent(this, MapActivity::class.java)
        val pendingIntent = TaskStackBuilder.create(this).run {
            addParentStack(MapActivity::class.java)
            addNextIntent(intent)
            getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val stopIntent = Intent(this, NavigationService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("散步导航中")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_media_pause, "停止导航", stopPendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, createNotification(text))
    }

    fun stopNavigation() {
        isRunning = false
        _navigationState.value = NavigationState()
        locationClient?.stopLocation()
        voiceNavigator?.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        locationClient?.onDestroy()
        voiceNavigator?.shutdown()
        isRunning = false
    }
}