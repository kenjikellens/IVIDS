package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Holds the display preferences that may cross the trusted catalog bridge. */
class ProfileScreen(
    private val editor: ProfileSettingsEditor,
    private val navigation: CatalogNavigation,
    private val label: (String, String) -> String,
    private val onOpenLogin: ((Boolean) -> Unit)? = null,
    private val onOpenAccount: (() -> Unit)? = null,
    private val cloudAccountName: (() -> String?)? = null,
    private val onSignOutAccount: (() -> Unit)? = null
) {
    private val languages = editor.input.availableLanguages
    private val account get() = cloudAccountName?.invoke() ?: editor.input.accountName
    private var draft by mutableStateOf(editor.input.preferences)
    private var confirmAdult by mutableStateOf(false)
    private var selectLanguage by mutableStateOf(false)

    /** Opens the existing authentication workflows for the chosen profile. */
    @Composable
    fun Account(open: (HomeDestination) -> Unit) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(account ?: label("account.anonymousMode", "Guest"), style = MaterialTheme.typography.titleLarge)
            if (account == null) {
                Button(onClick = { onOpenLogin?.invoke(false) ?: navigation.leave("login") }) { Text(label("account.signIn", "Sign in")) }
                OutlinedButton(onClick = { onOpenLogin?.invoke(true) ?: navigation.leave("register") }) { Text(label("account.createAccount", "Register")) }
            } else {
                OutlinedButton(onClick = { onOpenAccount?.invoke() ?: navigation.leave("account") }) { Text(label("account.currentProfile", "Account")) }
                Button(onClick = { onSignOutAccount?.invoke() ?: navigation.signOut() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xffb92b23),
                    contentColor = Color.White)) { Text(label("account.signOut", "Sign Out")) }
            }
            Button(onClick = { open(HomeDestination.Playlists) }) { Text(label("playlists.title", "Playlists")) }
            OutlinedButton(onClick = { open(HomeDestination.Settings) }) { Text(label("settings.title", "Settings")) }
        }
    }

    /** Mirrors the web You page's compact account strip and upper-right Settings action. */
    @Composable
    fun YouSummary(open: (HomeDestination) -> Unit) {
        val currentAccount = account
        Box(Modifier.fillMaxWidth().padding(bottom = 16.dp, top = 8.dp)) {
            IconButton(onClick = { open(HomeDestination.Settings) }, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Outlined.Settings, label("nav.settings", "Settings"))
            }
            Column(Modifier.align(Alignment.Center).widthIn(max = 280.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (currentAccount != null) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(currentAccount.take(1).uppercase(), color = Color.Black, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
                Text(currentAccount ?: label("account.anonymousMode", "Guest Mode"), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Button(
                    onClick = {
                        if (currentAccount == null) {
                            onOpenLogin?.invoke(false) ?: navigation.leave("login")
                        } else {
                            onSignOutAccount?.invoke() ?: navigation.signOut()
                        }
                    },
                    modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth().heightIn(min = 44.dp),
                    colors = if (currentAccount == null) ButtonDefaults.buttonColors() else
                        ButtonDefaults.buttonColors(containerColor = Color(0xffb92b23), contentColor = Color.White)) {
                    Text(if (currentAccount == null) label("account.signIn", "Sign In") else label("account.signOut", "Sign Out"))
                }
                if (currentAccount != null) TextButton(onClick = { onOpenAccount?.invoke() ?: navigation.leave("account") }) {
                    Text(label("account.title", "Account"))
                }
                TextButton(onClick = { open(HomeDestination.LiveTv) }) { Text(label("nav.livetv", "Live TV")) }
            }
        }
    }

    /** Edits the active profile and returns only supported fields to the secure preference owner. */
    @Composable
    fun Settings() {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                OutlinedButton(onClick = { selectLanguage = true }, enabled = languages.isNotEmpty()) {
                    Text(label("settings.language", "Language") + " · " + draft.language.uppercase())
                }
            }
            item {
                OutlinedTextField(draft.accent, { draft = draft.copy(accent = it.trim()) }, singleLine = true,
                    label = { Text(label("settings.accentColor", "Accent color")) })
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label("settings.dataSaver", "Data saver"), Modifier.weight(1f))
                    Switch(draft.dataSaver, { draft = draft.copy(dataSaver = it) })
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label("settings.adultContent", "Adult content"), Modifier.weight(1f))
                    Switch(draft.includeAdult, { if (it) confirmAdult = true else draft = draft.copy(includeAdult = false) })
                }
            }
            item {
                Button(enabled = editor.canSave(draft), onClick = { editor.save(draft) }) {
                    Text(label("settings.save", "Save"))
                }
            }
            item {
                OutlinedButton(onClick = { navigation.leave("settings") }) {
                    Text(label("settings.advancedSettings", "Advanced settings"))
                }
            }
        }
        if (selectLanguage) {
            AlertDialog(onDismissRequest = { selectLanguage = false },
                text = {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(languages) { code ->
                            TextButton(onClick = { draft = draft.copy(language = code); selectLanguage = false }) {
                                Text(code.uppercase())
                            }
                        }
                    }
                }, confirmButton = {
                    TextButton(onClick = { selectLanguage = false }) { Text(label("settings.cancel", "Cancel")) }
                })
        }
        if (confirmAdult) {
            AlertDialog(onDismissRequest = { confirmAdult = false },
                text = { Text(label("settings.adultContentWarning", "Adult content")) },
                confirmButton = {
                    TextButton(onClick = { draft = draft.copy(includeAdult = true); confirmAdult = false }) {
                        Text(label("settings.adultContentOn", "On"))
                    }
                }, dismissButton = {
                    TextButton(onClick = { confirmAdult = false }) { Text(label("settings.cancel", "Cancel")) }
                })
        }
    }
}
