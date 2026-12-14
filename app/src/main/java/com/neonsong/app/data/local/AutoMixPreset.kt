package com.neonsong.app.data.local

/** Curve IDs use the existing persisted/native mapping, not AutoMixCurveType ordinals. */
enum class AutoMixPreset(val curve: Int?, val seconds: Int?) {
    ADAPTIVE(null, null),
    RANDOM(null, null),
    SMOOTH(1, 10),
    CLUB(2, 6),
    DROP(3, 2);

    // Manual edits may match no preset. Never keep a stale selection in a separate preference.
    fun matches(settings: MiscSettings): Boolean =
        settings.automixAdaptiveMode == (this == ADAPTIVE || this == RANDOM) &&
            settings.automixRandom == (this == RANDOM) &&
            settings.autoMixDurationSeconds == seconds &&
            (curve == null || settings.automixCurveType == curve)
}
