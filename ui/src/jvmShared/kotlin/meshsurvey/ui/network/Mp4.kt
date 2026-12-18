package meshsurvey.ui.network

import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.common.model.Rational
import java.io.File

/** MP4 on Android and desktop through JCodec, a pure-Java H.264 encoder (BSD licence), so both use the same tested code. */
actual fun mp4Writer(width: Int, height: Int, fps: Int): VideoWriter? = JcodecMp4(width, height, fps)

private class JcodecMp4(width: Int, height: Int, fps: Int) : VideoWriter {
    // The encoder seeks back to write the header, so it writes to a temporary file, read back and deleted at the end.
    private val file = File.createTempFile("meshsurvey-clip", ".mp4")
    private val channel = NIOUtils.writableFileChannel(file.absolutePath)
    private val encoder = SequenceEncoder.createWithFps(channel, Rational.R(fps, 1))
    private val picture = Picture.create(width, height, ColorSpace.RGB)

    override fun frame(argb: IntArray) {
        // JCodec keeps 8-bit samples as signed bytes offset by 128, interleaved R, G, B.
        val d = picture.getPlaneData(0)
        var o = 0
        for (c in argb) {
            d[o++] = ((c shr 16 and 0xff) - 128).toByte()
            d[o++] = ((c shr 8 and 0xff) - 128).toByte()
            d[o++] = ((c and 0xff) - 128).toByte()
        }
        encoder.encodeNativeFrame(picture)
    }

    override fun finish(): ByteArray = try {
        encoder.finish()
        channel.close()
        file.readBytes()
    } finally { file.delete() }

    override fun cancel() {
        runCatching { channel.close() }
        file.delete()
    }
}
