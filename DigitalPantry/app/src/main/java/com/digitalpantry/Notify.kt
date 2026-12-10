package com.digitalpantry

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDateTime

/** Checks the pantry once a day (around 9am) and warns about food that goes off tomorrow or today. */
class ExpiryWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val s = Store(applicationContext)
        if (!s.notify) return Result.success()
        val t = today()
        val soon = s.items.filter { it.exp - t in 0..1 }.sortedBy { it.exp }
        if (soon.isNotEmpty()) Notify.show(applicationContext, soon)
        return Result.success()
    }
}

object Notify {
    private const val CHANNEL = "expiry"

    fun schedule(ctx: Context) {
        val now = LocalDateTime.now()
        var next = now.withHour(9).withMinute(0).withSecond(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val req = PeriodicWorkRequestBuilder<ExpiryWorker>(Duration.ofDays(1))
            .setInitialDelay(Duration.between(now, next))
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("expiry", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork("expiry")

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(ctx: Context, items: List<Item>) {
        if (!allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Use-by reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val t = today()
        val first = items.first()
        val title = if (items.size == 1) "${first.emoji} ${first.name} goes off ${if (first.exp == t) "today" else "tomorrow"}"
            else "${items.size} things go off soon"
        val text = if (items.size == 1) "Open Digital Pantry for a recipe that uses it up."
            else items.joinToString(", ") { it.name } + " — tap for recipes that use them."
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(1, n) } catch (e: SecurityException) {}
    }
}
