package com.oni3xe.oniplayer.data

import android.content.Context
import android.content.SharedPreferences

/** App settings: the SAF root folder. */
class Prefs(context: Context) {
    val raw: SharedPreferences = context.applicationContext.getSharedPreferences("oniplayer", Context.MODE_PRIVATE)

    var rootUri: String?
        get() = raw.getString("root", null)
        set(value) = raw.edit().putString("root", value).apply()
}
