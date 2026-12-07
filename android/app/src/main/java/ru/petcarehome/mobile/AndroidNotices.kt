package ru.petcarehome.mobile

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.CookieManager
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal object AndroidNotices {
    const val ORIGIN = "https://petcarehome.ru"
    const val INBOX_EXTRA = "petcare_open_inbox"
    private const val CHANNEL = "petcare_reminders"
    private const val BACKOFF_MS = 30_000L

    private val executor = Executors.newSingleThreadExecutor()
    private var registering = false
    private var lastAttempt = 0L
    private var lastCookieDigest: String? = null

    fun register(context: Context) {
        manager(context).createNotificationChannel(NotificationChannel(
            CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT
        ))
        context.getSystemService(android.app.job.JobScheduler::class.java).cancel(17027)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun bindings(context: Context) = context.getSharedPreferences("fcm_binding", Context.MODE_PRIVATE)

    private fun activeSession(): Pair<String, String>? {
        val cookie = CookieManager.getInstance().getCookie(ORIGIN) ?: return null
        val jwt = cookie.split(';').map(String::trim)
            .firstOrNull { it.startsWith("__Host-petcare_session=") } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(jwt.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return cookie to digest
    }

    private fun hasPermission(context: Context) = manager(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    @Synchronized
    fun refreshRegistration(context: Context, renewedToken: String? = null) {
        val application = context.applicationContext
        val session = activeSession()
        if (session == null) {
            if (lastCookieDigest != null || bindings(application).contains("binding")) {
                bindings(application).edit().clear().apply()
                manager(application).cancelAll()
            }
            lastCookieDigest = null
            return
        }
        if (!hasPermission(application) || registering) return
        val previous = bindings(application).getString("cookie", null)
        if (renewedToken == null && previous == session.second) return
        if (renewedToken == null && lastCookieDigest == session.second &&
            android.os.SystemClock.elapsedRealtime() - lastAttempt < BACKOFF_MS) return
        if (previous != session.second) {
            bindings(application).edit().clear().apply()
            manager(application).cancelAll()
        }
        registering = true
        lastAttempt = android.os.SystemClock.elapsedRealtime()
        lastCookieDigest = session.second
        if (renewedToken != null) {
            upload(application, session, renewedToken)
        } else {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) upload(application, session, task.result)
                else registrationFinished()
            }
        }
    }

    @Synchronized
    private fun registrationFinished() {
        registering = false
    }

    private fun upload(context: Context, session: Pair<String, String>, token: String) {
        executor.execute {
            try {
                if (activeSession()?.second != session.second) return@execute
                val conn = URL(ORIGIN + "/api/v1/android/push").openConnection() as HttpsURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 10_000
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.setRequestProperty("Cookie", session.first)
                    conn.setRequestProperty("X-PetCare-Browser", "1")
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(JSONObject().put("token", token).toString().toByteArray()) }
                    if (conn.responseCode != 200) return@execute
                    val response = conn.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                    if (activeSession()?.second == session.second) {
                        bindings(context).edit().putString("binding", response.getString("binding"))
                            .putString("cookie", session.second).apply()
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                // Retry on the next foreground registration check.
            } finally {
                registrationFinished()
            }
        }
    }

    fun show(context: Context, data: Map<String, String>) {
        if (!hasPermission(context)) return
        val session = activeSession() ?: return
        val prefs = bindings(context)
        val binding = data["binding"] ?: return
        if (prefs.getString("cookie", null) != session.second || prefs.getString("binding", null) != binding) return
        val tag = data["tag"] ?: return
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(INBOX_EXTRA, true)
        val pending = PendingIntent.getActivity(context, 17027, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = data["body"].orEmpty()
        manager(context).notify(tag, 0, Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(data["title"] ?: "PetCare")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending).setAutoCancel(true).build())
    }
}

class NoticeMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = AndroidNotices.refreshRegistration(this, token)
    override fun onMessageReceived(message: RemoteMessage) = AndroidNotices.show(this, message.data)
}
