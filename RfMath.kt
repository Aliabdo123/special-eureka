package com.example.rfplanner

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

enum class Env(val label: String) {
    URBAN("حضري"),
    SUBURBAN("ضواحي"),
    OPEN("مفتوح")
}

data class LinkResult(
    val pathLossDb: Double,
    val rxDbm: Double,
    val marginDb: Double,
    val maxRangeKm: Double,
    val horizonKm: Double,
    val fresnel60M: Double
)

object RfMath {

    /** Free-space path loss, distance in km, frequency in MHz. */
    fun fspl(dKm: Double, fMHz: Double): Double =
        32.44 + 20 * log10(dKm) + 20 * log10(fMHz)

    /**
     * Path loss estimate.
     * - 150..1500 MHz and d >= 1 km: Okumura-Hata (never below free space).
     * - Otherwise: free space + a flat clutter allowance by environment.
     * This is a planning estimate, not a guarantee.
     */
    fun pathLoss(dKm: Double, fMHz: Double, hbM: Double, hmM: Double, env: Env): Double {
        val fs = fspl(dKm, fMHz)
        if (fMHz in 150.0..1500.0 && dKm >= 1.0) {
            val lf = log10(fMHz)
            val hb = hbM.coerceAtLeast(10.0)
            val lhb = log10(hb)
            val ahm = (1.1 * lf - 0.7) * hmM - (1.56 * lf - 0.8)
            val urban = 69.55 + 26.16 * lf - 13.82 * lhb - ahm +
                (44.9 - 6.55 * lhb) * log10(dKm)
            val hata = when (env) {
                Env.URBAN -> urban
                Env.SUBURBAN -> urban - 2 * log10(fMHz / 28.0).pow(2) - 5.4
                Env.OPEN -> urban - 4.78 * lf.pow(2) + 18.33 * lf - 40.94
            }
            return max(fs, hata)
        }
        val clutter = when (env) {
            Env.URBAN -> 20.0
            Env.SUBURBAN -> 10.0
            Env.OPEN -> 0.0
        }
        return fs + clutter
    }

    fun wattsToDbm(w: Double): Double = 10 * log10(w * 1000.0)

    /** Radio horizon with k = 4/3, heights in metres. */
    fun horizonKm(h1M: Double, h2M: Double): Double =
        4.12 * (sqrt(h1M.coerceAtLeast(0.0)) + sqrt(h2M.coerceAtLeast(0.0)))

    /** 60% of the first Fresnel radius at mid-path, in metres. */
    fun fresnel60AtMid(dKm: Double, fMHz: Double): Double =
        0.6 * 8.657 * sqrt(dKm / (fMHz / 1000.0))

    fun compute(
        fMHz: Double,
        txW: Double,
        gTxDbi: Double,
        gRxDbi: Double,
        lossTxDb: Double,
        lossRxDb: Double,
        hTxM: Double,
        hRxM: Double,
        sensDbm: Double,
        dKm: Double,
        env: Env,
        wantedMarginDb: Double = 10.0
    ): LinkResult {
        val eirpLike = wattsToDbm(txW) + gTxDbi + gRxDbi - lossTxDb - lossRxDb
        val pl = pathLoss(dKm, fMHz, hTxM, hRxM, env)
        val rx = eirpLike - pl

        // Max range: largest distance where margin >= wantedMarginDb (bisection).
        val allowedLoss = eirpLike - sensDbm - wantedMarginDb
        var lo = 0.001
        var hi = 500.0
        if (pathLoss(lo, fMHz, hTxM, hRxM, env) > allowedLoss) {
            hi = lo
        } else {
            repeat(60) {
                val mid = (lo + hi) / 2
                if (pathLoss(mid, fMHz, hTxM, hRxM, env) <= allowedLoss) lo = mid else hi = mid
            }
        }

        return LinkResult(
            pathLossDb = pl,
            rxDbm = rx,
            marginDb = rx - sensDbm,
            maxRangeKm = lo,
            horizonKm = horizonKm(hTxM, hRxM),
            fresnel60M = fresnel60AtMid(dKm, fMHz)
        )
    }
}
