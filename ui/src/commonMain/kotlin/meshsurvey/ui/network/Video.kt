package meshsurvey.ui.network

/** Writes video frames (0xAARRGGBB, row by row) into one file held in memory. */
interface VideoWriter {
    fun frame(argb: IntArray)
    /** Ends the file and returns its bytes. */
    fun finish(): ByteArray
    /** Drops a half-written file. */
    fun cancel()
}

/**
 * An MP4 (H.264) writer for frames of [width] x [height] pixels at [fps] frames a second, or null where the platform has none.
 * Width and height must be multiples of 16; [NetworkClip] pads frames to fit.
 */
expect fun mp4Writer(width: Int, height: Int, fps: Int): VideoWriter?
