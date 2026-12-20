package com.avenor.nova

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Picture of the new "Backup brains" part of Settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1300dp-night-xxhdpi")
class BackupShotTest {
    @get:Rule val rule = createComposeRule()

    @Test fun backups() {
        val c: Context = ApplicationProvider.getApplicationContext()
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("key_cerebras", "demo-key").apply()
        MainActivity.backupsOpen = true
        rule.setContent {
            Column(Modifier.fillMaxSize().background(Color(0xFF160C17)).verticalScroll(rememberScrollState()).padding(22.dp)) { BackupBrains() }
        }
        rule.onRoot().captureRoboImage("screens/12_backup_brains.png")
        MainActivity.backupsOpen = false
    }
}
