package com.oni3xe.oniplayer.data

import android.content.SharedPreferences

/** [preset] is a built-in preset index, or [CUSTOM] for the user's band levels in [custom] (millibels). */
data class EqSettings(val enabled: Boolean = false, val preset: Int = CUSTOM, val custom: List<Int> = emptyList()) {
    companion object {
        const val CUSTOM = -1

        fun encode(s: EqSettings) = "${if (s.enabled) 1 else 0};${s.preset};${s.custom.joinToString(",")}"

        fun decode(text: String?): EqSettings {
            val parts = text?.split(';') ?: return EqSettings()
            if (parts.size != 3) return EqSettings()
            return EqSettings(
                enabled = parts[0] == "1",
                preset = parts[1].toIntOrNull()?.coerceAtLeast(CUSTOM) ?: CUSTOM,
                custom = parts[2].split(',').mapNotNull { it.trim().toIntOrNull() },
            )
        }
    }
}

class EqStore(private val prefs: SharedPreferences) {
    fun load(): EqSettings = EqSettings.decode(prefs.getString(KEY, null))
    fun save(s: EqSettings) = prefs.edit().putString(KEY, EqSettings.encode(s)).apply()

    private companion object {
        const val KEY = "eq"
    }
}
