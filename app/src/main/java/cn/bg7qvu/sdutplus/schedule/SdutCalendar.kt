package cn.bg7qvu.sdutplus.schedule

/** First Mondays recorded by Ligongtong. Unknown terms require user confirmation. */
internal object SdutCalendar {
    fun firstMonday(term: String): String = when (term) {
        "2025-2026-1" -> "2025-09-01"
        "2025-2026-2" -> "2026-03-02"
        "2026-2027-1" -> "2026-08-31"
        "2026-2027-2" -> "2027-03-01"
        else -> ""
    }
}
