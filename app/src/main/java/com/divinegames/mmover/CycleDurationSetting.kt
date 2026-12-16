package com.divinegames.mmover

/** Stored values stay compatible with the existing settings and MotionController. */
enum class CycleDurationSetting(
    val preferenceKey: String,
    val minimum: Int,
    val maximum: Int,
    val defaultValue: Int,
    private val secondsPerStep: Int
) {
    MOVEMENT("active_duration", 1, 20, 10, 1),
    PAUSE("pause_duration", 0, 180, 36, 5);

    fun normalize(value: Int): Int = value.coerceIn(minimum, maximum)
    fun seconds(value: Int): Int = normalize(value) * secondsPerStep

    companion object {
        fun forKey(key: String?): CycleDurationSetting? = entries.find { it.preferenceKey == key }
    }
}
