package io.github.zyvrae.aicam.engine

import android.content.Context
import androidx.core.content.edit
import java.util.UUID

/** The few things the app remembers. */
interface Memory {
    /** The user knows that a scan sends a picture, and agreed. */
    var told: Boolean
    var autoZoom: Boolean

    /** Forgets everything when the app closes. */
    class Short(override var told: Boolean = true, override var autoZoom: Boolean = true) : Memory
}

class PhoneMemory(context: Context) : Memory {
    private val kept = context.getSharedPreferences("aicam", Context.MODE_PRIVATE)
    override var told by flag("coach_told", false)
    override var autoZoom by flag("auto_zoom", true)

    /** Random, made on this phone, and tied to nothing. Read off the main thread. */
    val install: String get() = synchronized(this) {
        kept.getString("install", null) ?: UUID.randomUUID().toString().also { id -> kept.edit { putString("install", id) } }
    }

    private fun flag(name: String, first: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = kept.getBoolean(name, first)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = kept.edit { putBoolean(name, value) }
    }
}
