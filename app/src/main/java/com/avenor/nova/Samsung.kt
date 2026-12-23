package com.avenor.nova

/**
 * Nova lives on a Samsung Galaxy S23 FE (One UI). Samsung names and places things differently from plain
 * Android (the test phone), so on a Samsung she gets this map of where things are.
 */
object Samsung {
    val isSamsung: Boolean get() = android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    const val GUIDE = """This phone is a Samsung Galaxy (One UI). Samsung names differ from plain Android:
- Airplane mode is called "Flight mode". Wi-Fi, Bluetooth, Flight mode, Mobile hotspot and NFC are under Settings > Connections.
- Android version: Settings > About phone > Software information.
- Touch sounds and keypad tones: Settings > Sounds and vibration > the row that starts with "System sound" ("Touch interactions", "Dialing keypad").
- Battery percentage: Settings > Notifications > Advanced settings > "Show battery percentage".
- Dark mode: Settings > Display > "Dark" (a choice between Light and Dark, not a switch), or the "Dark mode" tile in the quick panel.
- Battery: Settings > Battery (older phones: "Battery and device care"). Storage: Settings > Battery and device care > Storage, or "Device care".
- An app's notifications: Settings > Notifications > App notifications. App info: Settings > Apps > the app.
- Screen timeout and font size: Settings > Display. Sounds: "Sounds and vibration". Lock screen: "Lock screen and AOD".
- Quick panel: one swipe down shows a few tiles; press quick_settings for all of them. Tiles have pages (swipe sideways).
- Samsung's own apps: Samsung Internet (browser), My Files, Gallery, Samsung Notes, Messages, Phone, Contacts, Clock, Calendar.
- Edge panels and Bixby can pop up by accident: press back to close them.
- open_settings jumps straight to most pages here too: use it instead of tapping through menus."""
}
