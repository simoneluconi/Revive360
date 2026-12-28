package com.simoneluconi.revive360.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simoneluconi.revive360.BuildConfig
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.link.LinkState
import com.simoneluconi.revive360.settings.Accent
import com.simoneluconi.revive360.settings.AppLanguage
import com.simoneluconi.revive360.settings.AppLanguages
import com.simoneluconi.revive360.settings.SaveFolder
import com.simoneluconi.revive360.settings.SavePlace
import com.simoneluconi.revive360.settings.ThemeMode
import com.simoneluconi.revive360.ui.theme.LocalAppColors

@Composable
fun SettingsScreen() {
    val nav = LocalActions.current
    val app = nav.app
    val colors = LocalAppColors.current
    val theme by app.settings.theme.collectAsStateWithLifecycle()
    val accent by app.settings.accent.collectAsStateWithLifecycle()
    val haptics by app.settings.haptics.collectAsStateWithLifecycle()
    val volumeShutter by app.settings.volumeShutter.collectAsStateWithLifecycle()
    val camera by app.store.camera.collectAsStateWithLifecycle()
    val cameras by app.store.cameras.collectAsStateWithLifecycle()
    val state by app.controller.state.collectAsStateWithLifecycle()
    val info = (state as? LinkState.Connected)?.info
    val saveFolder by app.settings.saveFolder.collectAsStateWithLifecycle()
    var choosingFolder by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var confirmPower by remember { mutableStateOf<Boolean?>(null) }   // true = off, false = reboot
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    ScreenScaffold(title = stringResource(R.string.settings_title)) {
        SectionTitle(stringResource(R.string.settings_camera))
        val others = cameras.filter { it.id != camera?.id }
        if (others.isNotEmpty()) {
            // The other paired cameras: tap one to use it
            Card(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                others.forEachIndexed { i, other ->
                    if (i > 0) Hairline()
                    SettingRow(
                        title = other.label,
                        subtitle = listOfNotNull(other.model, other.ssid).joinToString(" · ").ifEmpty { null },
                        icon = AppIcons.cameraFor(other.model),
                        onClick = { app.controller.select(other.id) },
                    )
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            if (camera == null) {
                SettingRow(
                    title = stringResource(R.string.welcome_action),
                    icon = AppIcons.Wifi,
                    onClick = { nav.navigate(Screen.Pair()) },
                )
            } else {
                Label(stringResource(R.string.camera_in_use, camera!!.label), weight = FontWeight.ExtraBold, size = 17.sp)
                Spacer(Modifier.height(6.dp))
                InfoRow(stringResource(R.string.info_model), info?.model ?: camera?.model ?: "—")
                Hairline()
                InfoRow(stringResource(R.string.info_firmware), info?.firmware ?: camera?.firmware ?: "—", mono = true)
                Hairline()
                InfoRow(stringResource(R.string.info_network), camera?.ssid ?: "G360R-*", mono = true)
                if (info != null) {
                    Hairline()
                    InfoRow(stringResource(R.string.info_adapter), "${info.adapter} (${info.adapterStatus})", mono = true)
                    Hairline()
                    InfoRow(stringResource(R.string.info_server), "${info.serverName} ${info.serverVersion} · v${info.protocol}", mono = true)
                }
                Spacer(Modifier.height(12.dp))
                if (info?.capabilities?.power == true) {
                    Spacer(Modifier.height(12.dp))
                    // The buttons wrap rather than cut their names short; each line shares its width
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(stringResource(R.string.power_reboot), Modifier.weight(1f), icon = AppIcons.Refresh) { confirmPower = false }
                        PillButton(stringResource(R.string.power_off), Modifier.weight(1f), icon = AppIcons.Close) { confirmPower = true }
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(stringResource(R.string.settings_repair), Modifier.weight(1f), icon = AppIcons.Key) { nav.navigate(Screen.Pair(camera!!.id)) }
                    PillButton(stringResource(R.string.settings_forget), Modifier.weight(1f), icon = AppIcons.Trash, style = ButtonStyle.DANGER) {
                        confirmForget = true
                    }
                }
            }
        }
        if (camera != null) {
            Card(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                SettingRow(
                    title = stringResource(R.string.settings_add_camera),
                    icon = AppIcons.Wifi,
                    onClick = { nav.navigate(Screen.Pair()) },
                )
            }
        }

        SectionTitle(stringResource(R.string.settings_look))
        Card {
            Label(stringResource(R.string.settings_theme), size = 14.sp, color = colors.text2)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    Chip(
                        stringResource(
                            when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            }
                        ),
                        selected = mode == theme,
                    ) { app.settings.setTheme(mode) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Label(stringResource(R.string.settings_accent), size = 14.sp, color = colors.text2)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Accent.entries.forEach { option ->
                    val swatch = Color(if (colors.dark) option.night else option.day)
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .then(if (option == accent) Modifier.border(3.dp, colors.text, CircleShape) else Modifier)
                            .pressable(label = option.name) { app.settings.setAccent(option) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            SettingRow(title = stringResource(R.string.settings_haptics), trailing = {
                Toggle(haptics, app.settings::setHaptics)
            })
            SettingRow(
                title = stringResource(R.string.settings_volume_shutter),
                subtitle = stringResource(R.string.settings_volume_shutter_hint),
                trailing = { Toggle(volumeShutter, app.settings::setVolumeShutter) },
            )
        }

        LanguageSection()

        SectionTitle(stringResource(R.string.settings_saving))
        Card(padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
            SettingRow(
                title = stringResource(R.string.save_folder),
                subtitle = folderSummary(saveFolder),
                icon = AppIcons.Folder,
                onClick = { choosingFolder = true },
            )
        }

        SectionTitle(stringResource(R.string.settings_support))
        Card(padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
            SettingRow(title = stringResource(R.string.log_title), icon = AppIcons.List, onClick = { nav.navigate(Screen.Log) })
        }

        if (BuildConfig.DEBUG) DeveloperCard()

        Label(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), Modifier.padding(start = 6.dp, top = 8.dp), size = 13.sp, color = colors.text2)
    }

    if (choosingFolder) {
        SaveFolderDialog(saveFolder, onDismiss = { choosingFolder = false }) { app.settings.setSaveFolder(it) }
    }

    confirmPower?.let { off ->
        ConfirmDialog(
            title = stringResource(if (off) R.string.power_off_title else R.string.power_reboot_title),
            message = stringResource(if (off) R.string.power_off_message else R.string.power_reboot_message),
            confirm = stringResource(if (off) R.string.power_off else R.string.power_reboot),
            cancel = stringResource(R.string.action_cancel),
            danger = off,
            onDismiss = { confirmPower = null },
        ) {
            scope.launch {
                try {
                    app.controller.power(off)
                    nav.message(resources.getString(if (off) R.string.power_off_done else R.string.power_reboot_done), MessageKind.GOOD)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    nav.message(Format.error(resources, e), MessageKind.BAD)
                }
            }
        }
    }

    if (confirmForget) {
        ConfirmDialog(
            title = stringResource(R.string.forget_title),
            message = stringResource(R.string.forget_message),
            confirm = stringResource(R.string.settings_forget),
            cancel = stringResource(R.string.action_cancel),
            danger = true,
            onDismiss = { confirmForget = false },
        ) {
            app.controller.forget()
            nav.home()
        }
    }
}

/** Where photos and videos go, in a line. */
@Composable
private fun folderSummary(folder: SaveFolder): String =
    if (folder.place == SavePlace.DCIM) folder.photos
    else stringResource(R.string.save_folder_separate, folder.photos, folder.videos)

/** Picks where saving goes: the shared folders, and a folder of the app's in them. */
@Composable
private fun SaveFolderDialog(current: SaveFolder, onDismiss: () -> Unit, onSave: (SaveFolder) -> Unit) {
    val colors = LocalAppColors.current
    var place by rememberSaveable { mutableStateOf(current.place) }
    var typed by rememberSaveable { mutableStateOf(current.name) }
    val name = SaveFolder.cleanName(typed)
    AppDialog(
        title = stringResource(R.string.save_folder_title),
        onDismiss = onDismiss,
        buttons = {
            PillButton(stringResource(R.string.action_cancel), onClick = onDismiss)
            PillButton(stringResource(R.string.action_save), style = ButtonStyle.PRIMARY, enabled = name != null) {
                onDismiss()
                onSave(SaveFolder(place, name ?: return@PillButton))
            }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.save_place_separate), selected = place == SavePlace.SEPARATE) { place = SavePlace.SEPARATE }
            Chip(stringResource(R.string.save_place_dcim), selected = place == SavePlace.DCIM) { place = SavePlace.DCIM }
        }
        Label(stringResource(R.string.save_folder_name), size = 14.sp, color = colors.text2)
        TextInput(value = typed, onChange = { typed = it }, placeholder = SaveFolder.DEFAULT_NAME)
        val shown = SaveFolder(place, name ?: SaveFolder.DEFAULT_NAME)
        Label(
            if (name == null) stringResource(R.string.save_folder_invalid)
            else if (place == SavePlace.DCIM) stringResource(R.string.save_folder_where_together, shown.photos, shown.others)
            else stringResource(R.string.save_folder_where, shown.photos, shown.videos, shown.others),
            size = 14.sp, color = if (name == null) colors.bad else colors.text2,
        )
        Label(stringResource(R.string.save_folder_kept), size = 14.sp, color = colors.text2)
    }
}

/** Debug builds: point the app at a camera server on the normal network (the PC simulator). */
@Composable
private fun DeveloperCard() {
    val app = LocalActions.current.app
    val colors = LocalAppColors.current
    val saved by app.settings.devHost.collectAsStateWithLifecycle()
    var host by rememberSaveable { mutableStateOf(saved ?: "") }
    SectionTitle(stringResource(R.string.settings_developer))
    Card {
        Label(stringResource(R.string.dev_host_text), size = 14.sp, color = colors.text2)
        Spacer(Modifier.height(10.dp))
        TextInput(
            value = host,
            onChange = { host = it.trim() },
            placeholder = "192.168.1.10:8360",
            mono = true,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(stringResource(R.string.dev_host_use), style = ButtonStyle.PRIMARY, enabled = host.isNotEmpty()) {
                app.settings.setDevHost(host)
                app.controller.connect()
            }
            if (saved != null) {
                PillButton(stringResource(R.string.dev_host_clear)) {
                    host = ""
                    app.settings.setDevHost(null)
                    app.controller.connect()
                }
            }
        }
    }
}

/** The app's language: the phone's, or one the app is translated into, each named in itself. */
@Composable
private fun LanguageSection() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Changing it recreates the screen, which reads it again
    val current = remember { AppLanguages.current(context) }
    SectionTitle(stringResource(R.string.settings_language))
    Card {
        // All four in sight, the one in use too: they wrap instead of scrolling
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppLanguage.entries.forEach { language ->
                Chip(
                    stringResource(
                        when (language) {
                            AppLanguage.SYSTEM -> R.string.language_system
                            AppLanguage.ENGLISH -> R.string.language_english
                            AppLanguage.FRENCH -> R.string.language_french
                            AppLanguage.ITALIAN -> R.string.language_italian
                        }
                    ),
                    selected = language == current,
                ) {
                    if (language != current && activity != null) AppLanguages.set(activity, language)
                }
            }
        }
    }
}
