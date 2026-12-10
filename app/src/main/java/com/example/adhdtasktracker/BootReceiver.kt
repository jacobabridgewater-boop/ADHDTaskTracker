package com.example.adhdtasktracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit

/**
 * Automatically restores scheduled alarms upon system reboots to prevent loss of tasks.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON" || action == "com.htc.intent.action.QUICKBOOT_POWERON") {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val prefs = context.getSharedPreferences("ADHD_ALARMS_BACKUP", Context.MODE_PRIVATE)
            val allKeys = prefs.all.keys

            for (key in allKeys) {
                if (key.endsWith("_time")) {
                    val idStr = key.substring(0, key.length - 5)
                    try {
                        val id = idStr.toInt()
                        val timeInMillis = prefs.getLong(key, 0L)
                        val label = prefs.getString("${id}_label", "Task Reminder") ?: "Task Reminder"

                        if (timeInMillis > System.currentTimeMillis()) {
                            val alarmIntent = Intent(context, AlarmReceiver::class.java).apply {
                                putExtra("ALARM_LABEL", label)
                                putExtra("ALARM_ID", id)
                            }
                            val pendingIntent = PendingIntent.getBroadcast(
                                context,
                                id,
                                alarmIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                if (alarmManager.canScheduleExactAlarms()) {
                                    alarmManager.setExactAndAllowWhileIdle(
                                        AlarmManager.RTC_WAKEUP,
                                        timeInMillis,
                                        pendingIntent
                                    )
                                } else {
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
                        } else {
                            prefs.edit { remove(key).remove("${id}_label") }
                        }
                    } catch (_: Exception) {}
                } else if (!key.endsWith("_label") && prefs.all[key] is String) {
                    // Legacy pipe-delimited fallback
                    try {
                        val id = key.toInt()
                        val data = prefs.all[key] as String
                        val lastPipeIndex = data.lastIndexOf('|')
                        if (lastPipeIndex != -1) {
                            val label = data.substring(0, lastPipeIndex)
                            val timeInMillis = data.substring(lastPipeIndex + 1).toLongOrNull() ?: continue

                            if (timeInMillis > System.currentTimeMillis()) {
                                val alarmIntent = Intent(context, AlarmReceiver::class.java).apply {
                                    putExtra("ALARM_LABEL", label)
                                    putExtra("ALARM_ID", id)
                                }
                                val pendingIntent = PendingIntent.getBroadcast(
                                    context,
                                    id,
                                    alarmIntent,
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                                )

                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timeInMillis, pendingIntent)
                                } else {
                                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timeInMillis, pendingIntent)
                                }
                            } else {
                                prefs.edit {remove(key)}
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }
}
