package com.carcarehelper.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carcarehelper.app.settings.ThemeSetting
import com.carcarehelper.app.ui.shell.AppShell
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * AppCompatActivity (not ComponentActivity) so the appcompat per-app-locale
 * machinery applies the user's language choice — including the activity
 * recreation after [com.carcarehelper.app.settings.LocaleApplier] applies it.
 * All UI is Compose; the AppCompat base only provides the locale/delegate
 * plumbing and requires an AppCompat-descendant theme in themes.xml.
 */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val themeSettingsStore = (application as CarCareApp).container.themeSettingsStore
        setContent {
            val setting by themeSettingsStore.setting.collectAsStateWithLifecycle()
            CarCareHelperTheme(
                darkTheme =
                    when (setting) {
                        ThemeSetting.SYSTEM -> isSystemInDarkTheme()
                        ThemeSetting.LIGHT -> false
                        ThemeSetting.DARK -> true
                    },
            ) {
                AppShell()
            }
        }
    }
}
