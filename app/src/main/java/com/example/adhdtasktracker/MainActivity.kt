package com.example.adhdtasktracker

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.*
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import android.Manifest
import androidx.core.net.toUri
import androidx.core.content.edit

/**
 * The main entry point for the ADHD Task Tracker application.
 *
 * This Activity implements a Single Page Application (SPA) architecture by acting as a native
 * container for a [WebView]. It facilitates the bridge between the web-based UI (HTML/JS)
 * and native Android system services such as [AlarmManager] and [DownloadManager].
 *
 * Key responsibilities:
 * - Hosting the local `index.html` assets.
 * - Providing a JavaScript interface for system-level alarm scheduling.
 * - Managing file downloads (XML exports).
 * - Handling hardware back button navigation within the WebView.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView

    /**
     * Initializes the Activity, sets up the WebView, and configures native bridges.
     *
     * @param savedInstanceState If the activity is being re-initialized after previously being
     * shut down then this Bundle contains the data it most recently supplied.
     */
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize notification infrastructure for alarms
        createNotificationChannel()

        // Request notification permission for Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        // WebView Setup: Configure for Local Assets and JavaScript interoperability
        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.builtInZoomControls = false
        webView.settings.displayZoomControls = false

        // JavaScript Bridge: Exposes the WebAppInterface class as 'AndroidAlarm' in window
        // This is a critical component of the JS-to-Native bridge for scheduling task reminders.
        webView.addJavascriptInterface(WebAppInterface(this), "AndroidAlarm")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("ADHD Task Tracker")
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result?.confirm()
                    }
                    .setOnCancelListener {
                        result?.confirm()
                    }
                    .setCancelable(false)
                    .create()
                    .show()
                return true
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("ADHD Task Tracker")
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result?.confirm()
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        result?.cancel()
                    }
                    .setOnCancelListener {
                        result?.cancel()
                    }
                    .setCancelable(false)
                    .create()
                    .show()
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith("file:///android_asset/")) {
                    return false // Stay within the app for local assets
                }
                // Delegate external navigation to the system browser for security
                try {
                    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Cannot open link", Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }

        // File Download Handler: Standard downloads via Android DownloadManager
        webView.setDownloadListener { url, _, _, mimeType, _ ->
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimeType ?: "application/octet-stream")
                request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
                )
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager)
                    .enqueue(request)
            } catch (_: Exception) {
                Toast.makeText(this, "Could not download file.", Toast.LENGTH_SHORT).show()
            }
        }

        // Back Navigation Handler: Redirects back button to WebView history if available
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            },
        )

        // Entry point: Load the local dashboard
        webView.loadUrl("file:///android_asset/index.html")
    }

    /**
     * Creates a notification channel for task alarms, required for Android 8.0 (API 26) and above.
     *
     * This defines the "ADHD Task Alarms" category, allowing users to customize notification
     * behavior (sound, vibration, importance) via system settings.
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "ADHD Task Alarms"
            val descriptionText = "Notifications for scheduled tasks"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel("ADHD_ALARM_CHANNEL", name, importance).apply {
                description = descriptionText
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 250, 250)
            }
            val notificationManager: NotificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Extracts application storage data from WebView, parses it, and exports it as valid XML structure data.
     */
    private fun exportStateAsXml() {
        webView.evaluateJavascript("window.localStorage.getItem('adhd-task-tracker-shared-v1');") { jsonStr ->
            try {
                if (jsonStr != null && jsonStr != "null" && jsonStr.trim().isNotEmpty()) {
                    val cleanJson = org.json.JSONTokener(jsonStr).nextValue() as? String ?: jsonStr
                    val safeJson = cleanJson.replace("]]>", "]]]]><![CDATA[>")

                    val xmlBuilder = StringBuilder()
                    xmlBuilder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                    xmlBuilder.append("<adhd_task_tracker_backup>\n")
                    xmlBuilder.append("  <export_timestamp>${System.currentTimeMillis()}</export_timestamp>\n")
                    xmlBuilder.append("  <raw_state_payload><![CDATA[$safeJson]]></raw_state_payload>\n")
                    xmlBuilder.append("</adhd_task_tracker_backup>")

                    val xmlContent = xmlBuilder.toString()

                    val sendIntent = Intent().apply {
                        action = Intent.ACTION_SEND
                        putExtra(Intent.EXTRA_TEXT, xmlContent)
                        type = "text/xml"
                    }
                    val shareIntent = Intent.createChooser(sendIntent, "Export ADHD Tasks Data via XML")
                    startActivity(shareIntent)
                } else {
                    Toast.makeText(this, "No data available to export.", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "XML export failed to process data.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Bridge class that exposes native Android functionality to the JavaScript environment.
     *
     * Injected into the WebView as `window.AndroidAlarm`.
     *
     * @property mContext The context used to access system services like [AlarmManager].
     */
    inner class WebAppInterface(private val mContext: Context) {
        
        /**
         * Schedules a system-level alarm for a task.
         *
         * This uses [AlarmManager] to ensure the reminder triggers even if the app is
         * in the background or the device is idle.
         *
         * @param label The text to display in the notification (e.g., the task name).
         * @param timeInMillis The absolute time in milliseconds when the alarm should trigger.
         * @param id A unique identifier for the alarm to prevent overwriting other task reminders.
         */
        @JavascriptInterface
        fun setAlarm(label: String, timeInMillis: Long, id: Int) {
            // Persist alarm metadata with key names to SharedPreferences for background boot recovery
            val prefs = mContext.getSharedPreferences("ADHD_ALARMS_BACKUP", Context.MODE_PRIVATE)
            prefs.edit {
                putString("${id}_label", label)
                    .putLong("${id}_time", timeInMillis)
            }

            val alarmManager = mContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            
            // Intent to trigger the AlarmReceiver component
            val intent = Intent(mContext, AlarmReceiver::class.java).apply {
                putExtra("ALARM_LABEL", label)
                putExtra("ALARM_ID", id)
            }
            
            val pendingIntent = PendingIntent.getBroadcast(
                mContext, 
                id, 
                intent, 
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Handling Android 12+ (API 31) exact alarm restrictions
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        timeInMillis,
                        pendingIntent
                    )
                } else {
                    // Prompt for exact alarm permission once if not asked before
                    val askedExact = prefs.getBoolean("ASKED_EXACT", false)
                    if (!askedExact) {
                        prefs.edit {putBoolean("ASKED_EXACT", true)}
                        runOnUiThread {
                            try {
                                val promptIntent = Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                    data = "package:$packageName".toUri()
                                }
                                startActivity(promptIntent)
                            } catch (e: Exception) {
                                // Ignore if device doesn't support the intent
                            }
                        }
                    }
                    
                    // Fallback to non-exact if permission is missing
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        timeInMillis,
                        pendingIntent
                    )
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    timeInMillis,
                    pendingIntent
                )
            }
        }

        /**
         * Cancels a specific task alarm scheduled by this application.
         *
         * @param id The unique identifier for the alarm to be cancelled.
         */
        @JavascriptInterface
        fun cancelAlarm(id: Int) {
            // Remove alarm metadata from SharedPreferences
            val prefs = mContext.getSharedPreferences("ADHD_ALARMS_BACKUP", Context.MODE_PRIVATE)
            prefs.edit {
                remove("${id}_label")
                    .remove("${id}_time")
                    .remove(id.toString())
                }

            val alarmManager = mContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(mContext, AlarmReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                mContext, 
                id, 
                intent, 
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
        }

        @JavascriptInterface
        fun triggerExport() {
            runOnUiThread {
                exportStateAsXml()
            }
        }
    }
}
