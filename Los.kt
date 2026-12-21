package com.example.rfplanner

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class LosResult(
    val distKm: Double,
    val bearingDeg: Double,
    val d: DoubleArray,          // km from the transmitter
    val terrain: DoubleArray,    // ground + earth curvature (m)
    val los: DoubleArray,        // straight line between the two antennas (m)
    val fresnel60: DoubleArray,  // 60% of the first Fresnel radius (m)
    val minClearanceM: Double,
    val worstIdx: Int,
    val clear: Boolean,          // the straight line is not blocked
    val fresnelClear: Boolean,   // 60% of the first Fresnel zone is free
    val missingSamples: Int,
    val diffractionDb: Double,
    val pathLossDb: Double,
    val rxDbm: Double,
    val marginDb: Double
)

object Los {
    private const val R = 6371.0

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * R * atan2(sqrt(a), sqrt(1 - a))
    }

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Returns null when the terrain data of either end point is not available. */
    fun analyze(
        store: SrtmStore, tx: Site, rx: Site, fMHz: Double, sensDbm: Double, env: Env
    ): LosResult? {
        val dist = haversineKm(tx.lat, tx.lon, rx.lat, rx.lon)
        if (dist < 0.01) return null
        val e0 = store.elevation(tx.lat, tx.lon) ?: return null
        val eN = store.elevation(rx.lat, rx.lon) ?: return null

        val n = (dist * 1000 / 90).toInt().coerceIn(20, 600)
        val elev = DoubleArray(n + 1)
        elev[0] = e0
        elev[n] = eN
        var last = e0
        var missing = 0
        for (i in 1 until n) {
            val fr = i.toDouble() / n
            val v = store.elevation(
                tx.lat + (rx.lat - tx.lat) * fr,
                tx.lon + (rx.lon - tx.lon) * fr
            )
            if (v == null) missing++ else last = v
            elev[i] = last
        }

        val h0 = e0 + tx.heightM
        val hN = eN + rx.heightM
        val fGHz = fMHz / 1000.0
        val d = DoubleArray(n + 1)
        val terrain = DoubleArray(n + 1)
        val los = DoubleArray(n + 1)
        val fres = DoubleArray(n + 1)
        for (i in 0..n) {
            val d1 = dist * i / n
            val d2 = dist - d1
            d[i] = d1
            terrain[i] = elev[i] + d1 * d2 / (12.74 * TerrainModel.K)
            los[i] = h0 + (hN - h0) * i / n
            fres[i] = 0.6 * 17.32 * sqrt(d1 * d2 / (fGHz * dist))
        }

        var minClear = Double.MAX_VALUE
        var worst = 1
        var fresnelOk = true
        for (i in 1 until n) {
            val c = los[i] - terrain[i]
            if (c < minClear) {
                minClear = c
                worst = i
            }
            if (c < fres[i]) fresnelOk = false
        }

        val diff = TerrainModel.diffractionLoss(elev, dist, tx.heightM, rx.heightM, fMHz)
        val pl = RfMath.pathLoss(dist, fMHz, tx.heightM, rx.heightM, env) + diff
        val rxDbm = RfMath.wattsToDbm(tx.powerW) + tx.gainDbi + rx.gainDbi -
            tx.lossDb - rx.lossDb - pl

        return LosResult(
            distKm = dist,
            bearingDeg = bearingDeg(tx.lat, tx.lon, rx.lat, rx.lon),
            d = d, terrain = terrain, los = los, fresnel60 = fres,
            minClearanceM = minClear, worstIdx = worst,
            clear = minClear >= 0, fresnelClear = fresnelOk,
            missingSamples = missing,
            diffractionDb = diff, pathLossDb = pl,
            rxDbm = rxDbm, marginDb = rxDbm - sensDbm
        )
    }
}
