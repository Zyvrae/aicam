package io.github.zyvrae.aicam.design

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.staticCompositionLocalOf

enum class Feel { Detent, Stop, Merged, Shutter, Level }

fun interface Haptics { fun play(feel: Feel) }

val LocalHaptics = staticCompositionLocalOf { Haptics { } }

/** Crisp primitives where the motor supports them, timed pulses where it does not. */
class PhoneHaptics(context: Context) : Haptics {
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)

    private val effects: Map<Feel, VibrationEffect> = Feel.entries.associateWith(::effect)

    override fun play(feel: Feel) { if (vibrator.hasVibrator()) vibrator.vibrate(effects.getValue(feel)) }

    private fun effect(feel: Feel): VibrationEffect {
        if (Build.VERSION.SDK_INT >= 30 &&
            vibrator.areAllPrimitivesSupported(Composition.PRIMITIVE_TICK, Composition.PRIMITIVE_CLICK)
        ) {
            val c = VibrationEffect.startComposition()
            return when (feel) {
                Feel.Detent -> c.addPrimitive(Composition.PRIMITIVE_TICK, .35f)
                Feel.Stop -> c.addPrimitive(Composition.PRIMITIVE_CLICK, .55f)
                Feel.Merged -> c.addPrimitive(Composition.PRIMITIVE_CLICK, 1f)
                Feel.Shutter -> c.addPrimitive(Composition.PRIMITIVE_CLICK, .8f).addPrimitive(Composition.PRIMITIVE_TICK, .5f, 60)
                Feel.Level -> c.addPrimitive(Composition.PRIMITIVE_TICK, .7f).addPrimitive(Composition.PRIMITIVE_TICK, .7f, 50)
            }.compose()
        }
        return when (feel) {
            Feel.Detent -> pulse(8, 60)
            Feel.Stop -> pulse(14, 130)
            Feel.Merged -> pulse(28, 255)
            Feel.Shutter -> VibrationEffect.createWaveform(longArrayOf(0, 18, 50, 10), -1)
            Feel.Level -> VibrationEffect.createWaveform(longArrayOf(0, 10, 45, 10), -1)
        }
    }

    private fun pulse(ms: Long, strength: Int) = VibrationEffect.createOneShot(ms, strength)
}
