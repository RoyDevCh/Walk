package com.walk.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationListener
import com.amap.api.maps.model.LatLng
import com.walk.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity(), AMapLocationListener {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var binding: ActivityMainBinding
    private var locationClient: AMapLocationClient? = null
    private var currentLocation: LatLng? = null
    private var isLocating = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.entries.all { it.value }) startLocation()
        else {
            binding.tvLocationStatus.text = "定位权限被拒绝"
            Toast.makeText(this, "需要定位权限", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        checkAndRequestPermissions()
        initClickListeners()
    }

    private fun checkAndRequestPermissions() {
        val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) needed.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val ungranted = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (ungranted.isEmpty()) startLocation() else permissionLauncher.launch(ungranted.toTypedArray())
    }

    private fun startLocation() {
        try {
            AMapLocationClient.updatePrivacyShow(this, true, true)
            AMapLocationClient.updatePrivacyAgree(this, true)
            locationClient = AMapLocationClient(this)
            val opt = AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                isOnceLocation = true
                isNeedAddress = true
                httpTimeOut = 20000
            }
            locationClient?.setLocationOption(opt)
            locationClient?.setLocationListener(this)
            locationClient?.startLocation()
            isLocating = true
            binding.tvLocationStatus.text = "正在获取定位..."
        } catch (e: Exception) {
            binding.tvLocationStatus.text = "定位初始化失败"
            e.printStackTrace()
        }
    }

    override fun onLocationChanged(loc: AMapLocation?) {
        if (loc == null || loc.errorCode != 0) {
            binding.tvLocationStatus.text = "定位失败，请检查GPS"
            return
        }
        currentLocation = LatLng(loc.latitude, loc.longitude)
        isLocating = false
        binding.tvLocationStatus.text = "📍 ${loc.address ?: "已定位"}"
    }

    private fun initClickListeners() {
        binding.chip1km.setOnClickListener { binding.etDistance.setText("1") }
        binding.chip2km.setOnClickListener { binding.etDistance.setText("2") }
        binding.chip3km.setOnClickListener { binding.etDistance.setText("3") }
        binding.chip5km.setOnClickListener { binding.etDistance.setText("5") }
        binding.btnStart.setOnClickListener { tryStartNavigation() }
    }

    private fun tryStartNavigation() {
        val dist = binding.etDistance.text.toString().toDoubleOrNull()
        if (dist == null || dist < 0.5 || dist > 20) {
            binding.tilDistance.error = "请输入0.5到20之间的公里数"
            return
        }
        binding.tilDistance.error = null
        val loc = currentLocation ?: LatLng(30.2741, 120.1551) // fallback 杭州
        startActivity(Intent(this, MapActivity::class.java).apply {
            putExtra(MapActivity.EXTRA_LATITUDE, loc.latitude)
            putExtra(MapActivity.EXTRA_LONGITUDE, loc.longitude)
            putExtra(MapActivity.EXTRA_DISTANCE_KM, dist)
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        locationClient?.stopLocation()
        locationClient?.onDestroy()
    }
}