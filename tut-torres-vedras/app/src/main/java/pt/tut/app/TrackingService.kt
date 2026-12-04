package pt.tut.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pt.tut.core.*
import java.time.LocalDateTime

/**
 * Seguimento GPS durante uma missão (serviço em primeiro plano, com notificação visível):
 * mostra a distância à paragem e o tempo que falta e deteta sozinho o check-in na paragem, a entrada no autocarro
 * e a saída no destino ([RideDetector]).
 */
class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutex = Mutex()
    private var listener: LocationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !LocationHelper.hasPermission(this)) { stopSelf(); return START_NOT_STICKY }
        ensureChannel(this)
        val n = notification("A seguir a viagem…", "À espera do GPS")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIF_ID, n)
        val interval = intent?.getLongExtra(EXTRA_INTERVAL_MS, 5_000L) ?: 5_000L
        LocationHelper.stopUpdates(this, listener)
        listener = LocationHelper.startUpdates(this, interval) { loc ->
            LocationBus.offer(loc)
            scope.launch { mutex.withLock { onLocation(loc) } }
        }
        LocationBus.trackingActive.value = true
        return START_NOT_STICKY
    }

    private suspend fun onLocation(loc: Location) {
        val store = UserStore.get(this)
        val m = store.game.value.active ?: run { stopSelf(); return }
        val data = runCatching { TransitRepository.get(this) }.getOrNull()?.withStopPositions(store.data.value.stopPositions) ?: return
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val nowMin = now.hour * 60 + now.minute
        if (Game.isExpired(m, today, nowMin)) { stopSelf(); return }

        val board = data.stops[m.boardingStopId]
        val dest = data.stops[m.alightingStopId]
        // entrada e saída do autocarro detetadas automaticamente (zona da paragem + velocidade)
        val fix = Fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else null,
            if (loc.hasSpeed()) loc.speed else null, loc.time / 1000, nowMin)
        val u = RideDetector.update(store.game.value, data, fix, today, store.profile.value.isBirthday(today))
        if (u.state != store.game.value) store.setGame(u.state)
        when (val e = u.event) {
            is RideEvent.AtStop -> { event("Na paragem ✅", e.message) }
            is RideEvent.Boarded -> { event("🚌 Entrou no autocarro", e.message + " Abra a app e diga como vai o autocarro (+${Game.XP_OCCUPANCY} XP).") }
            is RideEvent.Arrived -> {
                LocationBus.outcome.value = e.outcome
                event("MISSÃO CUMPRIDA 🏁", "+${e.outcome.xpGained} XP · ${m.destName}")
                SyncWorker.enqueue(this)
                stopSelf(); return
            }
            null -> {}
        }
        val cur = u.state.active ?: run { stopSelf(); return }
        if (cur.boardedAt == null && cur.checkedIn && nowMin >= cur.departure + 15) {
            update("⚠️ O autocarro das ${formatTime(cur.departure)} não passou?", "Se ainda está na paragem, registe na app (+${Game.XP_NO_SHOW} XP)")
            return
        }
        // Atualizar a notificação com a distância e o tempo
        val m2 = cur
        val target = if (m2.boardedAt == null) board else dest
        val dist = target?.let { Geo.distanceMeters(loc.latitude, loc.longitude, it.lat, it.lon).toInt() }
        val title = when {
            m2.boardedAt != null -> "▶ ${m.destName}: no autocarro"
            m2.checkedIn -> "▶ ${m.destName}: na paragem, à espera do autocarro"
            else -> "▶ ${m.destName}: vá para ${board?.name}"
        }
        val text = buildString {
            if (dist != null) append(if (dist >= 1000) "%.1f km".format(dist / 1000.0) else "$dist m").append(" de ${target.name}")
            if (target == board) append(" · autocarro às ${formatTime(m.departure)} (faltam ${m.departure - nowMin} min)")
            else append(" · chegada prevista ${formatTime(m.arrival)}")
        }
        update(title, text)
    }

    private fun update(title: String, text: String) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, notification(title, text)) }
    }

    private fun event(title: String, text: String) {
        val n = NotificationCompat.Builder(this, Notifier.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bus).setContentTitle(title).setContentText(text)
            .setContentIntent(openApp()).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(this).notify(EVENT_ID, n) }
    }

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notification(title: String, text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .addAction(0, "Parar seguimento", PendingIntent.getService(
                this, 1, Intent(this, TrackingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
            .build()

    override fun onDestroy() {
        LocationHelper.stopUpdates(this, listener)
        LocationBus.trackingActive.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "tracking"
        private const val NOTIF_ID = 7
        private const val EVENT_ID = 8
        private const val ACTION_STOP = "pt.tut.app.STOP_TRACKING"
        private const val EXTRA_INTERVAL_MS = "interval_ms"

        fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, "Seguimento da viagem", NotificationManager.IMPORTANCE_LOW))
            }
        }

        fun start(ctx: Context, intervalSec: Int) {
            if (!LocationHelper.hasPermission(ctx)) return
            val i = Intent(ctx, TrackingService::class.java).putExtra(EXTRA_INTERVAL_MS, intervalMs(intervalSec))
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, TrackingService::class.java)) }

        fun intervalMs(sec: Int) = if (sec <= 1) 1_000L else sec * 1_000L

        /** Numa missão o GPS tem de ser frequente para perceber quando entra/sai do autocarro (máx. 10 s). */
        fun missionIntervalSec(sec: Int) = if (sec in 1..10) sec else 5
    }
}
