package com.kkgosu.reasoned.api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import com.kkgosu.reasoned.MainActivity
import com.kkgosu.reasoned.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Keep only the local listener runnable while the browser covers the activity. */
class SignInService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val ready = intent?.getParcelableExtra<ResultReceiver>(READY)
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.chatgpt_channel), NotificationManager.IMPORTANCE_LOW)
            )
            val back = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle(getString(R.string.chatgpt_channel))
                .setContentText(getString(R.string.chatgpt_notification))
                .setContentIntent(back)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .apply {
                    if (Build.VERSION.SDK_INT >= 31) {
                        setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                    }
                }.build()
            startForeground(42, notification)
            ready?.send(1, null) ?: stopSelf(startId)
        } catch (_: RuntimeException) {
            ready?.send(0, null)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) = stopSelf(startId)
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf(startId)

    internal companion object {
        private const val CHANNEL = "local_sign_in"
        private const val READY = "ready"

        /** The service receives no OAuth data. Await promotion before switching to the browser. */
        suspend fun <T> whileListening(context: Context, block: suspend () -> T): T {
            val started = CompletableDeferred<Boolean>()
            val ready = object : ResultReceiver(null) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    started.complete(resultCode == 1)
                }
            }
            val service = Intent(context, SignInService::class.java)
            try {
                val component = try {
                    context.startForegroundService(service.putExtra(READY, ready))
                } catch (_: RuntimeException) {
                    null
                }
                if (component == null) throw ProviderFailure("chatgpt_listener_unavailable")
                // Finish the startForeground handshake even when the user immediately cancels.
                val promoted = withContext(NonCancellable) { withTimeoutOrNull(5_000) { started.await() } }
                if (promoted != true) throw ProviderFailure("chatgpt_listener_unavailable")
                currentCoroutineContext().ensureActive()
                return block()
            } finally {
                context.stopService(service)
            }
        }
    }
}
