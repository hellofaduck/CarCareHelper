package com.carcarehelper.app.core.wear

/**
 * Coarse wear bucket derived from the overall fraction.
 *
 * OVERDUE can only be told apart from a saturated CRITICAL by looking at the
 * raw (unsaturated) fractions, which [Wear.threshold] does internally.
 */
enum class WearThreshold { OK, APPROACHING, CRITICAL, OVERDUE }

/**
 * Pure math for part wear and replacement forecasting.
 *
 * Parts are tracked against two independent intervals — distance (km) and time
 * (days) — and the more consumed dimension wins, exactly like a real mechanic
 * would judge a consumable (oil by km or by months, whichever comes first).
 */
object Wear {
    /** Fraction [0..1] of the replacement interval already consumed by distance. */
    fun distanceFraction(
        distanceDoneKm: Int,
        intervalKm: Int,
    ): Float {
        require(intervalKm > 0) { "intervalKm must be positive, was $intervalKm" }
        if (distanceDoneKm <= 0) return 0f
        return (distanceDoneKm.toFloat() / intervalKm).coerceAtMost(1f)
    }

    /** Fraction [0..1] of the replacement interval already consumed by time. */
    fun timeFraction(
        daysElapsed: Int,
        intervalDays: Int,
    ): Float {
        require(intervalDays > 0) { "intervalDays must be positive, was $intervalDays" }
        if (daysElapsed <= 0) return 0f
        return (daysElapsed.toFloat() / intervalDays).coerceAtMost(1f)
    }

    /** Overall wear: the more consumed dimension wins. */
    fun overallFraction(
        distanceDoneKm: Int,
        intervalKm: Int,
        daysElapsed: Int,
        intervalDays: Int,
    ): Float =
        maxOf(
            distanceFraction(distanceDoneKm, intervalKm),
            timeFraction(daysElapsed, intervalDays),
        )

    /**
     * Raw distance fraction without the saturation at 1 — values above 1 mean
     * the interval is overdue. Used by [threshold]; exposed for callers that
     * need "how far past the interval" as a number.
     */
    fun distanceFractionUnsaturated(
        distanceDoneKm: Int,
        intervalKm: Int,
    ): Float {
        require(intervalKm > 0) { "intervalKm must be positive, was $intervalKm" }
        if (distanceDoneKm <= 0) return 0f
        return distanceDoneKm.toFloat() / intervalKm
    }

    /**
     * Raw time fraction without the saturation at 1 — values above 1 mean the
     * interval is overdue. Used by [threshold].
     */
    fun timeFractionUnsaturated(
        daysElapsed: Int,
        intervalDays: Int,
    ): Float {
        require(intervalDays > 0) { "intervalDays must be positive, was $intervalDays" }
        if (daysElapsed <= 0) return 0f
        return daysElapsed.toFloat() / intervalDays
    }

    /**
     * Maps both dimensions to a single [WearThreshold].
     *
     * Any dimension past its interval (raw fraction > 1) is OVERDUE — the
     * saturated fractions cannot express that, so the raw values are computed
     * here. Otherwise the overall saturated fraction decides: >= 0.95 is
     * CRITICAL (exactly 1.0 included), >= 0.80 is APPROACHING, else OK.
     */
    fun threshold(
        distanceDoneKm: Int,
        intervalKm: Int,
        daysElapsed: Int,
        intervalDays: Int,
    ): WearThreshold {
        if (distanceFractionUnsaturated(distanceDoneKm, intervalKm) > 1f ||
            timeFractionUnsaturated(daysElapsed, intervalDays) > 1f
        ) {
            return WearThreshold.OVERDUE
        }
        val overall = overallFraction(distanceDoneKm, intervalKm, daysElapsed, intervalDays)
        return when {
            overall >= CRITICAL_FRACTION -> WearThreshold.CRITICAL
            overall >= APPROACHING_FRACTION -> WearThreshold.APPROACHING
            else -> WearThreshold.OK
        }
    }

    private const val APPROACHING_FRACTION = 0.80f
    private const val CRITICAL_FRACTION = 0.95f
}
