package com.example.rfplanner

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

data class CoverageParams(
    val lat: Double,
    val lon: Double,
    val radiusKm: Double,
    val fMHz: Double,
    val txW: Double,
    val gTx: Double,
    val gRx: Double,
    val lTx: Double,
    val lRx: Double,
    val hTx: Double,
    val hRx: Double,
    val sensDbm: Double,
    val env: Env
)

/** The bitmap is a regular lat/lon grid (EPSG:4326): north..south, west..east. */
class CoverageResult(
    val bitmap: Bitmap,
    val coveredPct: Double,
    val txElevM: Double,
    val radiusKm: Double,
    val north: Double,
    val south: Double,
    val west: Double,
    val east: Double,
    val size: Int,
    val argb: IntArray,      // the raster as drawn (row 0 = north)
    val cls: ByteArray       // 0 outside, 1 no data, 2 no coverage, 3 marginal, 4 good
)

object TerrainModel {
    const val K = 4.0 / 3.0 // effective earth radius factor

    /** Knife-edge diffraction loss in dB for Fresnel parameter v (ITU-R P.526 approximation). */
    fun knifeEdge(v: Double): Double =
        if (v > -0.78) 6.9 + 20 * log10(sqrt((v - 0.1).pow(2) + 1) + v - 0.1) else 0.0

    /**
     * Loss from the single most obstructing terrain point on the path.
     * elev: ground elevations (m) at n+1 evenly spaced points, index 0 = Tx, index n = Rx.
     */
    fun diffractionLoss(
        elev: DoubleArray, dKm: Double, hTx: Double, hRx: Double, fMHz: Double
    ): Double {
        val n = elev.size - 1
        if (n < 2) return 0.0
        val lambda = 299.792458 / fMHz // metres
        val h0 = elev[0] + hTx
        val hN = elev[n] + hRx
        var maxV = -10.0
        for (i in 1 until n) {
            val d1 = dKm * i / n
            val d2 = dKm - d1
            val bulge = d1 * d2 / (12.74 * K) // earth curvature, metres
            val los = h0 + (hN - h0) * i / n
            val h = elev[i] + bulge - los
            val d1m = d1 * 1000
            val d2m = d2 * 1000
            val v = h * sqrt(2 * (d1m + d2m) / (lambda * d1m * d2m))
            if (v > maxV) maxV = v
        }
        return knifeEdge(maxV)
    }
}

object Coverage {
    private val NODATA = 0x55888888
    private val GOOD = 0xAA00C853L.toInt()   // margin >= 10 dB
    private val FAIR = 0xAAFFD600L.toInt()   // 0..10 dB
    private val BAD = 0x88D50000L.toInt()    // below sensitivity

    suspend fun compute(
        store: SrtmStore,
        p: CoverageParams,
        size: Int,
        onProgress: (Float) -> Unit = {}
    ): CoverageResult? = withContext(Dispatchers.Default) {
        val txElev = store.elevation(p.lat, p.lon) ?: return@withContext null

        val eirp = RfMath.wattsToDbm(p.txW) + p.gTx + p.gRx - p.lTx - p.lRx
        val kmPerDegLat = 111.32
        val kmPerDegLon = 111.32 * cos(Math.toRadians(p.lat)).coerceAtLeast(0.1)
        val cellM = 2 * p.radiusKm * 1000 / size
        val stepM = max(90.0, cellM)

        val pixels = IntArray(size * size)
        val cls = ByteArray(size * size)
        val total = AtomicInteger()
        val good = AtomicInteger()
        val rowsDone = AtomicInteger()
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

        coroutineScope {
            (0 until workers).map { w ->
                async {
                    var row = w
                    while (row < size) {
                        for (col in 0 until size) {
                            val eastKm = (col + 0.5) / size * 2 * p.radiusKm - p.radiusKm
                            val northKm = p.radiusKm - (row + 0.5) / size * 2 * p.radiusKm
                            val dKm = hypot(eastKm, northKm)
                            if (dKm > p.radiusKm) continue // outside the circle: transparent

                            val cLat = p.lat + northKm / kmPerDegLat
                            val cLon = p.lon + eastKm / kmPerDegLon
                            val cElev = store.elevation(cLat, cLon)
                            if (cElev == null) {
                                pixels[row * size + col] = NODATA
                                cls[row * size + col] = 1
                                continue
                            }

                            val d = max(dKm, 0.05)
                            val n = (d * 1000 / stepM).toInt().coerceIn(8, 250)
                            val prof = DoubleArray(n + 1)
                            prof[0] = txElev
                            var last = txElev
                            for (i in 1 until n) {
                                val fr = i.toDouble() / n
                                last = store.elevation(
                                    p.lat + (cLat - p.lat) * fr,
                                    p.lon + (cLon - p.lon) * fr
                                ) ?: last
                                prof[i] = last
                            }
                            prof[n] = cElev

                            val loss = RfMath.pathLoss(d, p.fMHz, p.hTx, p.hRx, p.env) +
                                TerrainModel.diffractionLoss(prof, d, p.hTx, p.hRx, p.fMHz)
                            val margin = eirp - loss - p.sensDbm

                            total.incrementAndGet()
                            if (margin >= 0) good.incrementAndGet()
                            pixels[row * size + col] = when {
                                margin >= 10 -> GOOD
                                margin >= 0 -> FAIR
                                else -> BAD
                            }
                            cls[row * size + col] = when {
                                margin >= 10 -> 4
                                margin >= 0 -> 3
                                else -> 2
                            }
                        }
                        onProgress(rowsDone.incrementAndGet().toFloat() / size)
                        row += workers
                    }
                }
            }.awaitAll()
        }

        val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        val pct = if (total.get() == 0) 0.0 else 100.0 * good.get() / total.get()
        val dLat = p.radiusKm / kmPerDegLat
        val dLon = p.radiusKm / kmPerDegLon
        CoverageResult(
            bmp, pct, txElev, p.radiusKm,
            north = p.lat + dLat, south = p.lat - dLat,
            west = p.lon - dLon, east = p.lon + dLon,
            size = size, argb = pixels, cls = cls
        )
    }
}
