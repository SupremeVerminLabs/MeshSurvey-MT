package meshsurvey.core.hardware

/**
 * The scenes the node builder preview draws: a part alone, or a part on a base slot over a placeholder board. Shared by the
 * in-app preview and the CI pictures so both show the same thing.
 */
object PartPreview {
    val BOARD = GlbMaterial("placeholder board", 0.10f, 0.28f, 0.16f, 1f, 0.05f, 0.6f)
    val SOCKET = GlbMaterial("placeholder socket", 0.85f, 0.85f, 0.82f, 1f, 0f, 0.5f)

    fun alone(model: GlbModel, sidecar: PartSidecar?) = PartScene().apply { add(model, sidecar?.metersPerUnit ?: 1.0) }

    /**
     * [model] on [mount] over a board of [base]'s outline. The board top sits 0.8 mm under the socket surface and is 1.6 mm
     * thick, and the socket block is 6 × 1.6 mm: all three are guesses until a real base model arrives.
     */
    fun onSlot(model: GlbModel, sidecar: PartSidecar, mount: PartCheck.Mount, base: PartCheck.PlaceholderBase = PartCheck.RAK19007) =
        PartScene().apply {
            val p = mount.positionM
            val top = p[1] - 0.0008
            addBox(doubleArrayOf(0.0, top - 0.0016, -base.depthMm / 1000), doubleArrayOf(base.widthMm / 1000, top, 0.0), BOARD)
            addBox(doubleArrayOf(p[0] - 0.003, top, p[2] - 0.0008), doubleArrayOf(p[0] + 0.003, p[1], p[2] + 0.0008), SOCKET)
            add(model, sidecar.metersPerUnit, mount.yawDeg, p)
        }
}
