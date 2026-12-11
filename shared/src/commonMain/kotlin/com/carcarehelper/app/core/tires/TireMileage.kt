package com.carcarehelper.app.core.tires

/** Lifecycle stage of a tire set. */
enum class TireStatus { INSTALLED, AWAITING, RETIRED }

/**
 * One tire set over its lifetime: mounted at [installedKm], optionally taken
 * off at [removedKm]; [currentKm] is the car's odometer right now (used while
 * the set is still on the car).
 */
data class TireLifecycle(
    val installedKm: Int?,
    val removedKm: Int?,
    val currentKm: Int,
    val status: TireStatus,
)

/**
 * Pure mileage math and state-machine rules for tire sets.
 */
object TireMileage {
    /**
     * Kilometers driven on the set: end minus start of the installed span.
     * The end is [TireLifecycle.removedKm] when the set was taken off,
     * otherwise the current odometer. Null when the set was never installed.
     * Clamped at 0 so a nonsensical `removedKm < installedKm` yields 0.
     */
    fun mileageKm(lifecycle: TireLifecycle): Int? {
        val installedKm = lifecycle.installedKm ?: return null
        val endKm = lifecycle.removedKm ?: lifecycle.currentKm
        return (endKm - installedKm).coerceAtLeast(0)
    }

    /**
     * Legal status transitions: a mounted set can be taken off for rotation
     * (AWAITING) or retired; a stored set can be re-mounted or retired; a
     * retired set is final. Staying in the same status is not a transition.
     */
    fun validateTransition(
        from: TireStatus,
        to: TireStatus,
    ): Boolean =
        when (from) {
            TireStatus.INSTALLED -> to == TireStatus.AWAITING || to == TireStatus.RETIRED
            TireStatus.AWAITING -> to == TireStatus.INSTALLED || to == TireStatus.RETIRED
            TireStatus.RETIRED -> false
        }

    /**
     * Lifetime mileage of a set: every completed install→remove cycle of its
     * history is summed, plus the still-open cycle up to [openCycleEndKm] —
     * the odometer now while the set is on the car, otherwise the best known
     * removal odometer. A cycle counts only when both of its odometers are
     * known, and never negatively. Null when no cycle could be counted at all
     * (a set that was never mounted, or one without any odometer).
     */
    fun lifetimeKm(
        history: List<TireHistoryPoint>,
        openCycleEndKm: Int?,
    ): Int? {
        val ordered = history.sortedWith(compareBy<TireHistoryPoint>({ it.epochDay }, { !it.installed }))
        var total: Int? = null
        var openInstallKm: Int? = null
        var isOpen = false
        for (point in ordered) {
            when {
                point.installed -> {
                    isOpen = true
                    openInstallKm = point.km
                }
                isOpen -> {
                    cycleKm(openInstallKm, point.km)?.let { km -> total = (total ?: 0) + km }
                    isOpen = false
                    openInstallKm = null
                }
                // A removal whose install is missing from the history covers no distance by itself.
            }
        }
        if (isOpen) {
            cycleKm(openInstallKm, openCycleEndKm)?.let { km -> total = (total ?: 0) + km }
        }
        return total
    }

    /** How many times the set went on the car. */
    fun installCount(history: List<TireHistoryPoint>): Int = history.count { it.installed }

    private fun cycleKm(
        fromKm: Int?,
        toKm: Int?,
    ): Int? {
        if (fromKm == null || toKm == null) return null
        return (toKm - fromKm).coerceAtLeast(0)
    }
}

/** One point of a set's history: mounted on or taken off that day, with the odometer if known. */
data class TireHistoryPoint(
    val epochDay: Long,
    val installed: Boolean,
    val km: Int?,
)
