package com.walk.app.model

import com.amap.api.maps.model.LatLng

/**
 * 散步路线数据模型
 */
data class WalkRoute(
    val startPoint: LatLng,
    val totalDistanceMeters: Double,
    val waypoints: List<LatLng>,
    val turnInstructions: List<TurnInstruction>,
    val estimatedTimeMinutes: Int
)

/**
 * 转弯指令
 */
data class TurnInstruction(
    val point: LatLng,
    val type: TurnType,
    val distanceToNext: Double,
    val description: String
)

/**
 * 转弯类型
 */
enum class TurnType(val displayName: String, val voiceText: String) {
    STRAIGHT("直行", "请直行"),
    TURN_LEFT("左转", "前方左转"),
    TURN_RIGHT("右转", "前方右转"),
    SLIGHT_LEFT("稍向左转", "前方稍向左转"),
    SLIGHT_RIGHT("稍向右转", "前方稍向右转"),
    SHARP_LEFT("急左转", "前方急左转"),
    SHARP_RIGHT("急右转", "前方急右转"),
    U_TURN("掉头", "前方请掉头"),
    CROSS_ROAD("过马路", "请注意，前方过马路"),
    ARRIVE_START("到达起点", "您已回到起点，散步完成"),
    ROUNDABOUT("环岛", "前方进入环岛")
}

/**
 * 导航状态
 */
data class NavigationState(
    val isNavigating: Boolean = false,
    val isPaused: Boolean = false,
    val currentSegmentIndex: Int = 0,
    val walkedDistanceMeters: Double = 0.0,
    val totalDistanceMeters: Double = 0.0,
    val elapsedTimeSeconds: Long = 0L,
    val nextTurnInstruction: TurnInstruction? = null,
    val currentLocation: LatLng? = null,
    val bearing: Float = 0f
)