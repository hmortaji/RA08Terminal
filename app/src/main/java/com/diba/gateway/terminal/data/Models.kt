package com.diba.gateway.terminal.data

enum class Screen { LOADING, SAVER, SCAN, SETTINGS }
enum class LinkState { NOT_SET_UP, ONLINE, RECONNECTING, OFFLINE }
enum class StepState { WAITING, RUNNING, DONE, SKIPPED, FAILED }

data class BootStep(val label: String, val state: StepState = StepState.WAITING, val value: String = "")

/** What the result card on the scanning screen shows. */
sealed class ScanUi {
    object Idle : ScanUi()
    data class Granted(val name: String, val score: Int, val seconds: Int, val at: Long, val showName: Boolean, val personId: String = "") : ScanUi()
    /** [event] picks the spoken line; [name] fills its {name} (empty for an unknown face). */
    data class Denied(val title: String, val detail: String, val warning: Boolean, val at: Long,
                      val event: VoiceEvent = VoiceEvent.UNKNOWN, val name: String = "") : ScanUi()
    /** The same person again within the repeat time. Nothing happens at the door; the card says when they can try again. */
    data class Repeat(val personId: String, val name: String, val showName: Boolean, val until: Long, val at: Long) : ScanUi()
}

/** [access]: the person's door data (status, valid dates, rule), for showing their rule in Settings. */
data class PersonRow(val personId: String, val name: String, val detail: String, val status: String, val reason: String, val access: PersonAccess? = null)
data class LogRow(val id: Long, val ts: Long, val kind: String, val title: String, val detail: String, val snapshot: String? = null)

/** An access rule as the gateway sends it. [weekly] null means any time; a day missing from it is closed. */
data class AccessRule(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val deleted: Boolean,
    val activeFrom: Long?,
    val activeTo: Long?,
    val timezone: String,
    val weekly: Map<java.time.DayOfWeek, Pair<java.time.LocalTime, java.time.LocalTime>>?,
    /** (instant of the day in ms, allow) */
    val dateOverrides: List<Pair<Long, Boolean>>
)

data class PersonAccess(val personId: String, val name: String, val status: String, val validFrom: String?, val validTo: String?, val ruleIds: List<String>)

data class FaceRow(val photoId: String, val personId: String, val version: String, val uri: String, val faceToken: String?, val status: String, val reason: String?)

data class SystemInfo(
    val model: String, val android: String, val appVersion: String, val sdkVersion: String,
    val licensed: Boolean, val ip: String, val uptime: String, val serial: String
)
