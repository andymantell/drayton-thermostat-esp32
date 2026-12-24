package io.github.andymantell.thermostat.pushtest

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the test has found so far, kept on the phone so that it survives the app being closed. */
class Results(context: Context) {
    val prefs = context.applicationContext.getSharedPreferences("results", Context.MODE_PRIVATE)

    /** Where to send messages, as JSON. Null until Google has given the phone an address. */
    var address: String?
        get() = prefs.getString("address", null)
        set(value) = prefs.edit().putString("address", value).apply()

    var problem: String?
        get() = prefs.getString("problem", null)
        set(value) = prefs.edit().putString("problem", value).apply()

    /** One line for each message, oldest first. */
    val log: String get() = prefs.getString("log", "").orEmpty()

    @Synchronized
    fun add(line: String) {
        val time = SimpleDateFormat("EEE HH:mm:ss", Locale.UK).format(Date())
        prefs.edit().putString("log", "$log$time  $line\n").commit()
    }
}
