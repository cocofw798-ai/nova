package com.avenor.nova

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/** For voice.sh and lock.sh only: "Hey Nova" on, as if you flipped the switch in her settings. */
@RunWith(AndroidJUnit4::class)
class VoiceSetup {
    @Test fun wakeWordOn() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("wake_word", true).putBoolean("wake_low_battery", false).commit()
        NovaHome.offer(c, true); Thread.sleep(1500) // only the app itself may switch this on
    }
    @Test fun lockOn() { LockScreen.set(InstrumentationRegistry.getInstrumentation().targetContext, true); Thread.sleep(800) }
}
