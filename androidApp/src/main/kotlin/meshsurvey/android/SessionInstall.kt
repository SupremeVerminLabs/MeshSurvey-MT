package meshsurvey.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import meshsurvey.core.update.InstallStatus
import meshsurvey.ui.UpdateResult
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Installs a downloaded, verified update APK through a PackageInstaller session (the supported way since Android 10),
 * instead of handing the file to the installer screen with ACTION_VIEW, which could sit at "Installing…" on Samsung phones.
 * The session reports its result, so a refusal or a cancel is shown instead of a spinner that never ends.
 *
 * On Android 12+ an app updating itself may skip the confirm screen (Android decides; the user already tapped
 * Download and install). Where Android still wants a confirmation, its screen is opened.
 */
object SessionInstall {
    /** How long to wait for Android's answer before telling the user it is still pending. */
    private const val WAIT_MINUTES = 3L

    fun install(app: Context, apk: File, progress: (Float) -> Unit): UpdateResult {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        val action = "${app.packageName}.UPDATE_INSTALL_STATUS.$id"
        val results = LinkedBlockingQueue<Pair<Int, String?>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 1)
                if (status == InstallStatus.PENDING_USER_ACTION) {
                    // Android wants the user to confirm: open its screen (the app is on screen, the user just tapped install)
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        ?: results.offer(1 to "Android asked for a confirmation but gave no screen to show")
                } else results.offer(status to intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { input ->
                        val buf = ByteArray(64 * 1024); var done = 0L; val total = apk.length().coerceAtLeast(1)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            val f = done.toFloat() / total
                            s.setStagingProgress(f); progress(f)
                        }
                    }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val sender = PendingIntent.getBroadcast(app, id, Intent(action).setPackage(app.packageName), flags).intentSender
                s.commit(sender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            runCatching { app.unregisterReceiver(receiver) }
            throw e
        }
        // On success Android replaces this app and closes it, so a success answer is rarely seen here.
        val answer = results.poll(WAIT_MINUTES, TimeUnit.MINUTES)
        runCatching { app.unregisterReceiver(receiver) }
        return when {
            answer == null -> UpdateResult("Android's installer has not answered yet. If its confirm screen is open, tap Install there; " +
                "otherwise tap Download and install again.", tryAgain = true)
            else -> InstallStatus.problem(answer.first, answer.second)?.let { UpdateResult(it, tryAgain = true) }
                ?: UpdateResult("Installed. MeshSurvey restarts as the new version.")
        }
    }
}
