package com.walk.app.ui

import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.amap.api.maps.model.BitmapDescriptor
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.PolylineOptions
import com.walk.app.databinding.ActivityMapBinding
import com.walk.app.model.NavigationState
import com.walk.app.model.WalkRoute
import com.walk.app.route.RouteGenerator
import com.walk.app.service.NavigationService
import com.walk.app.voice.VoiceNavigator
import kotlinx.coroutines.launch
import kotlin.math.abs

class MapActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_LATITUDE = "extra_latitude"
        const val EXTRA_LONGITUDE = "extra_longitude"
        const val EXTRA_DISTANCE_KM = "extra_distance_km"
    }

    private lateinit var binding: ActivityMapBinding
    private lateinit var aMap: AMap
    private var walkRoute: WalkRoute? = null
    private var routeGenerator = RouteGenerator()
    private var voiceNavigator: VoiceNavigator? = null
    private var isNavigating = false
    private var isObservingState = false
    private var routeMarkers = mutableListOf<Marker>()
    private var routePolyline: com.amap.api.maps.model.Polyline? = null

    // 传感器 + 导航相机（20fps 无延迟更新）
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private var currentNavLocation: LatLng? = null
    private var lastCameraLocation: LatLng? = null
    private var currentNavBearing: Float = 0f
    private var currentGpsBearing: Float = 0f
    private var lastAppliedBearing = 0f
    private val navCameraHandler = Handler(Looper.getMainLooper())
    private val navCameraRunnable = object : Runnable {
        override fun run() {
            if (isNavigating) {
                updateNavCamera()
                navCameraHandler.postDelayed(this, 50)
            }
        }
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null) return
            val rotationMatrix = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotationMatrix, orientation)
            var azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
            if (azimuth < 0) azimuth += 360f
            currentNavBearing = azimuth
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        voiceNavigator = VoiceNavigator(this)
        initMap(savedInstanceState)
        setupViews()
        syncNavigationState()
        val lat = intent.getDoubleExtra(EXTRA_LATITUDE, 0.0)
        val lng = intent.getDoubleExtra(EXTRA_LONGITUDE, 0.0)
        val distanceKm = intent.getDoubleExtra(EXTRA_DISTANCE_KM, 3.0)
        if (lat != 0.0 && lng != 0.0) generateRoute(LatLng(lat, lng), distanceKm)
    }

    private fun initMap(savedInstanceState: Bundle?) {
        binding.mapView.onCreate(savedInstanceState)
        aMap = binding.mapView.map
        aMap.mapType = AMap.MAP_TYPE_NORMAL
        aMap.uiSettings.isZoomControlsEnabled = true
        aMap.uiSettings.isCompassEnabled = true
        aMap.uiSettings.isMyLocationButtonEnabled = true
        aMap.uiSettings.isScaleControlsEnabled = true
        try {
            val style = MyLocationStyle().apply {
                myLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
                interval(3000)
                showMyLocation(true)
            }
            aMap.myLocationStyle = style
            aMap.isMyLocationEnabled = true
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun setupViews() {
        binding.btnBack.setOnClickListener { handleBackPressed() }
        binding.btnStartNav.setOnClickListener {
            if (isNavigating) stopNavigation() else startNavigation()
        }
        onBackPressedDispatcher.addCallback(this) {
            handleBackPressed()
        }
    }

    private fun handleBackPressed() {
        if (isNavigating) {
            stopNavigation()
        }
        finish()
    }

    private fun syncNavigationState() {
        if (NavigationService.isRunning) {
            isNavigating = true
            binding.btnStartNav.text = "停止导航"
            binding.btnStartNav.setIconResource(android.R.drawable.ic_media_pause)
            walkRoute = NavigationService.walkRoute
            walkRoute?.let { route ->
                drawRoute(route)
                updateNavigationUI(NavigationService.navigationState.value)
            }
            observeNavigationState()
            startSensorUpdates()
            navCameraHandler.post(navCameraRunnable)
        }
    }

    private fun generateRoute(startPoint: LatLng, distanceKm: Double) {
        binding.cardInfo.visibility = View.VISIBLE
        binding.tvDistanceInfo.text = "正在规划路线..."
        lifecycleScope.launch {
            try {
                walkRoute = routeGenerator.buildWalkRouteAlongRoad(this@MapActivity, startPoint, distanceKm)
                walkRoute?.let { route ->
                    drawRoute(route)
                    updateRouteInfo(route)
                    voiceNavigator?.speak("路线规划完成，全程${String.format("%.1f", route.totalDistanceMeters / 1000)}公里")
                }
            } catch (e: Exception) {
                binding.tvDistanceInfo.text = "路线规划失败"
                Toast.makeText(this@MapActivity, "路线规划失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val arrowBitmap: BitmapDescriptor by lazy {
        val size = 48
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val outlinePath = Path().apply {
            moveTo(size / 2f, 4f)
            lineTo(size - 4f, size - 4f)
            lineTo(size / 2f, size * 0.65f)
            lineTo(4f, size - 4f)
            close()
        }
        canvas.drawPath(outlinePath, outlinePaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2196F3")
            style = Paint.Style.FILL
        }
        val fillPath = Path().apply {
            moveTo(size / 2f, 7f)
            lineTo(size - 7f, size - 7f)
            lineTo(size / 2f, size * 0.65f)
            lineTo(7f, size - 7f)
            close()
        }
        canvas.drawPath(fillPath, fillPaint)

        BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    private fun addDirectionArrows(waypoints: List<LatLng>) {
        if (waypoints.size < 2) return
        val interval = 120.0
        for (i in 0 until waypoints.size - 1) {
            val from = waypoints[i]
            val to = waypoints[i + 1]
            if (from.latitude == 0.0 || from.longitude == 0.0 || to.latitude == 0.0 || to.longitude == 0.0) continue
            val segDist = routeGenerator.calculateDistance(from, to)
            val bearing = routeGenerator.calculateBearing(from, to).toFloat()
            var pos = interval
            while (pos < segDist) {
                val ratio = pos / segDist
                val lat = from.latitude + (to.latitude - from.latitude) * ratio
                val lng = from.longitude + (to.longitude - from.longitude) * ratio
                val marker = aMap.addMarker(MarkerOptions().apply {
                    position(LatLng(lat, lng))
                    icon(arrowBitmap)
                    rotateAngle(bearing)
                    anchor(0.5f, 0.5f)
                    isFlat = true
                })
                routeMarkers.add(marker)
                pos += interval
            }
        }
    }

    private fun drawRoute(route: WalkRoute, animateCamera: Boolean = true) {
        aMap.clear()
        routeMarkers.clear()

        val validWaypoints = route.waypoints.filter {
            it.latitude != 0.0 && it.longitude != 0.0 &&
                    !it.latitude.isNaN() && !it.longitude.isNaN()
        }
        if (validWaypoints.size < 2) {
            Log.w("MapActivity", "Too few valid waypoints: ${validWaypoints.size}")
            return
        }

        routePolyline = aMap.addPolyline(PolylineOptions().apply {
            addAll(validWaypoints)
            width(22f)
            color(0xFF4CAF50.toInt())
            geodesic(true)
        })
        addDirectionArrows(validWaypoints)
        val startMarker = aMap.addMarker(MarkerOptions().apply {
            position(route.startPoint)
            title("起点/终点")
            snippet("全程${String.format("%.1f", route.totalDistanceMeters / 1000)}公里")
            icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN))
        })
        routeMarkers.add(startMarker)
        if (animateCamera) {
            var minLat = Double.MAX_VALUE
            var maxLat = -Double.MAX_VALUE
            var minLng = Double.MAX_VALUE
            var maxLng = -Double.MAX_VALUE
            validWaypoints.forEach {
                minLat = minOf(minLat, it.latitude)
                maxLat = maxOf(maxLat, it.latitude)
                minLng = minOf(minLng, it.longitude)
                maxLng = maxOf(maxLng, it.longitude)
            }
            val span = routeGenerator.calculateDistance(
                LatLng(minLat, minLng), LatLng(maxLat, maxLng)
            )
            Log.d("MapActivity", "Route span: ${span.toInt()}m, points: ${validWaypoints.size}")
            if (span > 8000 || span.isNaN()) {
                Log.w("MapActivity", "Span too large, using fixed zoom around start")
                aMap.animateCamera(CameraUpdateFactory.newLatLngZoom(route.startPoint, 14f))
            } else {
                val bounds = LatLngBounds.Builder().apply { validWaypoints.forEach { include(it) } }.build()
                aMap.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 100))
            }
        }
    }

    private fun updateRouteInfo(route: WalkRoute) {
        val totalKm = String.format("%.1f", route.totalDistanceMeters / 1000)
        binding.tvDistanceInfo.text = "总距离: ${totalKm}公里"
        binding.tvProgressInfo.text = "已走: 0米 | 剩余: ${totalKm}公里"
        binding.progressBar.progress = 0
        binding.tvTimeInfo.text = "00:00"
    }

    private fun startNavigation() {
        val route = walkRoute ?: return
        isNavigating = true
        binding.btnStartNav.text = "停止导航"
        binding.btnStartNav.setIconResource(android.R.drawable.ic_media_pause)
        NavigationService.walkRoute = route
        val serviceIntent = Intent(this, NavigationService::class.java).apply {
            action = NavigationService.ACTION_START
        }
        startForegroundService(serviceIntent)
        if (!isObservingState) observeNavigationState()
        voiceNavigator?.announceNavigationStart(route.totalDistanceMeters, route.estimatedTimeMinutes)
        aMap.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition(route.startPoint, 18f, 45f, 0f)
            ),
            object : AMap.CancelableCallback {
                override fun onFinish() {
                    routePolyline?.remove()
                    routePolyline = aMap.addPolyline(PolylineOptions().apply {
                        addAll(route.waypoints)
                        width(20f)
                        color(0xFF4CAF50.toInt())
                        geodesic(true)
                    })
                }
                override fun onCancel() {}
            }
        )
        startSensorUpdates()
        navCameraHandler.post(navCameraRunnable)
    }

    private fun stopNavigation() {
        isNavigating = false
        currentNavLocation = null
        currentNavBearing = 0f
        currentGpsBearing = 0f
        lastAppliedBearing = 0f
        binding.btnStartNav.text = "开始导航"
        binding.btnStartNav.setIconResource(android.R.drawable.ic_media_play)
        navCameraHandler.removeCallbacks(navCameraRunnable)
        stopSensorUpdates()
        aMap.myLocationStyle = MyLocationStyle().apply {
            myLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
            interval(3000)
            showMyLocation(true)
        }
        val serviceIntent = Intent(this, NavigationService::class.java).apply {
            action = NavigationService.ACTION_STOP
        }
        startService(serviceIntent)
        voiceNavigator?.speak("导航已停止")
        // myLocationStyle 切换可能异步清除覆盖物，延迟重绘确保路线恢复
        navCameraHandler.postDelayed({
            walkRoute?.let { drawRoute(it, animateCamera = false) }
        }, 500)
    }

    private fun startSensorUpdates() {
        rotationSensor?.let {
            sensorManager?.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun stopSensorUpdates() {
        sensorManager?.unregisterListener(sensorListener)
    }

    private fun updateNavCamera() {
        val loc = currentNavLocation ?: return
        val bearing = if (currentNavBearing != 0f) currentNavBearing else currentGpsBearing
        if (bearing == 0f) return
        val distMoved = currentNavLocation?.let { lastCameraLocation?.let { last -> routeGenerator.calculateDistance(last, it) } ?: Double.MAX_VALUE } ?: Double.MAX_VALUE
        if (distMoved > 2 || abs(bearing - lastAppliedBearing) > 2f) {
            aMap.moveCamera(CameraUpdateFactory.newCameraPosition(
                CameraPosition(loc, 18f, 45f, bearing)
            ))
            lastCameraLocation = loc
            lastAppliedBearing = bearing
        }
    }

    private fun observeNavigationState() {
        isObservingState = true
        lifecycleScope.launch {
            NavigationService.navigationState.collect { state ->
                if (!isNavigating) return@collect
                updateNavigationUI(state)
            }
        }
    }

    private fun updateNavigationUI(state: NavigationState) {
        val route = walkRoute ?: return
        val walkedKm = String.format("%.2f", state.walkedDistanceMeters / 1000)
        val totalKm = String.format("%.1f", route.totalDistanceMeters / 1000)
        val remainingM = route.totalDistanceMeters - state.walkedDistanceMeters
        val remainingKm = String.format("%.2f", maxOf(0.0, remainingM / 1000))
        binding.tvDistanceInfo.text = "总距离: ${totalKm}公里"
        binding.tvProgressInfo.text = "已走: ${walkedKm}公里 | 剩余: ${remainingKm}公里"
        val progress = if (route.totalDistanceMeters > 0)
            (state.walkedDistanceMeters / route.totalDistanceMeters * 100).toInt().coerceIn(0, 100) else 0
        binding.progressBar.progress = progress
        val min = state.elapsedTimeSeconds / 60
        val sec = state.elapsedTimeSeconds % 60
        binding.tvTimeInfo.text = String.format("%02d:%02d", min, sec)
        state.currentLocation?.let { currentNavLocation = it }
        if (state.bearing != 0f) currentGpsBearing = state.bearing
        state.nextTurnInstruction?.let { instruction ->
            binding.cardVoiceTip.visibility = View.VISIBLE
            binding.tvVoiceTip.text = "🔊 ${instruction.description}"
        }
        if (progress >= 95 && isNavigating) {
            stopNavigation()
            Toast.makeText(this, "🎉 散步完成！", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() { super.onResume(); binding.mapView.onResume() }
    override fun onPause() { super.onPause(); binding.mapView.onPause() }
    override fun onDestroy() {
        super.onDestroy()
        stopSensorUpdates()
        navCameraHandler.removeCallbacks(navCameraRunnable)
        try { binding.mapView.onDestroy() } catch (e: Exception) { e.printStackTrace() }
        try { voiceNavigator?.shutdown() } catch (e: Exception) { e.printStackTrace() }
        if (isNavigating) {
            try {
                startService(Intent(this, NavigationService::class.java).apply { action = NavigationService.ACTION_STOP })
            } catch (e: Exception) { e.printStackTrace() }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.mapView.onSaveInstanceState(outState)
    }
}
