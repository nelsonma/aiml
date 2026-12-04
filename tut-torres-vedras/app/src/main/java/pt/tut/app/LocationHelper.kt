package pt.tut.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat

/** Localização através do LocationManager do Android (não depende dos Google Play Services). */
object LocationHelper {
    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Atualizações contínuas: [intervalMs] = 1000 para tempo real, ou a cada X segundos.
     * Devolve o listener para depois parar com [stopUpdates].
     */
    @SuppressLint("MissingPermission")
    fun startUpdates(ctx: Context, intervalMs: Long, onResult: (Location) -> Unit): LocationListener? {
        if (!hasPermission(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) = onResult(location)
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        val providers = lm.getProviders(true)
        if (LocationManager.GPS_PROVIDER in providers)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, listener, Looper.getMainLooper())
        if (LocationManager.NETWORK_PROVIDER in providers)
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, maxOf(intervalMs, 5_000L), 0f, listener, Looper.getMainLooper())
        return listener
    }

    fun stopUpdates(ctx: Context, listener: LocationListener?) {
        if (listener == null) return
        runCatching { ctx.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
    }

    /** Devolve logo a última posição conhecida (se houver) e depois uma posição atualizada. */
    @SuppressLint("MissingPermission")
    fun requestCurrent(ctx: Context, onResult: (Location) -> Unit) {
        if (!hasPermission(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        val providers = lm.getProviders(true)
        providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let(onResult)

        val provider = when {
            Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in providers -> LocationManager.FUSED_PROVIDER
            LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
            LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
            else -> return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            lm.getCurrentLocation(provider, null, ctx.mainExecutor) { loc -> if (loc != null) onResult(loc) }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) = onResult(location)
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        }
    }
}
