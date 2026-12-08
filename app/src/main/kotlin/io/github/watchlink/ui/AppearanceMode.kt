package io.github.watchlink.ui

/** Local presentation only; hosts keep their own theme. */
internal enum class AppearanceMode(val preferenceValue: String, val title: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromPreference(value: String?): AppearanceMode =
            entries.firstOrNull { it.preferenceValue == value } ?: SYSTEM
    }
}
