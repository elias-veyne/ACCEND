package com.accend.app

object AppConfig {
    const val DAY_ROLLOVER_HOUR = 0
    const val STREAK_GRACE_DAYS = 1
    const val MISS_ALERT_HOUR = 7
    const val MISS_ALERT_MINUTE = 30
    const val MIND_WINDOW_DAYS = 14
    const val DEFAULT_TWO_DAY_MISS_TEXT =
        "Two days gone. Get back in the arena if you want to improve, or sit back and call it a dream."
    const val DEFAULT_RUNWAY_DATE = "2027-06-01"
    const val APP_VERSION_DISPLAY = "V2.0 SECURE"
    const val SCHEMA_VERSION = 2
    /** Total exercise EXP available per training day; users split it among that day's exercises. */
    const val DAILY_EXERCISE_EXP_POOL = 150
    const val MAX_ACTIVE_EXERCISES_PER_DAY = 10
}
