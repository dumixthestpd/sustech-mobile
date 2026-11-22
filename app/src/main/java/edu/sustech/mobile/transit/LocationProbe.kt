package edu.sustech.mobile.transit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Where the phone is, from the platform's own location service.
 *
 * Deliberately not Play Services' fused provider: the app ships to a campus
 * whose phones may have no Google stack at all, and "nearest stop" only needs
 * a coarse fix — a few hundred metres of error changes nothing when the
 * question is which building's stop to walk to.
 *
 * Everything here degrades to null, and every caller has to handle that: with
 * no permission the screen still lists stops, it just cannot rank them.
 */
object LocationProbe {

    val permissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    fun granted(context: Context): Boolean = permissions.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun enabled(context: Context): Boolean = context.getSystemService(LocationManager::class.java)?.let {
        LocationManagerCompat.isLocationEnabled(it)
    } ?: false

    /**
     * Only a recent fix can describe the rider's current nearest stop.
     * Ignore old locations instead of silently pinning a previously visited stop.
     */
    fun lastKnown(context: Context): Location? {
        if (!granted(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        return runCatching {
            manager.getProviders(true)
                .mapNotNull { provider ->
                    runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                }
                .filter { fresh(it) }
                .maxByOrNull { it.elapsedRealtimeNanos }
        }.getOrNull()
    }

    fun fresh(location: Location): Boolean {
        val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        return age in 0..60_000_000_000L && location.latitude.isFinite() && location.longitude.isFinite()
    }

    /** Bounded platform location request; no Google services required. */
    suspend fun current(context: Context): Location? {
        if (!granted(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = runCatching { manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER } }.getOrDefault(emptyList())
        if (providers.isEmpty()) return null
        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine { continuation ->
                val signals = providers.map { CancellationSignal() }
                var remaining = providers.size
                fun received(location: Location?) {
                    if (!continuation.isActive) return
                    remaining--
                    if (location != null && fresh(location)) {
                        continuation.resume(location)
                        signals.forEach { it.cancel() }
                    } else if (remaining == 0) continuation.resume(null)
                }
                continuation.invokeOnCancellation { signals.forEach { it.cancel() } }
                providers.forEachIndexed { index, provider ->
                    if (!continuation.isActive) return@forEachIndexed
                    try {
                        LocationManagerCompat.getCurrentLocation(manager, provider, signals[index], ContextCompat.getMainExecutor(context)) { received(it) }
                    } catch (_: Exception) {
                        ContextCompat.getMainExecutor(context).execute { received(null) }
                    }
                }
            }
        }
    }
}
