package com.portolan.app.domain.geo

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A 2-D projective transform. [h] holds the 3 × 3 matrix in row-major order,
 * normalised so that h[8] == 1.
 */
class Homography(h: DoubleArray) {
    val h: DoubleArray = h.copyOf()

    init {
        require(h.size == 9) { "Homography needs 9 coefficients, got ${h.size}" }
        require(h.all { it.isFinite() }) { "Homography coefficients must be finite" }
    }

    /** Maps (x, y) through the transform. */
    fun apply(x: Double, y: Double): Pair<Double, Double> {
        val w = h[6] * x + h[7] * y + h[8]
        val u = (h[0] * x + h[1] * y + h[2]) / w
        val v = (h[3] * x + h[4] * y + h[5]) / w
        return u to v
    }

    /** Returns the inverse transform; throws if the matrix is singular. */
    fun inverse(): Homography {
        val a = h
        val c00 = a[4] * a[8] - a[5] * a[7]
        val c01 = a[5] * a[6] - a[3] * a[8]
        val c02 = a[3] * a[7] - a[4] * a[6]
        val det = a[0] * c00 + a[1] * c01 + a[2] * c02
        if (det == 0.0 || !det.isFinite()) {
            throw IllegalStateException("Homography is singular")
        }
        val inv = doubleArrayOf(
            c00, a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4],
            c01, a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5],
            c02, a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3],
        )
        return fromUnnormalised(inv)
    }

    override fun equals(other: Any?): Boolean = other is Homography && h.contentEquals(other.h)

    override fun hashCode(): Int = h.contentHashCode()

    override fun toString(): String = "Homography(${h.joinToString()})"

    companion object {
        val IDENTITY = Homography(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        /**
         * The affine transform in the PDF CTM convention: X = a·x + c·y + e, Y = b·x + d·y + f.
         */
        fun affine(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double): Homography =
            Homography(doubleArrayOf(a, c, e, b, d, f, 0.0, 0.0, 1.0))

        /**
         * Fits the affine transform mapping [src] onto [dst], least squares over all point pairs.
         * Throws [IllegalArgumentException] for fewer than 3 points or a collinear configuration.
         */
        fun fitAffine(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>): Homography {
            require(src.size == dst.size) { "src and dst sizes differ: ${src.size} vs ${dst.size}" }
            require(src.size >= 3) { "Need at least 3 point pairs, got ${src.size}" }
            require((src + dst).all { it.first.isFinite() && it.second.isFinite() }) {
                "Points must be finite"
            }
            val n = src.size
            val cx = src.sumOf { it.first } / n
            val cy = src.sumOf { it.second } / n
            val cu = dst.sumOf { it.first } / n
            val cv = dst.sumOf { it.second } / n
            // Normal equations on centred coordinates: [sxx sxy; sxy syy] · [p; q] = [sxu; syu].
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            var sxu = 0.0; var syu = 0.0; var sxv = 0.0; var syv = 0.0
            for (k in 0 until n) {
                val x = src[k].first - cx
                val y = src[k].second - cy
                val u = dst[k].first - cu
                val v = dst[k].second - cv
                sxx += x * x; sxy += x * y; syy += y * y
                sxu += x * u; syu += y * u; sxv += x * v; syv += y * v
            }
            val det = sxx * syy - sxy * sxy
            if (!(sxx > 0.0 && syy > 0.0) || !(det > 1e-12 * sxx * syy) || !det.isFinite()) {
                throw IllegalArgumentException("Degenerate point configuration (collinear points)")
            }
            val a = (syy * sxu - sxy * syu) / det
            val c = (sxx * syu - sxy * sxu) / det
            val b = (syy * sxv - sxy * syv) / det
            val d = (sxx * syv - sxy * sxv) / det
            val e = cu - a * cx - c * cy
            val f = cv - b * cx - d * cy
            return affine(a, b, c, d, e, f)
        }

        /**
         * Fits the homography mapping [src] onto [dst] by the direct linear transform with
         * Hartley normalisation, least squares over all point pairs (h[8] fixed to 1).
         * Throws [IllegalArgumentException] for fewer than 4 points or a degenerate configuration.
         */
        fun fit(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>): Homography {
            require(src.size == dst.size) { "src and dst sizes differ: ${src.size} vs ${dst.size}" }
            require(src.size >= 4) { "Need at least 4 point pairs, got ${src.size}" }
            require((src + dst).all { it.first.isFinite() && it.second.isFinite() }) {
                "Points must be finite"
            }

            val ts = normalisation(src)
            val td = normalisation(dst)
            val ns = src.map { applyAffine(ts, it) }
            val nd = dst.map { applyAffine(td, it) }

            // Accumulate the normal equations AᵀA h = Aᵀb.
            val ata = Array(8) { DoubleArray(8) }
            val atb = DoubleArray(8)
            val row = DoubleArray(8)
            fun accumulate(rhs: Double) {
                for (i in 0 until 8) {
                    if (row[i] == 0.0) continue
                    for (j in 0 until 8) ata[i][j] += row[i] * row[j]
                    atb[i] += row[i] * rhs
                }
            }
            for (k in ns.indices) {
                val (x, y) = ns[k]
                val (u, v) = nd[k]
                row.fill(0.0)
                row[0] = x; row[1] = y; row[2] = 1.0
                row[6] = -u * x; row[7] = -u * y
                accumulate(u)
                row.fill(0.0)
                row[3] = x; row[4] = y; row[5] = 1.0
                row[6] = -v * x; row[7] = -v * y
                accumulate(v)
            }

            val sol = solve(ata, atb)
                ?: throw IllegalArgumentException("Degenerate point configuration")
            val hn = doubleArrayOf(sol[0], sol[1], sol[2], sol[3], sol[4], sol[5], sol[6], sol[7], 1.0)

            // Denormalise: H = Td⁻¹ · Hn · Ts.
            val full = multiply(multiply(invertAffine(td), hn), ts)
            return try {
                fromUnnormalised(full)
            } catch (e: IllegalStateException) {
                throw IllegalArgumentException("Degenerate point configuration", e)
            }
        }

        private fun fromUnnormalised(m: DoubleArray): Homography {
            val scale = m.maxOf { abs(it) }
            if (!(scale > 0.0) || abs(m[8]) < 1e-14 * scale || !m[8].isFinite()) {
                throw IllegalStateException("Homography cannot be normalised (h[8] ≈ 0)")
            }
            val d = m[8]
            return Homography(DoubleArray(9) { m[it] / d })
        }

        /** Similarity transform moving the centroid to the origin with mean distance √2. */
        private fun normalisation(pts: List<Pair<Double, Double>>): DoubleArray {
            val cx = pts.sumOf { it.first } / pts.size
            val cy = pts.sumOf { it.second } / pts.size
            val meanDist = pts.sumOf { sqrt((it.first - cx) * (it.first - cx) + (it.second - cy) * (it.second - cy)) } / pts.size
            require(meanDist > 0.0 && meanDist.isFinite()) { "Degenerate point configuration (coincident points)" }
            val s = sqrt(2.0) / meanDist
            return doubleArrayOf(s, 0.0, -s * cx, 0.0, s, -s * cy, 0.0, 0.0, 1.0)
        }

        private fun applyAffine(t: DoubleArray, p: Pair<Double, Double>): Pair<Double, Double> =
            (t[0] * p.first + t[1] * p.second + t[2]) to (t[3] * p.first + t[4] * p.second + t[5])

        private fun invertAffine(t: DoubleArray): DoubleArray {
            // t is a uniform scale + translation: [s 0 tx; 0 s ty; 0 0 1].
            val s = t[0]
            return doubleArrayOf(1 / s, 0.0, -t[2] / s, 0.0, 1 / s, -t[5] / s, 0.0, 0.0, 1.0)
        }

        private fun multiply(a: DoubleArray, b: DoubleArray): DoubleArray {
            val r = DoubleArray(9)
            for (i in 0 until 3) for (j in 0 until 3) {
                var sum = 0.0
                for (k in 0 until 3) sum += a[i * 3 + k] * b[k * 3 + j]
                r[i * 3 + j] = sum
            }
            return r
        }

        /** Gaussian elimination with partial pivoting; returns null if (near-)singular. */
        private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
            val n = b.size
            val m = Array(n) { a[it].copyOf() }
            val x = b.copyOf()
            val scale = m.maxOf { r -> r.maxOf { abs(it) } }
            if (!(scale > 0.0)) return null
            val tol = 1e-12 * scale
            for (col in 0 until n) {
                var piv = col
                for (r in col + 1 until n) if (abs(m[r][col]) > abs(m[piv][col])) piv = r
                if (abs(m[piv][col]) <= tol) return null
                if (piv != col) {
                    val tr = m[piv]; m[piv] = m[col]; m[col] = tr
                    val tb = x[piv]; x[piv] = x[col]; x[col] = tb
                }
                for (r in col + 1 until n) {
                    val f = m[r][col] / m[col][col]
                    if (f == 0.0) continue
                    for (c in col until n) m[r][c] -= f * m[col][c]
                    x[r] -= f * x[col]
                }
            }
            for (r in n - 1 downTo 0) {
                var sum = x[r]
                for (c in r + 1 until n) sum -= m[r][c] * x[c]
                x[r] = sum / m[r][r]
            }
            return if (x.all { it.isFinite() }) x else null
        }
    }
}
