package meshsurvey.core.predict

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The ITS Irregular Terrain Model (Longley-Rice), point-to-point mode.
 *
 * A Kotlin translation of NTIA's reference implementation (https://github.com/NTIA/itm, C++ v1.4), point-to-point
 * functions only (ITM_P2P_TLS and what it calls). That code was written by employees of the National Telecommunications and
 * Information Administration and is not subject to copyright in the United States; NTIA grants a royalty-free right to make and
 * distribute derivative works. This file is such a derivative work: translated to Kotlin by the MeshSurvey contributors,
 * 2026-12-09; the area-mode functions were left out and the results are returned as values instead of through pointers.
 * NTIA makes no warranty for the model or its results; see the NTIA licence.
 *
 * Checked against NTIA's own point-to-point test cases and against the reference C++ on real terrain profiles (ItmTest).
 *
 * Terrain profiles use NTIA's "pfl" layout: pfl[0] = number of intervals (points - 1), pfl[1] = spacing in metres,
 * pfl[2..] = elevations in metres from the transmitter to the receiver.
 */
object Itm {
    const val POL_HORIZONTAL = 0
    const val POL_VERTICAL = 1
    const val MODE_LOS = 1
    const val MODE_DIFFRACTION = 2
    const val MODE_TROPOSCATTER = 3

    /** Error codes (NTIA Errors.h); 0 = success, 1 = success with warnings. */
    const val SUCCESS = 0
    const val SUCCESS_WITH_WARNINGS = 1

    class Result(
        val error: Int,
        val warnings: Long,
        /** Basic transmission loss, dB (NaN when [error] is above 1). */
        val lossDb: Double,
        val aRefDb: Double = Double.NaN,
        val aFsDb: Double = Double.NaN,
        val deltaHm: Double = Double.NaN,
        val mode: Int = 0,
        val heTx: Double = Double.NaN,
        val thetaHznTx: Double = Double.NaN,
    ) {
        val ok get() = error == SUCCESS || error == SUCCESS_WITH_WARNINGS
    }

    private const val A0 = 6370e3
    private const val A9000 = 9000e3
    private const val THIRD = 1.0 / 3.0
    private val SQRT2 = sqrt(2.0)

    // warning flags (NTIA Warnings.h)
    private const val WARN_TX_HEIGHT = 0x0001L
    private const val WARN_RX_HEIGHT = 0x0002L
    private const val WARN_FREQUENCY = 0x0004L
    private const val WARN_PATH_BIG1 = 0x0008L
    private const val WARN_PATH_BIG2 = 0x0010L
    private const val WARN_PATH_SMALL1 = 0x0020L
    private const val WARN_PATH_SMALL2 = 0x0040L
    private const val WARN_TX_HZN_ANGLE = 0x0080L
    private const val WARN_RX_HZN_ANGLE = 0x0100L
    private const val WARN_TX_HZN_DIST1 = 0x0200L
    private const val WARN_RX_HZN_DIST1 = 0x0400L
    private const val WARN_TX_HZN_DIST2 = 0x0800L
    private const val WARN_RX_HZN_DIST2 = 0x1000L
    private const val WARN_EXTREME_VAR = 0x2000L
    private const val WARN_SURFACE_REFRACTIVITY = 0x4000L

    // error codes (NTIA Errors.h)
    private const val ERR_TX_HEIGHT = 1000
    private const val ERR_RX_HEIGHT = 1001
    private const val ERR_CLIMATE = 1002
    private const val ERR_TIME = 1003
    private const val ERR_LOCATION = 1004
    private const val ERR_SITUATION = 1005
    private const val ERR_REFRACTIVITY = 1008
    private const val ERR_FREQUENCY = 1009
    private const val ERR_POLARIZATION = 1010
    private const val ERR_EPSILON = 1011
    private const val ERR_SIGMA = 1012
    private const val ERR_GROUND_IMPEDANCE = 1013
    private const val ERR_MDVAR = 1014
    private const val ERR_EFFECTIVE_EARTH = 1016
    private const val ERR_NS_SMALL = 1021
    private const val ERR_NS_LARGE = 1022

    /** Complex number as two doubles (the model needs only a handful of operations). */
    private class Cx(val re: Double, val im: Double) {
        operator fun plus(o: Cx) = Cx(re + o.re, im + o.im)
        operator fun minus(o: Cx) = Cx(re - o.re, im - o.im)
        operator fun times(o: Cx) = Cx(re * o.re - im * o.im, re * o.im + im * o.re)
        operator fun times(s: Double) = Cx(re * s, im * s)
        operator fun div(o: Cx): Cx { val d = o.re * o.re + o.im * o.im; return Cx((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d) }
        fun abs() = kotlin.math.hypot(re, im)
        /** Principal square root (as std::sqrt for complex). */
        fun sqrt(): Cx {
            if (re == 0.0 && im == 0.0) return Cx(0.0, 0.0)
            val m = abs()
            val r = sqrt((m + re) / 2)
            val i = sqrt((m - re) / 2)
            return Cx(r, if (im < 0.0 || (im == 0.0 && (1.0 / im) < 0)) -i else i)
        }
    }

    private fun fdim(a: Double, b: Double) = if (a > b) a - b else 0.0

    /**
     * Point-to-point loss with time / location / situation variability (NTIA ITM_P2P_TLS_Ex).
     * [climate] 1..7 as NTIA; [mdvar] 0..3 plus 10 / 20; percentages strictly between 0 and 100.
     */
    fun p2pTls(
        hTx: Double, hRx: Double, pfl: DoubleArray, climate: Int, n0: Double, fMhz: Double, pol: Int,
        epsilon: Double, sigma: Double, mdvar: Int, time: Double, location: Double, situation: Double,
    ): Result {
        val w = LongArray(1)
        val err = validate(hTx, hRx, climate, time, location, situation, n0, fMhz, pol, epsilon, sigma, mdvar, w)
        if (err != SUCCESS) return Result(err, w[0], Double.NaN)

        val np = pfl[0].toInt()
        val p10 = (0.1 * np).toInt()
        var hSys = 0.0
        for (i in p10..np - p10) hSys += pfl[i + 2]
        hSys /= (np - 2 * p10 + 1)

        // InitializePointToPoint
        val gammaA = 157e-9
        val ns = if (hSys == 0.0) n0 else n0 * exp(-hSys / 9460.0)
        val gammaE = gammaA * (1.0 - 0.04665 * exp(ns / 179.3))
        val epR = Cx(epsilon, 18000 * sigma / fMhz)
        var zg = (epR - Cx(1.0, 0.0)).sqrt()
        if (pol == POL_VERTICAL) zg = zg / epR

        val h = doubleArrayOf(hTx, hRx)
        val thetaHzn = DoubleArray(2); val dHzn = DoubleArray(2); val he = DoubleArray(2)
        val dh = DoubleArray(1); val dist = DoubleArray(1)
        quickPfl(pfl, gammaE, h, thetaHzn, dHzn, he, dh, dist)

        val aRef = DoubleArray(1); val mode = IntArray(1)
        val e2 = longleyRice(thetaHzn, fMhz, zg, dHzn, he, gammaE, ns, dh[0], h, dist[0], aRef, w, mode)
        if (e2 != SUCCESS) return Result(e2, w[0], Double.NaN)
        val aFs = freeSpaceLoss(dist[0], fMhz)
        val loss = variability(time, location, situation, he, dh[0], fMhz, dist[0], aRef[0], climate, mdvar, w) + aFs
        return Result(if (w[0] != 0L) SUCCESS_WITH_WARNINGS else SUCCESS, w[0], loss, aRef[0], aFs, dh[0], mode[0], he[0], thetaHzn[0])
    }

    private fun validate(hTx: Double, hRx: Double, climate: Int, time: Double, location: Double, situation: Double, n0: Double,
                         f: Double, pol: Int, eps: Double, sigma: Double, mdvar: Int, w: LongArray): Int {
        if (hTx < 1.0 || hTx > 1000.0) w[0] = w[0] or WARN_TX_HEIGHT
        if (hTx < 0.5 || hTx > 3000.0) return ERR_TX_HEIGHT
        if (hRx < 1.0 || hRx > 1000.0) w[0] = w[0] or WARN_RX_HEIGHT
        if (hRx < 0.5 || hRx > 3000.0) return ERR_RX_HEIGHT
        if (climate !in 1..7) return ERR_CLIMATE
        if (n0 < 250 || n0 > 400) return ERR_REFRACTIVITY
        if (f < 40.0 || f > 10000.0) w[0] = w[0] or WARN_FREQUENCY
        if (f < 20 || f > 20000) return ERR_FREQUENCY
        if (pol != POL_HORIZONTAL && pol != POL_VERTICAL) return ERR_POLARIZATION
        if (eps < 1) return ERR_EPSILON
        if (sigma <= 0) return ERR_SIGMA
        if (mdvar < 0 || (mdvar in 4..9) || (mdvar in 14..19) || (mdvar in 24..29) || mdvar > 33) return ERR_MDVAR
        if (situation <= 0 || situation >= 100) return ERR_SITUATION
        if (time <= 0 || time >= 100) return ERR_TIME
        if (location <= 0 || location >= 100) return ERR_LOCATION
        return SUCCESS
    }

    private fun quickPfl(pfl: DoubleArray, gammaE: Double, h: DoubleArray, thetaHzn: DoubleArray, dHzn: DoubleArray,
                         he: DoubleArray, deltaH: DoubleArray, dOut: DoubleArray) {
        val d = pfl[0] * pfl[1]
        dOut[0] = d
        val np = pfl[0].toInt()
        val ae = 1 / gammaE
        findHorizons(pfl, ae, h, thetaHzn, dHzn)
        val dStart = min(15.0 * h[0], 0.1 * dHzn[0])
        val dEnd = d - min(15.0 * h[1], 0.1 * dHzn[1])
        deltaH[0] = computeDeltaH(pfl, dStart, dEnd)
        val dh = deltaH[0]
        val fit = DoubleArray(2)
        if (dHzn[0] + dHzn[1] > 1.5 * d) {
            leastSquares(pfl, dStart, dEnd, fit)
            he[0] = h[0] + fdim(pfl[2], fit[0])
            he[1] = h[1] + fdim(pfl[np + 2], fit[1])
            for (i in 0..1) dHzn[i] = sqrt(2.0 * he[i] * ae) * exp(-0.07 * sqrt(dh / max(he[i], 5.0)))
            val comb = dHzn[0] + dHzn[1]
            if (comb <= d) {
                val q = (d / comb).pow(2)
                for (i in 0..1) {
                    he[i] = he[i] * q
                    dHzn[i] = sqrt(2.0 * he[i] * ae) * exp(-0.07 * sqrt(dh / max(he[i], 5.0)))
                }
            }
            for (i in 0..1) {
                val q = sqrt(2.0 * he[i] * ae)
                thetaHzn[i] = (0.65 * dh * (q / dHzn[i] - 1.0) - 2.0 * he[i]) / q
            }
        } else {
            leastSquares(pfl, dStart, 0.9 * dHzn[0], fit)
            he[0] = h[0] + fdim(pfl[2], fit[0])
            leastSquares(pfl, d - 0.9 * dHzn[1], dEnd, fit)
            he[1] = h[1] + fdim(pfl[np + 2], fit[1])
        }
    }

    private fun findHorizons(pfl: DoubleArray, ae: Double, h: DoubleArray, thetaHzn: DoubleArray, dHzn: DoubleArray) {
        val np = pfl[0].toInt()
        val xi = pfl[1]
        val d = pfl[0] * pfl[1]
        val zTx = pfl[2] + h[0]
        val zRx = pfl[np + 2] + h[1]
        thetaHzn[0] = (zRx - zTx) / d - d / (2 * ae)
        thetaHzn[1] = -(zRx - zTx) / d - d / (2 * ae)
        dHzn[0] = d; dHzn[1] = d
        var dTx = 0.0
        var dRx = d
        for (i in 1 until np) {
            dTx += xi
            dRx -= xi
            val tTx = (pfl[i + 2] - zTx) / dTx - dTx / (2 * ae)
            val tRx = -(zRx - pfl[i + 2]) / dRx - dRx / (2 * ae)
            if (tTx > thetaHzn[0]) { thetaHzn[0] = tTx; dHzn[0] = dTx }
            if (tRx > thetaHzn[1]) { thetaHzn[1] = tRx; dHzn[1] = dRx }
        }
    }

    private fun computeDeltaH(pfl: DoubleArray, dStart: Double, dEnd: Double): Double {
        val np = pfl[0].toInt()
        var xStart = dStart / pfl[1]
        var xEnd = dEnd / pfl[1]
        if (xEnd - xStart < 2.0) return 0.0
        var p10 = (0.1 * (xEnd - xStart + 8.0)).toInt()
        p10 = min(max(4, p10), 25)
        val n = 10 * p10 - 5
        val p90 = n - p10
        val npS = (n - 1).toDouble()
        val s = DoubleArray(n + 2)
        s[0] = npS; s[1] = 1.0
        xEnd = (xEnd - xStart) / npS
        var i = xStart.toInt()
        xStart -= (i + 1.0).toFloat().toDouble()
        for (j in 0 until n) {
            while (xStart > 0.0 && (i + 1) < np) { xStart -= 1.0; i++ }
            s[j + 2] = pfl[i + 3] + (pfl[i + 3] - pfl[i + 2]) * xStart
            xStart += xEnd
        }
        val fit = DoubleArray(2)
        leastSquares(s, 0.0, npS, fit)
        var y1 = fit[0]
        val slope = (fit[1] - fit[0]) / npS
        val diffs = DoubleArray(n)
        for (j in 0 until n) { diffs[j] = s[j + 2] - y1; y1 += slope }
        diffs.sortDescending()   // nth_element(greater) picks the same values as a full descending sort
        val q10 = diffs[p10 - 1]
        val q90 = diffs[p90]
        return (q10 - q90) / (1.0 - 0.8 * exp(-(dEnd - dStart) / 50e3))
    }

    /** NTIA LinearLeastSquaresFit: fitted heights at the two ends of the profile, into out[0] / out[1]. */
    private fun leastSquares(pfl: DoubleArray, dStart: Double, dEnd: Double, out: DoubleArray) {
        val np = pfl[0].toInt()
        var iStart = fdim(dStart / pfl[1], 0.0).toInt()
        var iEnd = np - fdim(np.toDouble(), dEnd / pfl[1]).toInt()
        if (iEnd <= iStart) {
            iStart = fdim(iStart.toDouble(), 1.0).toInt()
            iEnd = np - fdim(np.toDouble(), iEnd + 1.0).toInt()
        }
        val xLen = (iEnd - iStart).toDouble()
        var mid = -0.5 * xLen
        val midEnd = iEnd + mid
        var sumY = 0.5 * (pfl[iStart + 2] + pfl[iEnd + 2])
        var scaled = 0.5 * (pfl[iStart + 2] - pfl[iEnd + 2]) * mid
        var k = 2
        while (k <= xLen) {
            iStart++
            mid++
            sumY += pfl[iStart + 2]
            scaled += pfl[iStart + 2] * mid
            k++
        }
        sumY /= xLen
        scaled = scaled * 12.0 / ((xLen * xLen + 2.0) * xLen)
        out[0] = sumY - scaled * midEnd
        out[1] = sumY + scaled * (np - midEnd)
    }

    private fun longleyRice(thetaHzn: DoubleArray, f: Double, zg: Cx, dHzn: DoubleArray, he: DoubleArray, gammaE: Double, ns: Double,
                            dh: Double, h: DoubleArray, d: Double, aRef: DoubleArray, w: LongArray, mode: IntArray): Int {
        val ae = 1 / gammaE
        val dHznS0 = sqrt(2.0 * he[0] * ae)
        val dHznS1 = sqrt(2.0 * he[1] * ae)
        val dSml = dHznS0 + dHznS1
        val dMl = dHzn[0] + dHzn[1]
        val thetaLos = -max(thetaHzn[0] + thetaHzn[1], -dMl / ae)
        if (abs(thetaHzn[0]) > 200e-3) w[0] = w[0] or WARN_TX_HZN_ANGLE
        if (abs(thetaHzn[1]) > 200e-3) w[0] = w[0] or WARN_RX_HZN_ANGLE
        if (dHzn[0] < 0.1 * dHznS0) w[0] = w[0] or WARN_TX_HZN_DIST1
        if (dHzn[1] < 0.1 * dHznS1) w[0] = w[0] or WARN_RX_HZN_DIST1
        if (dHzn[0] > 3.0 * dHznS0) w[0] = w[0] or WARN_TX_HZN_DIST2
        if (dHzn[1] > 3.0 * dHznS1) w[0] = w[0] or WARN_RX_HZN_DIST2
        if (ns < 150) return ERR_NS_SMALL
        if (ns > 400) return ERR_NS_LARGE
        if (ns < 250) w[0] = w[0] or WARN_SURFACE_REFRACTIVITY
        if (ae < 4000000 || ae > 13333333) return ERR_EFFECTIVE_EARTH
        if (zg.re <= abs(zg.im)) return ERR_GROUND_IMPEDANCE

        val k3 = (ae * ae / f).pow(THIRD)
        val d3 = max(dSml, dMl + 5.0 * k3)
        val d4 = d3 + 10.0 * k3
        val a3 = diffractionLoss(d3, dHzn, he, zg, ae, dh, h, thetaLos, dSml, f)
        val a4 = diffractionLoss(d4, dHzn, he, zg, ae, dh, h, thetaLos, dSml, f)
        val md = (a4 - a3) / (d4 - d3)
        val ad0 = a3 - md * d3
        val dMin = abs(he[0] - he[1]) / 200e-3
        if (d < dMin) w[0] = w[0] or WARN_PATH_SMALL1
        if (d < 1e3) w[0] = w[0] or WARN_PATH_SMALL2
        if (d > 1000e3) w[0] = w[0] or WARN_PATH_BIG1
        if (d > 2000e3) w[0] = w[0] or WARN_PATH_BIG2

        if (d < dSml) {
            val aSml = dSml * md + ad0
            var d0 = 0.04 * f * he[0] * he[1]
            val d1: Double
            if (ad0 >= 0.0) {
                d0 = min(d0, 0.5 * dMl)
                d1 = d0 + 0.25 * (dMl - d0)
            } else d1 = max(-ad0 / md, 0.25 * dMl)
            val a1 = lineOfSightLoss(d1, he, zg, dh, md, ad0, dSml, f)
            var flag = false
            var k1 = 0.0
            var k2 = 0.0
            if (d0 < d1) {
                val a0 = lineOfSightLoss(d0, he, zg, dh, md, ad0, dSml, f)
                val q = ln(dSml / d0)
                k2 = max(0.0, ((dSml - d0) * (a1 - a0) - (d1 - d0) * (aSml - a0)) / ((dSml - d0) * ln(d1 / d0) - (d1 - d0) * q))
                flag = ad0 > 0.0 || k2 > 0.0
                if (flag) {
                    k1 = (aSml - a0 - k2 * q) / (dSml - d0)
                    if (k1 < 0.0) {
                        k1 = 0.0
                        k2 = fdim(aSml, a0) / q
                        if (k2 == 0.0) k1 = md
                    }
                }
            }
            if (!flag) {
                k1 = fdim(aSml, a1) / (dSml - d1)
                k2 = 0.0
                if (k1 == 0.0) k1 = md
            }
            val ao = aSml - k1 * dSml - k2 * ln(dSml)
            aRef[0] = ao + k1 * d + k2 * ln(d)
            mode[0] = MODE_LOS
        } else {
            val d5 = dMl + 200e3
            val d6 = dMl + 400e3
            val h0 = doubleArrayOf(-1.0)
            val a6 = troposcatterLoss(d6, thetaHzn, dHzn, he, ae, ns, f, thetaLos, h0)
            val a5 = troposcatterLoss(d5, thetaHzn, dHzn, he, ae, ns, f, thetaLos, h0)
            val ms: Double; val as0: Double; val dx: Double
            if (a5 < 1000.0) {
                ms = (a6 - a5) / 200e3
                dx = max(max(dSml, dMl + 1.088 * k3 * ln(f)), (a5 - ad0 - ms * d5) / (md - ms))
                as0 = (md - ms) * dx + ad0
            } else { ms = md; as0 = ad0; dx = 10e6 }
            if (d > dx) { aRef[0] = ms * d + as0; mode[0] = MODE_TROPOSCATTER }
            else { aRef[0] = md * d + ad0; mode[0] = MODE_DIFFRACTION }
        }
        aRef[0] = max(aRef[0], 0.0)
        return SUCCESS
    }

    private fun diffractionLoss(d: Double, dHzn: DoubleArray, he: DoubleArray, zg: Cx, ae: Double, dh: Double, h: DoubleArray,
                                thetaLos: Double, dSml: Double, f: Double): Double {
        val ak = knifeEdge(d, f, ae, thetaLos, dHzn)
        val ase = smoothEarth(d, f, ae, thetaLos, dHzn, he, zg)
        val sigmaHd = sigmaH(terrainRoughness(dSml, dh))
        val afo = min(15.0, 5 * log10(1.0 + 1e-5 * h[0] * h[1] * f * sigmaHd))
        val dhd = terrainRoughness(d, dh)
        var q = h[0] * h[1]
        val qk = he[0] * he[1] - q
        q += 10.0   // point-to-point mode
        val term1 = sqrt(1.0 + qk / q)
        val dMl = dHzn[0] + dHzn[1]
        q = (term1 + (-thetaLos * ae + dMl) / d) * min(dhd * f / 47.7, 6283.2)
        val wt = 25.1 / (25.1 + sqrt(q))
        return wt * ase + (1.0 - wt) * ak + afo
    }

    private fun lineOfSightLoss(d: Double, he: DoubleArray, zg: Cx, dh: Double, md: Double, ad0: Double, dSml: Double, f: Double): Double {
        val sigmaHd = sigmaH(terrainRoughness(d, dh))
        val wn = f / 47.7
        val sinPsi = (he[0] + he[1]) / sqrt(d * d + (he[0] + he[1]).pow(2))
        var re = (Cx(sinPsi, 0.0) - zg) / (Cx(sinPsi, 0.0) + zg) * exp(-min(10.0, wn * sigmaHd * sinPsi))
        val q = re.re * re.re + re.im * re.im
        if (q < 0.25 || q < sinPsi) re = re * sqrt(sinPsi / q)
        var dPhi = wn * 2.0 * he[0] * he[1] / d
        if (dPhi > PI / 2.0) dPhi = PI - (PI / 2.0).pow(2) / dPhi
        val rr = Cx(cos(dPhi), -sin(dPhi)) + re
        val at = -10 * log10(rr.re * rr.re + rr.im * rr.im)
        val ad = md * d + ad0
        val wt = 1 / (1 + f * dh / max(10e3, dSml))
        return wt * at + (1 - wt) * ad
    }

    private fun knifeEdge(d: Double, f: Double, ae: Double, thetaLos: Double, dHzn: DoubleArray): Double {
        val dMl = dHzn[0] + dHzn[1]
        val thetaNlos = d / ae - thetaLos
        val dNlos = d - dMl
        val v1 = 0.0795775 * (f / 47.7) * thetaNlos * thetaNlos * dHzn[0] * dNlos / (dNlos + dHzn[0])
        val v2 = 0.0795775 * (f / 47.7) * thetaNlos * thetaNlos * dHzn[1] * dNlos / (dNlos + dHzn[1])
        return fresnel(v1) + fresnel(v2)
    }

    private fun fresnel(v2: Double) = if (v2 < 5.76) 6.02 + 9.11 * sqrt(v2) - 1.27 * v2 else 12.953 + 10 * log10(v2)

    private fun smoothEarth(d: Double, f: Double, ae: Double, thetaLos: Double, dHzn: DoubleArray, he: DoubleArray, zg: Cx): Double {
        val thetaNlos = d / ae - thetaLos
        val dMl = dHzn[0] + dHzn[1]
        val a = doubleArrayOf((d - dMl) / (d / ae - thetaLos), 0.5 * dHzn[0] * dHzn[0] / he[0], 0.5 * dHzn[1] * dHzn[1] / he[1])
        val dKm = doubleArrayOf(a[0] * thetaNlos / 1000.0, dHzn[0] / 1000.0, dHzn[1] / 1000.0)
        val c0 = DoubleArray(3); val k = DoubleArray(3); val b0 = DoubleArray(3)
        val zgAbs = zg.abs()
        for (i in 0..2) {
            c0[i] = ((4.0 / 3.0) * A0 / a[i]).pow(THIRD)
            k[i] = 0.017778 * c0[i] * f.pow(-THIRD) / zgAbs
            b0[i] = 1.607 - k[i]
        }
        val f3 = f.pow(THIRD)
        val x1 = b0[1] * c0[1] * c0[1] * f3 * dKm[1]
        val x2 = b0[2] * c0[2] * c0[2] * f3 * dKm[2]
        val x0 = b0[0] * c0[0] * c0[0] * f3 * dKm[0] + x1 + x2
        val fx0 = heightFunction(x1, k[1])
        val fx1 = heightFunction(x2, k[2])
        val gx = 0.05751 * x0 - 10.0 * log10(x0)
        return gx - fx0 - fx1 - 20
    }

    private fun heightFunction(x: Double, k: Double): Double {
        var result: Double
        if (x < 200.0) {
            val w = -ln(k)
            if (k < 1e-5 || x * w * w * w > 5495.0) {
                result = -117.0
                if (x > 1.0) result = 17.372 * ln(x) + result
            } else result = 2.5e-5 * x * x / k - 8.686 * w - 15.0
        } else {
            result = 0.05751 * x - 4.343 * ln(x)
            if (x < 2000) {
                val w = 0.0134 * x * exp(-0.005 * x)
                result = (1.0 - w) * result + w * (17.372 * ln(x) - 117.0)
            }
        }
        return result
    }

    private fun sigmaH(dh: Double) = 0.78 * dh * exp(-0.5 * dh.pow(0.25))
    private fun terrainRoughness(d: Double, dh: Double) = dh * (1.0 - 0.8 * exp(-d / 50e3))

    private val H0A = doubleArrayOf(25.0, 80.0, 177.0, 395.0, 705.0)
    private val H0B = doubleArrayOf(24.0, 45.0, 68.0, 80.0, 105.0)
    private fun h0Curve(j: Int, r: Double) = 10 * log10(1 + H0A[j] * (1 / r).pow(4) + H0B[j] * (1.0 / r).pow(2))
    private fun h0Function(r: Double, etaIn: Double): Double {
        val eta = min(max(etaIn, 1.0), 5.0)
        val i = eta.toInt()
        val q = eta - i
        var result = h0Curve(i - 1, r)
        if (q != 0.0) result = (1.0 - q) * result + q * h0Curve(i, r)
        return result
    }

    private fun fFunction(td: Double): Double {
        val i = if (td <= 10e3) 0 else if (td <= 70e3) 1 else 2
        val a = doubleArrayOf(133.4, 104.6, 71.8); val b = doubleArrayOf(0.332e-3, 0.212e-3, 0.157e-3); val c = doubleArrayOf(-10.0, -2.5, 5.0)
        return a[i] + b[i] * td + c[i] * log10(td)
    }

    private fun troposcatterLoss(d: Double, thetaHzn: DoubleArray, dHzn: DoubleArray, he: DoubleArray, ae: Double, ns: Double, f: Double,
                                 thetaLos: Double, h0: DoubleArray): Double {
        val wn = f / 47.7
        var hh: Double
        if (h0[0] > 15.0) hh = h0[0]
        else {
            var ad = dHzn[0] - dHzn[1]
            var rr = he[1] / he[0]
            if (ad < 0.0) { ad = -ad; rr = 1.0 / rr }
            val theta = thetaHzn[0] + thetaHzn[1] + d / ae
            val r1 = 2.0 * wn * theta * he[0]
            val r2 = 2.0 * wn * theta * he[1]
            if (r1 < 0.2 && r2 < 0.2) return 1001.0
            var s = (d - ad) / (d + ad)
            val q = min(max(0.1, rr / s), 10.0)
            s = max(0.1, s)
            val hc = (d - ad) * (d + ad) * theta * 0.25 / d
            val z0 = 1.7556e3; val z1 = 8.0e3
            val etaS = (hc / z0) * (1.0 + (0.031 - ns * 2.32e-3 + ns * ns * 5.67e-6) * exp(-min(1.7, hc / z1).pow(6)))
            val h00 = (h0Function(r1, etaS) + h0Function(r2, etaS)) / 2
            val dH0 = min(h00, 6.0 * (0.6 - log10(max(etaS, 1.0))) * log10(s) * log10(q))
            hh = h00 + dH0
            hh = max(hh, 0.0)
            if (etaS < 1.0) hh = etaS * hh + (1.0 - etaS) * 10 * log10(((1.0 + SQRT2 / r1) * (1.0 + SQRT2 / r2)).pow(2) * (r1 + r2) / (r1 + r2 + 2 * SQRT2))
            if (hh > 15.0 && h0[0] >= 0.0) hh = h0[0]
        }
        h0[0] = hh
        val th = d / ae - thetaLos
        return fFunction(th * d) + 10 * log10(wn * 47.7 * th.pow(4)) - 0.1 * (ns - 301.0) * exp(-th * d / 40e3) + hh
    }

    fun freeSpaceLoss(d: Double, f: Double) = 32.45 + 20.0 * log10(f) + 20.0 * log10(d / 1000.0)

    /** NTIA InverseComplementaryCumulativeDistributionFunction (q as a fraction, 0 < q < 1). */
    fun invQ(q: Double): Double {
        var x = q
        if (q > 0.5) x = 1.0 - x
        val t = sqrt(-2.0 * ln(x))
        val zeta = ((0.010328 * t + 0.802853) * t + 2.515516) / (((0.001308 * t + 0.189269) * t + 1.432788) * t + 1.0)
        var r = t - zeta
        if (q > 0.5) r = -r
        return r
    }

    private fun curve(c1: Double, c2: Double, x1: Double, x2: Double, x3: Double, de: Double) =
        (c1 + c2 / (1.0 + ((de - x2) / x3).pow(2))) * (de / x1).pow(2) / (1.0 + (de / x1).pow(2))

    private val ALL_YEAR = arrayOf(
        doubleArrayOf(-9.67, -0.62, 1.26, -9.21, -0.62, -0.39, 3.15),
        doubleArrayOf(12.7, 9.19, 15.5, 9.05, 9.19, 2.86, 857.9),
        doubleArrayOf(144.9e3, 228.9e3, 262.6e3, 84.1e3, 228.9e3, 141.7e3, 2222.0e3),
        doubleArrayOf(190.3e3, 205.2e3, 185.2e3, 101.1e3, 205.2e3, 315.9e3, 164.8e3),
        doubleArrayOf(133.8e3, 143.6e3, 99.8e3, 98.6e3, 143.6e3, 167.4e3, 116.3e3),
    )
    private val BSM1 = doubleArrayOf(2.13, 2.66, 6.11, 1.98, 2.68, 6.86, 8.51)
    private val BSM2 = doubleArrayOf(159.5, 7.67, 6.65, 13.11, 7.16, 10.38, 169.8)
    private val XSM1 = doubleArrayOf(762.2e3, 100.4e3, 138.2e3, 139.1e3, 93.7e3, 187.8e3, 609.8e3)
    private val XSM2 = doubleArrayOf(123.6e3, 172.5e3, 242.2e3, 132.7e3, 186.8e3, 169.6e3, 119.9e3)
    private val XSM3 = doubleArrayOf(94.5e3, 136.4e3, 178.6e3, 193.5e3, 133.5e3, 108.9e3, 106.6e3)
    private val BSP1 = doubleArrayOf(2.11, 6.87, 10.08, 3.68, 4.75, 8.58, 8.43)
    private val BSP2 = doubleArrayOf(102.3, 15.53, 9.60, 159.3, 8.12, 13.97, 8.19)
    private val XSP1 = doubleArrayOf(636.9e3, 138.7e3, 165.3e3, 464.4e3, 93.2e3, 216.0e3, 136.2e3)
    private val XSP2 = doubleArrayOf(134.8e3, 143.7e3, 225.7e3, 93.1e3, 135.9e3, 152.0e3, 188.5e3)
    private val XSP3 = doubleArrayOf(95.6e3, 98.6e3, 129.7e3, 94.2e3, 113.4e3, 122.7e3, 122.9e3)
    private val C_D = doubleArrayOf(1.224, 0.801, 1.380, 1.000, 1.224, 1.518, 1.518)
    private val Z_D = doubleArrayOf(1.282, 2.161, 1.282, 20.0, 1.282, 1.282, 1.282)
    private val BFM1 = doubleArrayOf(1.0, 1.0, 1.0, 1.0, 0.92, 1.0, 1.0)
    private val BFM2 = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.25, 0.0, 0.0)
    private val BFM3 = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 1.77, 0.0, 0.0)
    private val BFP1 = doubleArrayOf(1.0, 0.93, 1.0, 0.93, 0.93, 1.0, 1.0)
    private val BFP2 = doubleArrayOf(0.0, 0.31, 0.0, 0.19, 0.31, 0.0, 0.0)
    private val BFP3 = doubleArrayOf(0.0, 2.00, 0.0, 1.79, 2.00, 0.0, 0.0)

    private fun variability(time: Double, location: Double, situation: Double, he: DoubleArray, dh: Double, f: Double, d: Double,
                            aRef: Double, climate: Int, mdvar: Int, w: LongArray): Double {
        var zT = invQ(time / 100)
        var zL = invQ(location / 100)
        val zS = invQ(situation / 100)
        val c = climate - 1
        val wn = f / 47.7
        val dex = sqrt(2 * A9000 * he[0]) + sqrt(2 * A9000 * he[1]) + (575.7e12 / wn).pow(THIRD)
        val de = if (d < dex) 130e3 * d / dex else 130e3 + d - dex
        var md = mdvar
        val plus20 = md >= 20
        if (plus20) md -= 20
        val sigmaS = if (plus20) 0.0 else 5.0 + 3.0 * exp(-de / 100e3)
        val plus10 = md >= 10
        if (plus10) md -= 10
        val vMed = curve(ALL_YEAR[0][c], ALL_YEAR[1][c], ALL_YEAR[2][c], ALL_YEAR[3][c], ALL_YEAR[4][c], de)
        when (md) {
            0 -> { zT = zS; zL = zS }
            1 -> zL = zS
            2 -> zL = zT
        }
        if (abs(zT) > 3.10 || abs(zL) > 3.10 || abs(zS) > 3.10) w[0] = w[0] or WARN_EXTREME_VAR
        val sigmaL = if (plus10) 0.0 else { val dhd = terrainRoughness(d, dh); 10.0 * wn * dhd / (wn * dhd + 13.0) }
        val yL = sigmaL * zL
        val q = ln(0.133 * wn)
        val gMinus = BFM1[c] + BFM2[c] / ((BFM3[c] * q).pow(2) + 1.0)
        val gPlus = BFP1[c] + BFP2[c] / ((BFP3[c] * q).pow(2) + 1.0)
        val sTMinus = curve(BSM1[c], BSM2[c], XSM1[c], XSM2[c], XSM3[c], de) * gMinus
        val sTPlus = curve(BSP1[c], BSP2[c], XSP1[c], XSP2[c], XSP3[c], de) * gPlus
        val sTD = C_D[c] * sTPlus
        val tgtd = (sTPlus - sTD) * Z_D[c]
        val sigmaT = if (zT < 0.0) sTMinus else if (zT <= Z_D[c]) sTPlus else sTD + tgtd / zT
        val yT = sigmaT * zT
        val ysTemp = sigmaS * sigmaS + yT * yT / (7.8 + zS * zS) + yL * yL / (24.0 + zS * zS)
        val yR: Double; val yS: Double
        when (md) {
            0 -> { yR = 0.0; yS = sqrt(sigmaT * sigmaT + sigmaL * sigmaL + ysTemp) * zS }
            1 -> { yR = yT; yS = sqrt(sigmaL * sigmaL + ysTemp) * zS }
            2 -> { yR = sqrt(sigmaT * sigmaT + sigmaL * sigmaL) * zT; yS = sqrt(ysTemp) * zS }
            else -> { yR = yT + yL; yS = sqrt(ysTemp) * zS }
        }
        var result = aRef - vMed - yR - yS
        if (result < 0.0) result = result * (29.0 - result) / (29.0 - 10.0 * result)
        return result
    }
}
