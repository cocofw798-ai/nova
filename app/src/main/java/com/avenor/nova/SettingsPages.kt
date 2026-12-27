package com.avenor.nova

import android.provider.Settings

/**
 * Shortcuts straight to settings pages. They work on Samsung (One UI) too, so she never has to find
 * "Software information" or "Battery and device care" by scrolling through menus.
 */
object SettingsPages {
    private val PAGES = linkedMapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        "mobile_data" to Settings.ACTION_DATA_ROAMING_SETTINGS,
        "hotspot" to "android.settings.TETHER_SETTINGS",
        "nfc" to Settings.ACTION_NFC_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "text_size" to "android.settings.TEXT_READING_SETTINGS",
        "dark_mode" to "android.settings.DARK_THEME_SETTINGS",
        "screen_timeout" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "do_not_disturb" to "android.settings.ZEN_MODE_SETTINGS",
        "notifications" to "android.settings.NOTIFICATION_SETTINGS",
        "app_notifications" to "android.settings.ALL_APPS_NOTIFICATION_SETTINGS",
        "color_inversion" to "android.settings.COLOR_INVERSION_SETTINGS",
        "color_correction" to "com.android.settings.ACCESSIBILITY_COLOR_SPACE_SETTINGS",
        "extra_dim" to "android.settings.REDUCE_BRIGHT_COLORS_SETTINGS",
        "captions" to Settings.ACTION_CAPTIONING_SETTINGS,
        "battery" to android.content.Intent.ACTION_POWER_USAGE_SUMMARY,
        "battery_saver" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "default_apps" to Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "security" to Settings.ACTION_SECURITY_SETTINGS,
        "privacy" to Settings.ACTION_PRIVACY_SETTINGS,
        "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        "date_time" to Settings.ACTION_DATE_SETTINGS,
        "language" to Settings.ACTION_LOCALE_SETTINGS,
        "keyboard" to Settings.ACTION_INPUT_METHOD_SETTINGS,
        "about" to Settings.ACTION_DEVICE_INFO_SETTINGS,
        "accounts" to Settings.ACTION_SYNC_SETTINGS,
        "developer" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
    )
    /** Other words people (and AIs) use for the same pages. */
    private val ALIASES = mapOf(
        "internet" to "wifi", "wi-fi" to "wifi", "flight" to "airplane", "flight_mode" to "airplane", "airplane_mode" to "airplane",
        "data" to "mobile_data", "tethering" to "hotspot", "dark" to "dark_mode", "dark_theme" to "dark_mode", "theme" to "dark_mode",
        "timeout" to "screen_timeout", "brightness" to "display", "font" to "text_size", "font_size" to "text_size", "display_size" to "text_size", "volume" to "sound",
        "ringtone" to "sound", "dnd" to "do_not_disturb", "power" to "battery", "battery_percentage" to "battery",
        "about_phone" to "about", "software_information" to "about", "android_version" to "about", "phone_info" to "about", "device_info" to "about", "mac" to "about", "mac_address" to "about", "wifi_mac_address" to "about", "ip_address" to "about", "imei" to "about", "serial_number" to "about", "build_number" to "about", "model" to "about", "status" to "about",
        "applications" to "apps", "gps" to "location", "lock_screen" to "security", "date" to "date_time", "time" to "date_time",
        "languages" to "language", "keyboards" to "keyboard",
    )
    /** A switch in Settings: the pages it may be on (Android, Samsung) and what its row is called there. [unfold]: what to tap first, one after the other. */
    class Row(val said: Regex, val pages: List<String>, val labels: List<String>, val hidden: String = "", val unfold: String = "")
    private fun row(said: String, pages: String, vararg labels: String) = Row(Regex("^(?:the |my )?(?:$said)$"), pages.split(' '), labels.toList())
    private val ROWS = listOf(
        row("battery (?:percentage|percent|level)(?: (?:in|on) (?:the |my )?(?:status bar|screen|top))?", "battery notifications", "battery percentage", "show battery percentage"),
        row("(?:tap|touch)(?: (?:and|&) click)? sounds?", "sound", "tap & click sounds", "tap and click sounds", "touch sounds", "touch interactions"),
        row("(?:dial ?pad|keypad|dialing|dialling) (?:tones?|sounds?)", "sound", "dial pad tones", "dialing keypad", "dialling keypad"),
        row("screen lock(?:ing)? sounds?", "sound", "screen locking sound", "screen lock/unlock"),
        row("(?:color|colour)s? inversion|inverted (?:colors|colours)", "color_inversion accessibility", "use color inversion", "use colour inversion", "color inversion", "colour inversion"),
        row("(?:color|colour)s? correction", "color_correction accessibility", "use color correction", "use colour correction", "color correction", "colour correction"),
        // Its switch only shows once you tap its name.
        Row(Regex("^(?:the |my )?adaptive battery$"), listOf("battery_saver", "battery"), listOf("use adaptive battery", "adaptive battery"), unfold = "Adaptive battery"),
        // Its own page on Android; on Samsung a switch one page into Accessibility. (Two exams in a row she looked for it for three minutes.)
        Row(Regex("^(?:the |my )?extra[- ]dim(?: mode| screen| setting)?$"), listOf("extra_dim", "accessibility"), listOf("use extra dim", "extra dim", "make the screen extra dim"), unfold = "Visibility enhancements|Vision enhancements|Extra dim"),
        row("bold (?:text|font|letters)", "text_size display", "bold text", "bold font"),
        row("(?:little |small )?(?:notification|app icon) (?:dots?|badges?)(?: on (?:the |my )?app icons?)?", "notifications", "notification dot on app icon", "notification dots", "app icon badges"),
        // Android 14 keeps these two from every assistant app (they're not in what it lets her read), so she opens the page and says so.
        Row(Regex("^(?:the |my )?(?:automatic time ?zone|time ?zone (?:automatically|by itself))$"), listOf("date_time"), listOf("set time zone automatically", "automatic time zone"), "Set automatically\" under Time zone"),
        Row(Regex("^(?:the |my )?(?:automatic (?:date and time|date & time|time|date|clock))$"), listOf("date_time"), listOf("set time automatically", "automatic date and time"), "Set time automatically\""),
        // The same for the Privacy page: it says who has full access to the phone, so it's kept from exactly those apps. (In her exam she spent three minutes on it.)
        Row(Regex("^(?:the |my )?(?:show(?:ing)? (?:my |the )?passwords?(?: (?:while|when|as) (?:i'm |i am |i )?(?:typing|type))?|visible passwords?|passwords? visible)$"), listOf("privacy"), listOf("show passwords", "make passwords visible"), "Show passwords\""),
        row("captions?(?: (?:under|in) (?:the )?caption preferences)?|subtitles", "captions", "show captions", "use captions"),
        row("(?:24|twenty[- ]four)[- ]hours? (?:clock|format|time)", "date_time", "use 24-hour format", "24-hour"),
        row("(?:high contrast text|high contrast fonts?)", "text_size accessibility", "high contrast text", "high contrast fonts"),
    )
    /** Capitals or not: AIs write "Touch sounds". */
    fun row(said: String): Row? = said.trim().lowercase().replace('\u2011', '-').let { s -> ROWS.firstOrNull { it.said.matches(s) } }
    val NAMES: String get() = PAGES.keys.joinToString(", ")

    fun action(page: String): String? {
        val p = page.lowercase().trim().replace(' ', '_').replace('-', '_').removeSuffix("_settings").removeSuffix("_page")
        return PAGES[p] ?: ALIASES[p]?.let { PAGES[it] } ?: ALIASES[p.replace('_', '-')]?.let { PAGES[it] }
    }
}
