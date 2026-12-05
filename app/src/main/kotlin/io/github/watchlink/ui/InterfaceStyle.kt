package io.github.watchlink.ui

/** Local presentation preference only; never sent to LSPosed hosts. */
internal enum class InterfaceStyle(val preferenceValue: String, val title: String) {
    MIUIX("miuix", "Miuix"),
    COUI("coui", "COUI"),
    ;

    companion object {
        val Default = COUI

        fun fromPreference(value: String?): InterfaceStyle =
            entries.firstOrNull { it.preferenceValue == value } ?: Default
    }
}
