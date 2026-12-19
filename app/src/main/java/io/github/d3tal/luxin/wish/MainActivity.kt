package io.github.d3tal.luxin.wish

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.d3tal.luxin.wish.adb.AdbForegroundService
import io.github.d3tal.luxin.wish.adb.AdbSessionRepository
import io.github.d3tal.luxin.wish.adb.DiagnosticLogStore
import io.github.d3tal.luxin.wish.adb.LuxinAdbConnectionManager
import io.github.d3tal.luxin.wish.contract.LuxinWishContract
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.ui.WishExporterScreen
import io.github.d3tal.luxin.wish.ui.theme.LuxinTheme

class MainActivity : ComponentActivity() {

    private var isModuleMode by mutableStateOf(false)
    private var resolvedDarkTheme by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        updateLaunchMode(intent)
        AdbSessionRepository.setPaired(LuxinAdbConnectionManager.isPaired(this))
        DiagnosticLogStore.log(
            "Init",
            "moduleMode=$isModuleMode caller=${callingPackage ?: "standalone"} " +
                "android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) " +
                "device=${Build.MANUFACTURER} ${Build.MODEL}"
        )

        setContent {
            val darkTheme = resolvedDarkTheme
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme }
                )
                onDispose {}
            }

            LuxinTheme(darkTheme = darkTheme) {
                WishExporterScreen(
                    isModuleMode = isModuleMode,
                    onCancel = {
                        AdbForegroundService.stop(this)
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onDeliverResult = { parsed, sourceMethod, capturedAtMs ->
                        deliverToLuxin(parsed, sourceMethod, capturedAtMs)
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Preserve module mode if returning from a foreground service notification tap
        if (LuxinWishContract.isLuxinAction(intent.action) || callingActivity != null) {
            updateLaunchMode(intent)
        }
    }

    private fun updateLaunchMode(launchIntent: Intent?) {
        isModuleMode = callingActivity != null || LuxinWishContract.isLuxinAction(launchIntent?.action)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        resolvedDarkTheme = if (launchIntent?.hasExtra(LuxinWishContract.EXTRA_DARK_THEME) == true) {
            launchIntent.getBooleanExtra(LuxinWishContract.EXTRA_DARK_THEME, systemDark)
        } else {
            systemDark
        }
    }

    private fun deliverToLuxin(
        parsed: ParsedWishUrl,
        sourceMethod: String,
        capturedAtMs: Long
    ) {
        AdbForegroundService.stop(this)
        val resultIntent = LuxinWishContract.buildResultIntent(
            parsed = parsed,
            sourceMethod = sourceMethod,
            capturedAtMs = capturedAtMs
        )
        DiagnosticLogStore.log("Result", "Передача URL в Luxin (source=$sourceMethod, server=${parsed.server.name})")
        setResult(RESULT_OK, resultIntent)
        finish()
    }
}
