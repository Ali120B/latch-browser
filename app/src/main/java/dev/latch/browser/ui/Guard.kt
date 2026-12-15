package dev.latch.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.latch.browser.MainActivity
import dev.latch.browser.browser.Browser
import dev.latch.browser.data.Prefs

/** Covers the whole app while the app lock is engaged. */
@Composable
fun LockScreen(onUnlock: () -> Unit, onLeave: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    BackHandler(onBack = onLeave)
    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(onClick = onUnlock, shape = CircleShape, color = cs.primaryContainer, modifier = Modifier.size(112.dp)) {
                Box(contentAlignment = Alignment.Center) { MIcon(Sym.Fingerprint, "Unlock", Modifier.size(60.dp), tint = cs.onPrimaryContainer) }
            }
            Spacer(Modifier.height(28.dp))
            Text("Latch is locked", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(
                "Use your fingerprint, face or screen lock to open your tabs.",
                style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Button(onClick = onUnlock) { Text("Unlock") }
        }
    }
}

/**
 * Covers the browser while the active profile is locked (#4). Device-lock profiles unlock with the
 * phone's fingerprint/face/screen lock; PIN profiles ask for the profile PIN (with a device-unlock
 * escape hatch for a forgotten PIN). Other profiles can be picked from here: unlocked ones open
 * straight away, locked ones swap this screen to their own lock.
 */
@Composable
fun ProfileLockScreen(activity: MainActivity, onLeave: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val profileId = Prefs.activeProfileId
    val name = Prefs.profileName(profileId)
    val method = Prefs.profileLockMethod(profileId)
    val customColor = Prefs.profileColor(profileId)
    var pin by remember(profileId) { mutableStateOf("") }
    var pinError by remember(profileId) { mutableStateOf<String?>(null) }

    fun systemUnlock() {
        if (!activity.canAuthenticate()) {
            // The phone's screen lock was removed after the profile lock was set up: pause, don't strand.
            Prefs.unlockProfile(profileId)
            activity.snack("Profile lock is paused: your phone has no screen lock")
            return
        }
        activity.authenticate("Unlock $name") { ok -> if (ok) Prefs.unlockProfile(profileId) }
    }
    fun pinUnlock() {
        if (Prefs.checkProfilePin(profileId, pin)) Prefs.unlockProfile(profileId)
        else pinError = "Wrong PIN"
    }

    BackHandler(onBack = onLeave)
    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                onClick = { if (method == 0) systemUnlock() },
                shape = CircleShape,
                color = customColor?.let { Color(it.toInt()) } ?: cs.primaryContainer,
                modifier = Modifier.size(112.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MIcon(
                        if (method == 1) Sym.Lock else Sym.Fingerprint, "Locked profile", Modifier.size(60.dp),
                        tint = customColor?.let { Color.White } ?: cs.onPrimaryContainer,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("$name is locked", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
            Spacer(Modifier.height(8.dp))
            if (method == 1) {
                Text(
                    "Enter your profile PIN to open this profile.",
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it; pinError = null },
                    label = { Text("Profile PIN") },
                    singleLine = true,
                    isError = pinError != null,
                    supportingText = { pinError?.let { Text(it, color = cs.error) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { pinUnlock() }),
                    modifier = Modifier.fillMaxWidth(0.85f),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { pinUnlock() }, enabled = pin.isNotEmpty()) { Text("Unlock") }
                if (activity.canAuthenticate()) {
                    TextButton(onClick = {
                        activity.authenticate("Remove profile PIN") { ok ->
                            if (ok) Prefs.clearProfileLock(profileId)
                        }
                    }) { Text("Forgot your PIN? Remove the lock with your device unlock") }
                }
            } else {
                Text(
                    "Use your fingerprint, face or screen lock to open this profile.",
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(28.dp))
                Button(onClick = { systemUnlock() }) { Text("Unlock $name") }
            }

            val others = (listOf("default") + Prefs.profiles.map { it.id }).filter { it != profileId }
            if (others.isNotEmpty()) {
                Spacer(Modifier.height(36.dp))
                Text("Use another profile", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                others.forEach { otherId ->
                    val otherName = Prefs.profileName(otherId)
                    Surface(
                        onClick = { Browser.switchProfile(otherId) },
                        shape = CircleShape,
                        color = cs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        androidx.compose.foundation.layout.Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val otherColor = Prefs.profileColor(otherId)
                            Surface(shape = CircleShape, color = otherColor?.let { Color(it.toInt()) } ?: cs.primaryContainer, modifier = Modifier.size(38.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        otherName.firstOrNull()?.uppercase() ?: "?",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = otherColor?.let { Color.White } ?: cs.onPrimaryContainer,
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(otherName, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
                            if (Prefs.isProfileLocked(otherId)) {
                                MIcon(Sym.Lock, "Locked profile", Modifier.size(20.dp), tint = cs.primary)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onLeave) { Text("Leave Latch") }
        }
    }
}

/** Shown for the moment fire mode spends erasing the last session. */
@Composable
fun BurnScreen() {
    val cs = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "burn")
    val flicker by t.animateFloat(0.88f, 1.08f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "flicker")
    BackHandler {}
    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(
                Modifier.size(112.dp).graphicsLayer { scaleX = flicker; scaleY = flicker }.clip(CircleShape).background(cs.tertiaryContainer),
                contentAlignment = Alignment.Center,
            ) { MIcon("*" + Sym.Fire, null, Modifier.size(60.dp), tint = cs.onTertiaryContainer) }
            Spacer(Modifier.height(28.dp))
            Text("Starting fresh", style = MaterialTheme.typography.headlineMedium, color = cs.onSurface)
            Spacer(Modifier.height(8.dp))
            Text("Erasing your last session", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        }
    }
}
