package io.github.intelati26.simplemodelview

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import simplemodelview.UpdateChannel
import simplemodelview.UpdateInfo
import simplemodelview.Updates
import simplemodelview.userAgent
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The app's own updater: reads the project's GitHub releases (the beta line for the release app, the rolling "alpha" release for the alpha app), compares the build NUMBER
 * (the version code: two alphas are both called 0.5.2-next), downloads the APK and hands it to the system's installer. Android installs it only when it is signed with the
 * installed app's own key, so a download that was tampered with cannot replace the app.
 */
object Updater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val checkedAt: Long) : State
        data class Available(val info: UpdateInfo) : State
        data class Downloading(val info: UpdateInfo, val done: Long, val total: Long) : State
        data class Installing(val info: UpdateInfo) : State
        data class NeedsPermission(val info: UpdateInfo) : State
        data class Failed(val message: String, val info: UpdateInfo?) : State
    }

    private val _state = MutableStateFlow<State>(Updater.State.Idle)
    val state: StateFlow<State> = _state

    internal fun set(s: State) { _state.value = s }

    fun channel(context: Context) = UpdateChannel.forPackage(context.packageName)

    fun installedCode(context: Context): Int = try {
        androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt()
    } catch (_: Exception) { 0 }

    /** The check on opening the app: at most once a day (the answer is remembered; a failed check does not count). */
    suspend fun checkIfDue(context: Context) {
        val last = AppContainer.prefs.getLong("update_checked", 0L)
        if (System.currentTimeMillis() - last < 24L * 3600 * 1000) return
        check(context)
    }

    suspend fun check(context: Context) {
        if (_state.value is State.Downloading || _state.value is State.Installing) return
        _state.value = State.Checking
        try {
            val info = Updates.latest(AppContainer.http, channel(context))
            val now = System.currentTimeMillis()
            AppContainer.prefs.edit().putLong("update_checked", now).apply()
            if (info != null && Updates.isNewer(installedCode(context), info)) { _state.value = State.Available(info); UpdateNotifier.offer(context, info) }
            else { _state.value = State.UpToDate(now); UpdateNotifier.clear(context) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = State.Failed("Could not look for an update: ${e.message ?: e.javaClass.simpleName}", null)
        }
    }

    private val client by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    /** Downloads [info]'s APK (checking its SHA-256 when the release gives one) and starts the system's install. */
    suspend fun install(context: Context, info: UpdateInfo) {
        if (!context.packageManager.canRequestPackageInstalls()) { _state.value = State.NeedsPermission(info); return }
        _state.value = State.Downloading(info, 0, -1)
        try {
            val file = withContext(Dispatchers.IO) { download(context, info) }
            _state.value = State.Installing(info)
            withContext(Dispatchers.IO) { commit(context, file) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: e.javaClass.simpleName, info)
        }
    }

    private fun download(context: Context, info: UpdateInfo): File {
        val dir = File(context.cacheDir, "update").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }
        val file = File(dir, info.apkName.ifEmpty { "update.apk" })
        val request = Request.Builder().url(info.apkUrl).header("User-Agent", userAgent(OkHttpHttp.USER_AGENT, AppContainer.prefs.getString("contact_email", "").orEmpty())).build()
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("the download failed (HTTP ${response.code})")
            val body = response.body ?: error("the download was empty")
            val total = body.contentLength()
            var done = 0L
            var lastReport = 0L
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        if (done - lastReport > 256 * 1024) { lastReport = done; _state.value = State.Downloading(info, done, total) }
                    }
                }
            }
        }
        val sum = digest.digest().joinToString("") { "%02x".format(it) }
        if (info.sha256 != null && !sum.equals(info.sha256, ignoreCase = true)) { file.delete(); error("the download does not match the checksum of the release") }
        return file
    }

    private fun commit(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)     // (an update of an app this app installed goes through without a tap)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input -> session.openWrite("update", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) } }
            val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
            val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)      // (the system adds the result to it: it must be mutable)
            session.commit(pending.intentSender)
        }
    }

    /** The system's page where this app is allowed to install apps (the first update asks for it once). */
    fun permissionIntent(context: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
}

/**
 * The notification for a waiting update: one per build (tapping it opens the Overview, where the banner has the Update button), posted only when the user has allowed
 * notifications, and taken down once the app is up to date. A background job looks twice a day, so it arrives without the app being opened.
 */
object UpdateNotifier {
    private const val CHANNEL = "updates"
    private const val NOTE = 43
    private const val WORK = "update_check"

    fun offer(context: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (AppContainer.prefs.getLong("update_notified", 0L) == info.versionCode.toLong()) return
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).putExtra("page", "overview").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lines = info.changes.take(4)
        val note = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Update available")
            .setContentText("${info.versionName} (build ${info.versionCode})")
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText((listOf("${info.versionName} (build ${info.versionCode})") + lines.map { "• $it" }).joinToString("\n")))
            .setAutoCancel(true).setContentIntent(open).build()
        manager.notify(NOTE, note)
        AppContainer.prefs.edit().putLong("update_notified", info.versionCode.toLong()).apply()
    }

    fun clear(context: Context) { context.getSystemService(android.app.NotificationManager::class.java).cancel(NOTE) }

    /** The look twice a day, in the background, on any network (kept if already scheduled). */
    fun schedule(context: Context) {
        val connected = androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()
        androidx.work.WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK, androidx.work.ExistingPeriodicWorkPolicy.KEEP, androidx.work.PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS).setConstraints(connected).build(),
        )
    }
}

class UpdateCheckWorker(context: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Updater.check(applicationContext)      // (posts the notification itself when there is a newer build)
        return Result.success()
    }
}

/** The installer's answer: the confirmation page when the system wants a tap, else the result (the app is replaced and restarted on success). */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.set(Updater.State.Idle)
            else -> {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Updater.set(Updater.State.Failed("The installer said: " + why.ifEmpty { "it did not install" }, null))
            }
        }
    }

    companion object { const val ACTION = "io.github.intelati26.simplemodelview.UPDATE_RESULT" }
}

/** A line on the Overview when a newer build is waiting: its name and number, what changed (one line a family), and the button. Nothing shows otherwise. */
@Composable
internal fun UpdateBanner() {
    val context = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    val info = when (val s = state) { is Updater.State.Available -> s.info; is Updater.State.Downloading -> s.info; is Updater.State.Installing -> s.info; is Updater.State.NeedsPermission -> s.info; else -> null } ?: return
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), shape = MaterialTheme.shapes.small) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { UpdateBody(context, info, state) }
    }
}

/** The update part of Settings: the channel, the installed build, Check now, and the same offer as the banner. */
@Composable
internal fun UpdateSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    val channel = remember(context) { Updater.channel(context) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Updates from the ${channel.title} releases on GitHub", style = MaterialTheme.typography.bodyMedium)
        Text("This build is ${buildInfoLine(context)}. The app compares the build number, so a new alpha counts as an update even when its name is the same.", style = MaterialTheme.typography.bodySmall)
        when (val s = state) {
            is Updater.State.Checking -> Text("Looking…", style = MaterialTheme.typography.bodySmall)
            is Updater.State.UpToDate -> Text("Up to date (checked ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.checkedAt))}).", style = MaterialTheme.typography.bodySmall)
            is Updater.State.Failed -> Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else -> {}
        }
        val info = when (val s = state) { is Updater.State.Available -> s.info; is Updater.State.Downloading -> s.info; is Updater.State.Installing -> s.info; is Updater.State.NeedsPermission -> s.info; is Updater.State.Failed -> s.info; else -> null }
        if (info != null) UpdateBody(context, info, state)
        TextButton(onClick = { scope.launch { Updater.check(context) } }, enabled = state !is Updater.State.Checking && state !is Updater.State.Downloading) { Text("Check now") }
    }
}

@Composable
private fun UpdateBody(context: Context, info: UpdateInfo, state: Updater.State) {
    val scope = rememberCoroutineScope()
    Text("Update available: ${info.versionName} (build ${info.versionCode})", style = MaterialTheme.typography.titleSmall)
    for (line in info.changes.take(8)) Text("• $line", style = MaterialTheme.typography.bodySmall)
    when (state) {
        is Updater.State.Downloading -> {
            if (state.total > 0) LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text("Downloading… ${state.done / 1024 / 1024} MB" + if (state.total > 0) " of ${state.total / 1024 / 1024} MB" else "", style = MaterialTheme.typography.bodySmall)
        }
        is Updater.State.Installing -> Text("Installing: confirm if the system asks.", style = MaterialTheme.typography.bodySmall)
        is Updater.State.NeedsPermission -> {
            Text("Android needs your say-so once: allow this app to install apps, then come back and tap Update again.", style = MaterialTheme.typography.bodySmall)
            Row { TextButton(onClick = { try { context.startActivity(Updater.permissionIntent(context)) } catch (_: Exception) { } }) { Text("Open the setting") } }
        }
        else -> Button(onClick = { scope.launch { Updater.install(context, info) } }) { Text("Update") }
    }
}
