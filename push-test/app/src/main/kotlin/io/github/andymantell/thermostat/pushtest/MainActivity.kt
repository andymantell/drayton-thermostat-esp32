package io.github.andymantell.thermostat.pushtest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.unifiedpush.android.connector.UnifiedPush

class MainActivity : Activity() {
    private val results by lazy { Results(this) }
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var shareAddress: Button
    private lateinit var shareResults: Button

    // SharedPreferences only keeps a weak reference to its listeners, so this one needs a field.
    private val refresh = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread(::show) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gap = (20 * resources.displayMetrics.density).toInt()
        status = text(18f)
        log = text(14f)
        shareAddress = button("1. Share phone address") { share(results.address.orEmpty()) }
        shareResults = button("2. Share results") { share("${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n${results.log}") }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            listOf(status, shareAddress, shareResults, button("Try again") { register() }, log).forEach(::addView)
        }
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(column)
            },
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        if (results.address == null) register()
    }

    override fun onStart() {
        super.onStart()
        results.prefs.registerOnSharedPreferenceChangeListener(refresh)
        show()
    }

    override fun onStop() {
        results.prefs.unregisterOnSharedPreferenceChangeListener(refresh)
        super.onStop()
    }

    private fun register() {
        results.problem = null
        // Always use the route built into this app, even if a UnifiedPush app such as ntfy is installed.
        UnifiedPush.saveDistributor(this, packageName)
        UnifiedPush.register(this, vapid = BuildConfig.VAPID_PUBLIC_KEY)
    }

    private fun show() {
        val problem = results.problem
        status.text = when {
            results.address != null -> "Ready. This phone has an address for messages."
            problem != null -> "Couldn't get an address: $problem"
            else -> "Asking Google Play services for an address…"
        }
        shareAddress.isEnabled = results.address != null
        shareResults.isEnabled = results.log.isNotEmpty()
        log.text = results.log.ifEmpty { "No messages yet." }
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    private fun text(size: Float) = TextView(this).apply {
        textSize = size
        setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
    }

    private fun button(label: String, onClick: (View) -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener(onClick)
    }
}
