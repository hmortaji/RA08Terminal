package com.diba.gateway.terminal.data

/**
 * The events the terminal can speak after, each with its default line in English and Arabic.
 * [key] names the stored settings, so it must not change once released.
 */
enum class VoiceEvent(val key: String, val title: String, val why: String, val en: String, val ar: String, val onByDefault: Boolean = true) {
    GRANTED("granted", "Access granted", "Face matched and the door opened",
        "Verified, please proceed to the gate.", "تم التحقق، يرجى التوجه إلى البوابة."),
    UNKNOWN("unknown", "Not recognised", "No enrolled face matched",
        "Sorry, I do not recognise you. Please see reception.", "عذراً، لم يتم التعرف عليك. يرجى مراجعة الاستقبال."),
    OUTSIDE_HOURS("outside_hours", "Outside allowed hours", "Known person, outside their schedule",
        "Sorry {name}, access is not allowed at this time.", "عذراً {name}، الدخول غير مسموح في هذا الوقت."),
    EXPIRED("expired", "Access has ended", "Their valid-to date has passed",
        "Your access has ended. Please see reception.", "انتهت صلاحية دخولك. يرجى مراجعة الاستقبال."),
    NOT_YET_VALID("not_yet_valid", "Access not started", "Their valid-from date is still ahead",
        "Your access has not started yet.", "لم تبدأ صلاحية دخولك بعد."),
    INACTIVE("inactive", "Access revoked", "Person is disabled or revoked on the gateway",
        "Access not allowed. Please contact security.", "الدخول غير مسموح. يرجى التواصل مع الأمن."),
    ALREADY("already", "Already recognised", "Same person again within the repeat time",
        "Already recognised.", "تم التعرف عليك مسبقاً."),
    LIVENESS("liveness", "Live check failed", "A photo or screen was held up",
        "Please look straight at the camera.", "يرجى النظر مباشرة إلى الكاميرا."),
    REMOTE_OPEN("remote_open", "Door opened remotely", "An admin opened the door from the portal",
        "Door open.", "الباب مفتوح.", onByDefault = false);

    fun default(lang: String) = if (lang == VoiceText.AR) ar else en

    companion object {
        fun forVerdict(v: Rules.Verdict): VoiceEvent = when (v) {
            Rules.Verdict.ALLOWED -> GRANTED
            Rules.Verdict.OUTSIDE_HOURS -> OUTSIDE_HOURS
            Rules.Verdict.EXPIRED -> EXPIRED
            Rules.Verdict.NOT_YET_VALID -> NOT_YET_VALID
            Rules.Verdict.INACTIVE, Rules.Verdict.NO_RULE -> INACTIVE
        }
    }
}

object VoiceText {
    const val EN = "en"
    const val AR = "ar"
    val PLACEHOLDERS = listOf("{name}", "{door}", "{time}")

    /**
     * Fills the placeholders. An empty [name] (the name is hidden, or nobody was matched) is left out, and the
     * spaces and commas it leaves behind are tidied, so "Welcome, {name}" becomes "Welcome".
     */
    fun fill(template: String, name: String, door: String, time: String): String {
        val out = template.replace("{name}", name).replace("{door}", door).replace("{time}", time)
        if (name.isNotEmpty()) return out.trim()
        return out
            .replace(Regex("[ \\t]+([,،.!?؟])"), "$1")     // "Sorry , access" -> "Sorry, access"
            .replace(Regex("[,،]\\s*([.!?؟]|$)"), "$1")    // "Welcome," -> "Welcome"
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }
}
