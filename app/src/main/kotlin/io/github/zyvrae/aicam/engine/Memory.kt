package io.github.zyvrae.aicam.engine

import android.content.Context
import androidx.core.content.edit
import java.util.UUID

/** The few things the app remembers. */
interface Memory {
    /** The user knows that a scan sends a picture, and agreed. */
    var told: Boolean
    var autoZoom: Boolean
    /** The photo is taken by itself once everything is right. */
    var autoShutter: Boolean
    /** Every photo goes to the phone's gallery without a question. */
    var saveAll: Boolean
    /** The user knows that their voice may go to the provider of the phone's speech service, and agreed. */
    var voiceTold: Boolean
    /** What was measured about stretched pictures, as [Shapes] wrote it. */
    var shapes: String
    /** What the user chose about them. */
    var ownShapes: String
    /** A Look is put on new photos by itself. */
    var autoLook: Boolean
    /** Cleaning leaves a trace of grain, even in little light. */
    var natural: Boolean
    /** Names of favourite Looks, one on each line. */
    var hearts: String
    /** The user has read where photos go. */
    var album: Boolean
    /** Scans left on [leftDay], as the Worker last said. Days count from 1970, as the limit starts anew at 00:00 UTC. */
    var left: Int
    var leftDay: Int

    /** Forgets everything when the app closes. */
    class Short(override var told: Boolean = true, override var autoZoom: Boolean = true, override var saveAll: Boolean = false) : Memory {
        override var autoShutter = false
        override var voiceTold = false
        override var album = true
        override var shapes = ""
        override var ownShapes = ""
        override var autoLook = false
        override var natural = false
        override var hearts = ""
        override var left = 0
        override var leftDay = 0
    }
}

class PhoneMemory(context: Context) : Memory {
    private val kept = context.getSharedPreferences("aicam", Context.MODE_PRIVATE)
    override var told by flag("coach_told", false)
    override var autoZoom by flag("auto_zoom", true)
    override var autoShutter by flag("auto_shutter", false)
    override var saveAll by flag("save_all", false)
    override var voiceTold by flag("voice_told", false)
    override var album by flag("album_told", false)
    // Under a new name: build 10 took the nearest usual amount and used it in every light and zoom, build 9 blamed the wrong picture.
    override var shapes: String
        get() = kept.getString("real_shapes", null).orEmpty()
        set(v) = kept.edit { putString("real_shapes", v); remove("measured_shapes"); remove("proven_shapes"); remove("shapes"); remove("sizes") }
    override var ownShapes: String
        get() = kept.getString("own_shapes", null).orEmpty()
        set(v) = kept.edit { putString("own_shapes", v) }
    override var autoLook by flag("auto_look", false)
    override var natural by flag("clean_natural", false)
    override var hearts: String
        get() = kept.getString("hearts", null).orEmpty()
        set(v) = kept.edit { putString("hearts", v) }
    override var left by number("scans_left")
    override var leftDay by number("scans_left_day")

    /** Random, made on this phone, and tied to nothing. Read off the main thread. */
    val install: String get() = synchronized(this) {
        kept.getString("install", null) ?: UUID.randomUUID().toString().also { id -> kept.edit { putString("install", id) } }
    }

    private fun number(name: String) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = kept.getInt(name, 0)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) = kept.edit { putInt(name, value) }
    }

    private fun flag(name: String, first: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = kept.getBoolean(name, first)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = kept.edit { putBoolean(name, value) }
    }
}
