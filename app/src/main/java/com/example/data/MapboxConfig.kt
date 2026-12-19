package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.BuildConfig

/**
 * Lee de forma segura el token público de Mapbox desde BuildConfig (inyectado desde .env / Secrets).
 * Nunca se hardcodea en el código fuente.
 */
object MapboxConfig {
    private const val PLACEHOLDER_VALUE = "MY_MAPBOX_PUBLIC_TOKEN"

    fun getAccessToken(): String {
        return BuildConfig.MAPBOX_ACCESS_TOKEN.trim()
    }

    fun hasValidToken(): Boolean {
        val token = getAccessToken()
        return token.isNotBlank() &&
            token != PLACEHOLDER_VALUE &&
            token.startsWith("pk.")
    }

    fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
