package com.walk.app.route

import android.content.Context
import android.util.Log
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.WalkPath
import com.amap.api.services.route.WalkStep
import com.walk.app.model.TurnInstruction
import com.walk.app.model.TurnType
import com.walk.app.model.WalkRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.*

class RouteGenerator {

    companion object {
        private const val EARTH_RADIUS = 6371000.0
    }

    private fun calculateDestinationPoint(start: LatLng, distanceMeters: Double, bearingDegrees: Double): LatLng {
        val lat1 = Math.toRadians(start.latitude)
        val lon1 = Math.toRadians(start.longitude)
        val bearing = Math.toRadians(bearingDegrees)
        val distRatio = distanceMeters / EARTH_RADIUS
        val lat2 = asin(sin(lat1) * cos(distRatio) + cos(lat1) * sin(distRatio) * cos(bearing))
        val lon2 = lon1 + atan2(sin(bearing) * sin(distRatio) * cos(lat1), cos(distRatio) - sin(lat1) * sin(lat2))
        return LatLng(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    fun calculateDistance(p1: LatLng, p2: LatLng): Double {
        val lat1 = Math.toRadians(p1.latitude)
        val lat2 = Math.toRadians(p2.latitude)
        val deltaLat = lat2 - lat1
        val deltaLon = Math.toRadians(p2.longitude - p1.longitude)
        val a = sin(deltaLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(deltaLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS * c
    }

    fun calculateTotalDistance(waypoints: List<LatLng>): Double {
        var totalDistance = 0.0
        for (i in 0 until waypoints.size - 1) {
            totalDistance += calculateDistance(waypoints[i], waypoints[i + 1])
        }
        return totalDistance
    }

    fun calculateBearing(from: LatLng, to: LatLng): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLon = Math.toRadians(to.longitude - from.longitude)
        val y = sin(deltaLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    // ---------- Fallback mathematical waypoint generation ----------

    private fun generateBlockWaypoints(startPoint: LatLng, targetDistanceKm: Double): List<LatLng> {
        val targetMeters = targetDistanceKm * 1000
        val numPoints = (3..5).random()
        val baseAngle = Math.random() * 360.0
        val angleStep = 360.0 / numPoints

        val waypoints = mutableListOf(startPoint)
        val distances = mutableListOf<Double>()
        var totalDist = 0.0
        repeat(numPoints) {
            val d = (targetMeters / numPoints) * (0.5 + Math.random() * 1.0)
            distances.add(d)
            totalDist += d
        }
        val scale = (targetMeters * 0.7) / totalDist

        for (i in 0 until numPoints) {
            val angle = baseAngle + i * angleStep + (Math.random() * 80.0 - 40.0)
            val dist = distances[i] * scale
            val point = calculateDestinationPoint(startPoint, dist, angle)
            waypoints.add(point)
        }
        waypoints.add(startPoint)
        return waypoints
    }

    private fun subdivideToRoadLike(points: List<LatLng>, segmentLength: Double = 60.0): List<LatLng> {
        if (points.size < 2) return points
        val result = mutableListOf<LatLng>()
        result.add(points.first())
        for (i in 0 until points.size - 1) {
            val from = points[i]
            val to = points[i + 1]
            val dist = calculateDistance(from, to)
            if (dist < segmentLength) {
                if (i > 0) result.add(to)
                continue
            }
            val segments = maxOf(2, (dist / segmentLength).toInt())
            val bearing = calculateBearing(from, to)
            val stepDist = dist / segments
            for (j in 1..segments) {
                val point = calculateDestinationPoint(from, stepDist * j, bearing)
                result.add(point)
            }
        }
        return result
    }

    private fun smoothCorners(points: List<LatLng>, radiusMeters: Double = 25.0): List<LatLng> {
        if (points.size < 3) return points
        val result = mutableListOf<LatLng>()
        result.add(points.first())
        for (i in 1 until points.size - 1) {
            val prev = points[i - 1]
            val curr = points[i]
            val next = points[i + 1]
            val d1 = calculateDistance(prev, curr)
            val d2 = calculateDistance(curr, next)
            if (d1 < radiusMeters * 2 || d2 < radiusMeters * 2) {
                result.add(curr)
                continue
            }
            val b1 = calculateBearing(prev, curr)
            val b2 = calculateBearing(curr, next)
            val corner1 = calculateDestinationPoint(curr, -radiusMeters.coerceAtMost(d1 * 0.4), b1)
            val corner2 = calculateDestinationPoint(curr, radiusMeters.coerceAtMost(d2 * 0.4), b2)
            result.add(corner1)
            result.add(corner2)
        }
        result.add(points.last())
        return result
    }

    fun generateTurnInstructions(waypoints: List<LatLng>): List<TurnInstruction> {
        val instructions = mutableListOf<TurnInstruction>()
        if (waypoints.size < 3) return instructions
        for (i in 1 until waypoints.size - 1) {
            val prevPoint = waypoints[i - 1]
            val currentPoint = waypoints[i]
            val nextPoint = waypoints[i + 1]
            val bearingIn = calculateBearing(prevPoint, currentPoint)
            val bearingOut = calculateBearing(currentPoint, nextPoint)
            var turnAngle = (bearingOut - bearingIn + 360) % 360
            if (turnAngle > 180) turnAngle -= 360
            val turnType = when {
                abs(turnAngle) < 15 -> TurnType.STRAIGHT
                turnAngle in 10.0..30.0 -> TurnType.SLIGHT_RIGHT
                turnAngle in -30.0..-10.0 -> TurnType.SLIGHT_LEFT
                turnAngle in 30.0..90.0 -> TurnType.TURN_RIGHT
                turnAngle in -90.0..-30.0 -> TurnType.TURN_LEFT
                turnAngle > 90.0 -> TurnType.SHARP_RIGHT
                turnAngle < -90.0 -> TurnType.SHARP_LEFT
                else -> TurnType.STRAIGHT
            }
            val distanceToNext = calculateDistance(currentPoint, nextPoint)
            val finalTurnType = if (distanceToNext < 100 && abs(turnAngle) > 30) TurnType.CROSS_ROAD else turnType
            val description = when (finalTurnType) {
                TurnType.CROSS_ROAD -> "过马路"
                else -> finalTurnType.displayName
            }
            instructions.add(TurnInstruction(point = currentPoint, type = finalTurnType, distanceToNext = distanceToNext, description = description))
        }
        instructions.add(TurnInstruction(point = waypoints.last(), type = TurnType.ARRIVE_START, distanceToNext = 0.0, description = "您已回到起点"))
        return instructions
    }

    fun buildWalkRoute(startPoint: LatLng, targetDistanceKm: Double): WalkRoute {
        var bestWaypoints: List<LatLng> = emptyList()
        var bestScore = Double.MAX_VALUE
        val targetMeters = targetDistanceKm * 1000

        repeat(20) {
            val blockPoints = generateBlockWaypoints(startPoint, targetDistanceKm)
            val subdivided = subdivideToRoadLike(blockPoints)
            val smoothed = smoothCorners(subdivided)
            val totalDist = calculateTotalDistance(smoothed)
            val distError = abs(totalDist - targetMeters)

            var cornerScore = 0.0
            for (i in 1 until smoothed.size - 1) {
                val b1 = calculateBearing(smoothed[i - 1], smoothed[i])
                val b2 = calculateBearing(smoothed[i], smoothed[i + 1])
                var diff = (b2 - b1 + 360) % 360
                if (diff > 180) diff -= 360
                val snappedDiff = ((abs(diff) + 22.5) % 45.0) - 22.5
                cornerScore += abs(snappedDiff)
            }

            val score = distError + cornerScore * 5.0
            if (score < bestScore) {
                bestScore = score
                bestWaypoints = smoothed
            }
        }

        val totalDistance = calculateTotalDistance(bestWaypoints)
        val turnInstructions = generateTurnInstructions(bestWaypoints)
        val estimatedMinutes = (totalDistance / 1000.0 / 5.0 * 60).toInt()
        return WalkRoute(
            startPoint = startPoint,
            totalDistanceMeters = totalDistance,
            waypoints = bestWaypoints,
            turnInstructions = turnInstructions,
            estimatedTimeMinutes = estimatedMinutes
        )
    }

    data class RouteSegment(val points: List<LatLng>, val instructions: List<TurnInstruction>, val distance: Double, val isLowQuality: Boolean)

    private fun queryWalkRouteSync(routeSearch: RouteSearch, from: LatLng, to: LatLng, isEndpointSegment: Boolean = false): RouteSegment? {
        return try {
            val fromPoint = LatLonPoint(from.latitude, from.longitude)
            val toPoint = LatLonPoint(to.latitude, to.longitude)
            val query = RouteSearch.WalkRouteQuery(
                RouteSearch.FromAndTo(fromPoint, toPoint),
                RouteSearch.WalkDefault
            )
            val result = routeSearch.calculateWalkRoute(query)
            if (result.paths.isEmpty()) return null
            val walkPath = result.paths[0]

            val points = mutableListOf<LatLng>()
            val instructions = mutableListOf<TurnInstruction>()
            var internalDist = 0.0
            val graceDist = if (isEndpointSegment) 800.0 else 150.0

            val steps = walkPath.steps ?: emptyList()
            for (step in steps) {
                val stepPoints = step.polyline?.map { LatLng(it.latitude, it.longitude) }?.filter {
                    it.latitude != 0.0 && it.longitude != 0.0
                } ?: emptyList()
                if (stepPoints.isEmpty()) continue

                if (points.isNotEmpty() && points.last() == stepPoints.first()) {
                    points.addAll(stepPoints.drop(1))
                } else {
                    points.addAll(stepPoints)
                }

                instructions.add(
                    TurnInstruction(
                        point = stepPoints.first(),
                        type = parseTurnType(step.action ?: "", step.instruction ?: ""),
                        distanceToNext = step.distance.toDouble(),
                        description = step.instruction ?: ""
                    )
                )

                val road = step.road
                val roadType = step.roadType
                val isInternalRoad = roadType == 5 || (road != null &&
                    (road.contains("巷") || road.contains("弄") || road.contains("内部") || road.contains("宅间") ||
                     road.contains("小区") || road.contains("院内")))
                if (isInternalRoad) {
                    val stepStart = stepPoints.firstOrNull()
                    val stepEnd = stepPoints.lastOrNull()
                    val distFromStart = stepStart?.let { calculateDistance(from, it) } ?: Double.MAX_VALUE
                    val distFromEnd = stepEnd?.let { calculateDistance(to, it) } ?: Double.MAX_VALUE
                    if (distFromStart > graceDist && distFromEnd > graceDist) {
                        internalDist += step.distance.toDouble()
                    }
                }
            }

            val totalDist = walkPath.distance.toDouble()
            val isLowQuality = internalDist > 100
            if (isLowQuality) Log.d("RouteGenerator", "Segment low quality: internal=${internalDist.toInt()}m, total=${totalDist.toInt()}m")
            RouteSegment(points, instructions, totalDist, isLowQuality)
        } catch (e: Exception) {
            Log.w("RouteGenerator", "Walk route query failed: ${e.message}")
            null
        }
    }

    private fun parseTurnType(action: String, instruction: String): TurnType {
        val text = action + instruction
        return when {
            text.contains("掉头") -> TurnType.U_TURN
            text.contains("向左后方") || text.contains("左后") -> TurnType.SHARP_LEFT
            text.contains("向右后方") || text.contains("右后") -> TurnType.SHARP_RIGHT
            text.contains("向左前方") || text.contains("向左前") || text.contains("稍向左") -> TurnType.SLIGHT_LEFT
            text.contains("向右前方") || text.contains("向右前") || text.contains("稍向右") -> TurnType.SLIGHT_RIGHT
            text.contains("左转") -> TurnType.TURN_LEFT
            text.contains("右转") -> TurnType.TURN_RIGHT
            text.contains("直行") || text.contains("直走") -> TurnType.STRAIGHT
            text.contains("环岛") -> TurnType.ROUNDABOUT
            else -> TurnType.STRAIGHT
        }
    }

    suspend fun buildWalkRouteAlongRoad(context: Context, startPoint: LatLng, targetDistanceKm: Double): WalkRoute {
        return withContext(Dispatchers.IO) {
            val routeSearch = RouteSearch(context.applicationContext)
            val targetMeters = targetDistanceKm * 1000
            var bestRoute: WalkRoute? = null
            var bestError = Double.MAX_VALUE

            // 只搜索一次 POI，后续基于同一结果微调
            val basePois = PoiSearchHelper.findWaypointPois(context, startPoint, targetDistanceKm)
            val usePoiWaypoints = basePois.isNotEmpty()
            Log.d("RouteGenerator", "POI waypoints: ${basePois.size}, use=$usePoiWaypoints")

            repeat(5) { attempt ->
                if (attempt > 0) delay(1200)

                val rawWaypoints = if (usePoiWaypoints && attempt < 3) {
                    if (attempt == 0) {
                        listOf(startPoint) + basePois + listOf(startPoint)
                    } else {
                        // 用不同距离参数重新选择 POI
                        val adjusted = PoiSearchHelper.findWaypointPois(context, startPoint, targetDistanceKm * (0.85 + attempt * 0.12))
                        if (adjusted.isNotEmpty()) listOf(startPoint) + adjusted + listOf(startPoint) else null
                    }
                } else {
                    val scaleFactor = 0.35 + (attempt - if (usePoiWaypoints) 3 else 0) * 0.15
                    generateBlockWaypoints(startPoint, targetDistanceKm * scaleFactor)
                } ?: generateBlockWaypoints(startPoint, targetDistanceKm * (0.35 + attempt * 0.15))

                val allPoints = mutableListOf<LatLng>()
                val allInstructions = mutableListOf<TurnInstruction>()
                var failed = false
                var totalDistance = 0.0
                var hasLowQualitySegment = false

                for (i in 0 until rawWaypoints.size - 1) {
                    if (i > 0) delay(800)
                    val isEndpoint = (i == 0 || i == rawWaypoints.size - 2)
                    val segment = queryWalkRouteSync(routeSearch, rawWaypoints[i], rawWaypoints[i + 1], isEndpoint)
                    if (segment == null) {
                        failed = true
                        break
                    }
                    if (segment.isLowQuality) {
                        hasLowQualitySegment = true
                        break
                    }

                    totalDistance += segment.distance
                    allPoints.addAll(segment.points)
                    allInstructions.addAll(segment.instructions)
                }

                val routeType = if (usePoiWaypoints && attempt < 3) "POI" else "MATH"
                if (!failed && !hasLowQualitySegment && allPoints.size >= 3) {
                    allInstructions.add(
                        TurnInstruction(
                            point = startPoint,
                            type = TurnType.ARRIVE_START,
                            distanceToNext = 0.0,
                            description = "您已回到起点，散步完成"
                        )
                    )
                    val error = abs(totalDistance - targetMeters)
                    Log.d("RouteGenerator", "Attempt $attempt ($routeType) success: dist=${totalDistance.toInt()}m, error=${error.toInt()}m, points=${allPoints.size}")
                    if (error < bestError || (abs(error - bestError) < 200 && allPoints.size < (bestRoute?.waypoints?.size ?: Int.MAX_VALUE))) {
                        bestError = error
                        bestRoute = WalkRoute(
                            startPoint = startPoint,
                            totalDistanceMeters = totalDistance,
                            waypoints = allPoints,
                            turnInstructions = allInstructions,
                            estimatedTimeMinutes = (totalDistance / 1000.0 / 5.0 * 60).toInt()
                        )
                    }
                } else {
                    Log.d("RouteGenerator", "Attempt $attempt ($routeType) failed: failed=$failed, lowQuality=$hasLowQualitySegment, points=${allPoints.size}")
                }
            }

            bestRoute ?: buildWalkRoute(startPoint, targetDistanceKm)
        }
    }
}
