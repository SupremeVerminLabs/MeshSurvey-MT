@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package meshsurvey.ui

import kotlinx.cinterop.BetaInteropApi
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject
import kotlin.native.ref.WeakReference

internal fun appSupportDirectory(): NSURL =
    checkNotNull(NSFileManager.defaultManager.URLForDirectory(
        NSApplicationSupportDirectory, NSUserDomainMask, appropriateForURL = null, create = true, error = null,
    )) { "Application Support is unavailable." }

@OptIn(BetaInteropApi::class)
internal class IosFiles : NSObject(), UIDocumentPickerDelegateProtocol {
    var host: WeakReference<UIViewController>? = null
    private var importResult: ((String?) -> Unit)? = null

    fun share(name: String, bytes: ByteArray, done: (String?) -> Unit) {
        val presenter = presenter() ?: return done(null)
        val safeName = name.substringAfterLast('/').substringAfterLast('\\')
        if (safeName.isBlank() || safeName == "." || safeName == "..") return done(null)
        val files = NSFileManager.defaultManager
        val folder = NSURL.fileURLWithPath(NSTemporaryDirectory(), isDirectory = true)
            .URLByAppendingPathComponent("meshsurvey-${NSUUID().UUIDString}", isDirectory = true) ?: return done(null)
        if (!files.createDirectoryAtURL(folder, withIntermediateDirectories = true, attributes = null, error = null)) return done(null)
        val url = folder.URLByAppendingPathComponent(safeName)
        if (url == null || !bytes.toData().writeToURL(url, atomically = true)) {
            files.removeItemAtURL(folder, error = null)
            return done(null)
        }
        val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
        sheet.popoverPresentationController?.sourceView = presenter.view
        sheet.completionWithItemsHandler = { _, completed, _, _ ->
            files.removeItemAtURL(folder, error = null)
            done(safeName.takeIf { completed })
        }
        presenter.presentViewController(sheet, animated = true, completion = null)
    }

    fun openText(done: (String?) -> Unit) {
        val presenter = presenter() ?: return done(null)
        if (importResult != null) return done(null)
        importResult = done
        // Import mode gives the app a copy it can read without holding a security-scoped bookmark.
        val picker = UIDocumentPickerViewController(documentTypes = listOf("public.data"), inMode = UIDocumentPickerMode.UIDocumentPickerModeImport)
        picker.delegate = this
        presenter.presentViewController(picker, animated = true, completion = null)
    }

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
        val text = url?.let { NSData.dataWithContentsOfURL(it)?.toByteArray()?.decodeToString() }
        completeImport(text)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = completeImport(null)

    private fun completeImport(text: String?) {
        val done = importResult
        importResult = null
        done?.invoke(text)
    }

    private fun presenter(): UIViewController? {
        var top = host?.get() ?: return null
        while (true) top = top.presentedViewController ?: return top.takeIf { it.view.window != null }
    }
}
