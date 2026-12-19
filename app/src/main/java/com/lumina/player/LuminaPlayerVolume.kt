package com.lumina.player

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import kotlin.math.log10
import kotlin.math.roundToInt

internal val luminaVolumeCaps = listOf(100, 125, 150, 175, 200)
internal const val LUMINA_VOLUME_CAP_KEY = "player_volume_cap"

internal fun luminaVolumeCap(percent: Int): Float =
    (percent.takeIf { it in luminaVolumeCaps } ?: 200) / 100f

internal data class LuminaVolumeTarget(val systemIndex: Int, val multiplier: Float)

/** Normal levels follow Android's native step count. Amplification never changes system volume beyond max. */
internal fun luminaVolumeTarget(value: Float, cap: Float, minIndex: Int, maxIndex: Int): LuminaVolumeTarget {
    val level = (value.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, cap.coerceIn(1f, 2f))
    val steps = (maxIndex - minIndex).coerceAtLeast(0)
    return LuminaVolumeTarget(minIndex + (level.coerceAtMost(1f) * steps).roundToInt(), level.coerceAtLeast(1f))
}

internal fun luminaVolumeFraction(index: Int, minIndex: Int, maxIndex: Int): Float =
    if (maxIndex <= minIndex) 1f else ((index - minIndex).toFloat() / (maxIndex - minIndex)).coerceIn(0f, 1f)

internal fun luminaGainMillibels(multiplier: Float): Int =
    (2000.0 * log10(multiplier.coerceIn(1f, 2f).toDouble())).roundToInt()

internal data class LuminaVolumeState(val level: Float, val maximum: Float, val systemFixed: Boolean)

/**
 * System STREAM_MUSIC below 100%, session-local LoudnessEnhancer above it.
 * LoudnessEnhancer compresses material that exceeds the PCM range; the target is capped at +6.02 dB.
 * Never create an output-mix effect (session 0) or retain one after releasing the player.
 */
internal class LuminaPlayerVolume(context: Context, private val cap: Float) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val stream = AudioManager.STREAM_MUSIC
    private var sessionId = 0
    private var effect: LoudnessEnhancer? = null
    private var multiplier = 1f
    private var unavailable = false

    private fun bounds(manager: AudioManager): Pair<Int, Int> {
        val maximum = manager.getStreamMaxVolume(stream)
        val minimum = if (android.os.Build.VERSION.SDK_INT >= 28) manager.getStreamMinVolume(stream) else 0
        return minimum.coerceAtMost(maximum) to maximum
    }

    fun attach(id: Int) {
        if (sessionId == id) return
        val previousBoost = multiplier
        close()
        sessionId = id
        unavailable = false
        if (previousBoost > 1f && snapshot().level >= 1f) set(previousBoost)
    }

    fun snapshot(): LuminaVolumeState {
        val manager = audio ?: return LuminaVolumeState(1f, 1f, true)
        return runCatching {
            val (min, max) = bounds(manager)
            val index = manager.getStreamVolume(stream)
            val fixed = manager.isVolumeFixed || max <= min
            if (index < max || fixed || effect?.hasControl() == false) stopBoost()
            val top = if (sessionId > 0 && !unavailable && !fixed) cap else 1f
            val actual = if (multiplier > 1f) multiplier else luminaVolumeFraction(index, min, max)
            LuminaVolumeState(actual, top, fixed)
        }.getOrElse {
            stopBoost()
            LuminaVolumeState(1f, 1f, true)
        }
    }

    fun set(value: Float): LuminaVolumeState {
        val manager = audio ?: return snapshot()
        val state = snapshot()
        if (state.systemFixed) return state
        runCatching {
            val (min, max) = bounds(manager)
            val target = luminaVolumeTarget(value, state.maximum, min, max)
            if (target.multiplier <= 1f) stopBoost()
            if (manager.getStreamVolume(stream) != target.systemIndex)
                manager.setStreamVolume(stream, target.systemIndex, 0)
            // Android/OEM safe-volume rules can decline the increase: never boost around them.
            if (target.multiplier > 1f && manager.getStreamVolume(stream) == max)
                applyBoost(target.multiplier)
        }
        return snapshot()
    }

    private fun applyBoost(value: Float) {
        if (unavailable || sessionId <= 0 || value == multiplier) return
        val ok = runCatching {
            val enhancer = effect ?: LoudnessEnhancer(sessionId).also { effect = it }
            check(enhancer.hasControl())
            enhancer.setTargetGain(luminaGainMillibels(value))
            if (!enhancer.enabled) check(enhancer.setEnabled(true) == 0)
        }.isSuccess
        if (ok) multiplier = value else {
            unavailable = true
            close()
        }
    }

    private fun stopBoost() {
        if (multiplier == 1f) return
        multiplier = 1f
        val enhancer = effect ?: return
        if (runCatching { enhancer.setEnabled(false) }.getOrNull() != 0) close()
    }

    fun close() {
        multiplier = 1f
        effect?.let { runCatching { it.release() } }
        effect = null
    }
}
