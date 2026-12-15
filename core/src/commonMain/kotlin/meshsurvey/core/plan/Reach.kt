package meshsurvey.core.plan

/**
 * Added and shared visible area of a candidate site against the operator's baseline, on one fixed study grid with one
 * scoring mask for every site compared. Cells outside the mask (unknown terrain anywhere on a needed path) never count.
 */
data class Reach(val addedM2: Double, val sharedM2: Double)

fun reach(base: BooleanArray, site: BooleanArray, valid: BooleanArray, areaM2: DoubleArray): Reach {
    require(base.size == site.size && base.size == valid.size && base.size == areaM2.size)
    var added = 0.0
    var shared = 0.0
    for (i in base.indices) {
        if (!valid[i] || !site[i]) continue
        require(areaM2[i].isFinite() && areaM2[i] > 0)
        if (base[i]) shared += areaM2[i] else added += areaM2[i]
    }
    return Reach(added, shared)
}
