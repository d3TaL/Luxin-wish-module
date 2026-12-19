package io.github.d3tal.luxin.wish.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ModulePreferences(
    val readWithoutAdbEnabled: Boolean = false,
    val autoReadOnLuxinLaunch: Boolean = true,
    val autoDeliverToLuxin: Boolean = true,
    val hasReadLogsPermission: Boolean = false
) {
    val isNoAdbReady: Boolean
        get() = readWithoutAdbEnabled && hasReadLogsPermission
}

/**
 * Persistent preferences for the Wish URL module (no-ADB READ_LOGS mode and Luxin launch behavior).
 */
object ModulePrefsStore {

    private const val PREFS_NAME = "luxin_wish_module_prefs"
    private const val KEY_READ_WITHOUT_ADB = "read_without_adb_enabled"
    private const val KEY_AUTO_READ_ON_LUXIN_LAUNCH = "auto_read_on_luxin_launch"
    private const val KEY_AUTO_DELIVER_TO_LUXIN = "auto_deliver_to_luxin"

    private val _state = MutableStateFlow(ModulePreferences())
    val state: StateFlow<ModulePreferences> = _state.asStateFlow()

    fun refresh(context: Context): ModulePreferences {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasPerm = checkReadLogsPermission(appCtx)
        val loaded = ModulePreferences(
            readWithoutAdbEnabled = prefs.getBoolean(KEY_READ_WITHOUT_ADB, false),
            autoReadOnLuxinLaunch = prefs.getBoolean(KEY_AUTO_READ_ON_LUXIN_LAUNCH, true),
            autoDeliverToLuxin = prefs.getBoolean(KEY_AUTO_DELIVER_TO_LUXIN, true),
            hasReadLogsPermission = hasPerm
        )
        _state.value = loaded
        return loaded
    }

    fun setReadWithoutAdbEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_READ_WITHOUT_ADB, enabled)
            .apply()
        refresh(appCtx)
    }

    fun setAutoReadOnLuxinLaunch(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_READ_ON_LUXIN_LAUNCH, enabled)
            .apply()
        refresh(appCtx)
    }

    fun setAutoDeliverToLuxin(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_DELIVER_TO_LUXIN, enabled)
            .apply()
        refresh(appCtx)
    }

    fun checkReadLogsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.READ_LOGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun adbGrantCommand(context: Context): String =
        "adb shell pm grant ${context.packageName} android.permission.READ_LOGS"
}
