package com.walk.app.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import com.walk.app.model.TurnInstruction
import com.walk.app.model.TurnType
import java.util.*

class VoiceNavigator(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech = TextToSpeech(context, this)
    private var isInitialized = false
    private var pendingUtterance: String? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.CHINESE)
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                isInitialized = true
                tts.setSpeechRate(0.9f)
                tts.setPitch(1.0f)
                pendingUtterance?.let { speak(it); pendingUtterance = null }
            }
        }
    }

    fun speak(text: String) {
        if (isInitialized) {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "walk_tts_${System.currentTimeMillis()}")
        } else {
            pendingUtterance = text
        }
    }

    fun announceTurn(instruction: TurnInstruction) {
        speak(buildTurnAnnouncement(instruction))
    }

    private fun buildTurnAnnouncement(instruction: TurnInstruction): String {
        val distanceText = formatDistance(instruction.distanceToNext)
        return when (instruction.type) {
            TurnType.STRAIGHT -> "请直行，${distanceText}后到达下一路口"
            TurnType.TURN_LEFT -> "前方${distanceText}左转"
            TurnType.TURN_RIGHT -> "前方${distanceText}右转"
            TurnType.SLIGHT_LEFT -> "前方稍向左转"
            TurnType.SLIGHT_RIGHT -> "前方稍向右转"
            TurnType.SHARP_LEFT -> "注意，前方急左转"
            TurnType.SHARP_RIGHT -> "注意，前方急右转"
            TurnType.U_TURN -> "前方请掉头"
            TurnType.CROSS_ROAD -> "请注意，前方过马路，注意来往车辆"
            TurnType.ARRIVE_START -> "恭喜您，已经回到起点，散步完成！今天走了很棒的路程！"
            TurnType.ROUNDABOUT -> "前方进入环岛"
        }
    }

    fun announceApproachingTurn(instruction: TurnInstruction, remainingDistance: Double) {
        val turnName = instruction.type.displayName
        val distanceText = formatDistance(remainingDistance)
        speak("${distanceText}后${turnName}，请提前准备")
    }

    fun announceNavigationStart(totalDistance: Double, estimatedMinutes: Int) {
        val distanceText = formatDistance(totalDistance)
        speak("导航开始，全程${distanceText}，预计步行${estimatedMinutes}分钟，祝您散步愉快")
    }

    fun announceOffRoute() { speak("您已偏离路线，请回到规划路线") }

    fun announceCrossRoad() { speak("请注意，前方需要过马路，请留意左右来车") }

    private fun formatDistance(distanceMeters: Double): String = when {
        distanceMeters < 10 -> "即将"
        distanceMeters < 100 -> "${(distanceMeters / 10).toInt() * 10}米"
        distanceMeters < 1000 -> "${(distanceMeters / 100).toInt() * 100}米"
        else -> String.format("%.1f公里", distanceMeters / 1000)
    }

    fun stop() { tts.stop() }

    fun shutdown() { tts.stop(); tts.shutdown(); isInitialized = false }
}