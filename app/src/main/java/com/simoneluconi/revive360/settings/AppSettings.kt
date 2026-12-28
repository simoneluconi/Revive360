package com.simoneluconi.revive360.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * How the live view shows the camera: joined into a sphere and seen through one of three lenses
 * (see [com.simoneluconi.revive360.stitch.Projection]), or both lenses as they come.
 */
enum class LiveLook { NATURAL, CLASSIC, PANORAMA, PLANET, LENSES }

/** Accent colors the user can pick; values are (day, night). */
enum class Accent(val day: Long, val night: Long) {
    BLUE(0xFF0B63CE, 0xFF5EA8FF),
    TEAL(0xFF00796B, 0xFF4DD0C1),
    GREEN(0xFF2E7D32, 0xFF7BD389),
    AMBER(0xFFB26A00, 0xFFFFB74D),
    RED(0xFFC62828, 0xFFFF7A7A),
    PURPLE(0xFF6A3FC8, 0xFFB79CFF),
    GRAPHITE(0xFF37474F, 0xFFB0BEC5),
}

/** The user's preferences, persisted, as StateFlows the UI follows. The paired camera lives in CameraStore. */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(enumOr(prefs.getString(THEME, null), ThemeMode.SYSTEM))
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _accent = MutableStateFlow(enumOr(prefs.getString(ACCENT, null), Accent.BLUE))
    val accent: StateFlow<Accent> = _accent.asStateFlow()

    private val _haptics = MutableStateFlow(prefs.getBoolean(HAPTICS, true))
    val haptics: StateFlow<Boolean> = _haptics.asStateFlow()

    private val _volumeShutter = MutableStateFlow(prefs.getBoolean(VOLUME_SHUTTER, false))
    /** The phone's volume keys shoot from the camera page (the phone as a remote); off by default. */
    val volumeShutter: StateFlow<Boolean> = _volumeShutter.asStateFlow()

    private val _liveLook = MutableStateFlow(
        LiveLook.entries.firstOrNull { it.name == prefs.getString(LIVE_LOOK, null) } ?: LiveLook.NATURAL,
    )
    /** How the live view shows the camera; natural by default. */
    val liveLook: StateFlow<LiveLook> = _liveLook.asStateFlow()

    private val _liveUpsideDown = MutableStateFlow(prefs.getBoolean(LIVE_UPSIDE_DOWN, false))
    /** The camera stands upside down (hung from a ceiling, a pole held below): the live view turns it back. */
    val liveUpsideDown: StateFlow<Boolean> = _liveUpsideDown.asStateFlow()

    private val _saveFolder = MutableStateFlow(
        SaveFolder(
            enumOr(prefs.getString(SAVE_PLACE, null), SavePlace.SEPARATE),
            prefs.getString(SAVE_NAME, null)?.let(SaveFolder::cleanName) ?: SaveFolder.DEFAULT_NAME,
        )
    )
    /** Where downloads and what is made on the phone are saved. */
    val saveFolder: StateFlow<SaveFolder> = _saveFolder.asStateFlow()

    private val _devHost = MutableStateFlow(prefs.getString(DEV_HOST, null))
    /**
     * Debug builds only: "host:port" of a camera server reached over the phone's normal network
     * (the controller's simulator on a PC) instead of the camera's Wi-Fi. Null = the real camera.
     */
    val devHost: StateFlow<String?> = _devHost.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        prefs.edit { putString(THEME, mode.name) }
    }

    fun setAccent(accent: Accent) {
        _accent.value = accent
        prefs.edit { putString(ACCENT, accent.name) }
    }

    fun setHaptics(on: Boolean) {
        _haptics.value = on
        prefs.edit { putBoolean(HAPTICS, on) }
    }

    fun setVolumeShutter(on: Boolean) {
        _volumeShutter.value = on
        prefs.edit { putBoolean(VOLUME_SHUTTER, on) }
    }

    fun setLiveLook(look: LiveLook) {
        _liveLook.value = look
        prefs.edit { putString(LIVE_LOOK, look.name) }
    }

    fun setLiveUpsideDown(on: Boolean) {
        _liveUpsideDown.value = on
        prefs.edit { putBoolean(LIVE_UPSIDE_DOWN, on) }
    }

    fun setSaveFolder(folder: SaveFolder) {
        _saveFolder.value = folder
        prefs.edit { putString(SAVE_PLACE, folder.place.name).putString(SAVE_NAME, folder.name) }
    }

    fun setDevHost(host: String?) {
        val value = host?.trim()?.takeIf { it.isNotEmpty() }
        _devHost.value = value
        prefs.edit { putString(DEV_HOST, value) }
    }

    private companion object {
        const val THEME = "theme"
        const val ACCENT = "accent"
        const val HAPTICS = "haptics"
        const val VOLUME_SHUTTER = "volume_shutter"
        const val LIVE_LOOK = "live_look"
        const val LIVE_UPSIDE_DOWN = "live_upside_down"
        const val DEV_HOST = "dev_host"
        const val SAVE_PLACE = "save_place"
        const val SAVE_NAME = "save_name"

        inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
