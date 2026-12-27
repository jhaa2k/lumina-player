package com.lumina.player

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val AppLockKey = "pro_app_lock_device_credential"

internal data class ProAppLockControls(
    val enabled: Boolean,
    val requestEnable: () -> Unit,
    val requestDisable: () -> Unit,
    val lockNow: () -> Unit,
)

private enum class AppLockChallenge { Unlock, Enable, Disable }

private tailrec fun lockActivity(context: Context): ComponentActivity? = when (context) {
    is ComponentActivity -> context
    is ContextWrapper -> if (context.baseContext === context) null else lockActivity(context.baseContext)
    else -> null
}

/**
 * Mount once above navigation and every incoming-video route. Never save the auth state.
 * Keep PiP and background audio off while this gate is enabled. onLocked is called for
 * initial launch as well as a background/manual lock and must not navigate past the gate.
 *
 * This is a local UI privacy gate, not file encryption. The Android system owns the
 * credential challenge, failure limits, and lockout policy.
 */
@Composable
internal fun ProAppLockGate(
    onLocked: () -> Unit = {},
    content: @Composable (ProAppLockControls) -> Unit,
) {
    val context = LocalContext.current
    val activity = lockActivity(context)
    val prefs = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences("lumina", Context.MODE_PRIVATE)
    }
    val keyguard = remember(context.applicationContext) {
        context.applicationContext.getSystemService(KeyguardManager::class.java)
    }
    val scope = rememberCoroutineScope()
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(AppLockKey, false)) }
    var locked by remember(prefs) { mutableStateOf(enabled) }
    var pending by remember { mutableStateOf<AppLockChallenge?>(null) }
    var confirmingEnable by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val latestOnLocked by rememberUpdatedState(onLocked)
    val window = activity?.window

    // Cover recents whenever the lock is opted in, not after a snapshot may already exist.
    // Do not clear FLAG_SECURE if another screen originally set it.
    val securing = enabled || saving
    DisposableEffect(window, securing) {
        val wasSecure = window?.let { it.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 } == true
        val ownsFlag = securing && window != null && !wasSecure
        if (ownsFlag) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (ownsFlag) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    DisposableEffect(activity, prefs) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && enabled) {
                locked = true
                confirmingEnable = false
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(enabled, locked) {
        if (enabled && locked) latestOnLocked()
    }

    val challengeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val purpose = pending
        pending = null
        if (purpose != null && result.resultCode == Activity.RESULT_OK) {
            if (keyguard?.isDeviceSecure != true) {
                error = "Device verification is unavailable. Set a screen lock and try again."
            } else if (purpose == AppLockChallenge.Unlock) {
                locked = false
                error = null
            } else {
                saving = true
                scope.launch {
                    val requested = purpose == AppLockChallenge.Enable
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { prefs.edit().putBoolean(AppLockKey, requested).commit() }.getOrDefault(false)
                    }
                    if (saved) {
                        enabled = requested
                        locked = requested && activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true
                        error = null
                    } else {
                        locked = enabled
                        error = "Could not save the app lock setting. Nothing changed."
                    }
                    saving = false
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun challenge(purpose: AppLockChallenge) {
        if (pending != null || saving) return
        error = null
        val intent = if (keyguard?.isDeviceSecure == true) runCatching {
            keyguard.createConfirmDeviceCredentialIntent(
                "Lumina app lock",
                when (purpose) {
                    AppLockChallenge.Unlock -> "Verify your device screen lock to open Lumina."
                    AppLockChallenge.Enable -> "Verify your device screen lock to enable app lock."
                    AppLockChallenge.Disable -> "Verify your device screen lock to turn off app lock."
                },
            )
        }.getOrNull() else null
        if (intent == null) {
            error = "Set a device PIN, pattern or password in Android settings, then try again."
            return
        }
        pending = purpose
        try {
            challengeLauncher.launch(intent)
        } catch (_: Exception) {
            pending = null
            error = "Android could not open device verification. Try again from Settings."
        }
    }

    val colors = MaterialTheme.colorScheme
    if (saving || (enabled && locked)) {
        LuminaSystemBars(window, colors.background)
        Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 380.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(shape = RoundedCornerShape(24.dp), color = colors.primaryContainer) {
                        Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) { LuminaMark(Mark.Lock, colors.onPrimaryContainer, Modifier.size(36.dp)) }
                    }
                    Text(if (saving) "Saving app lock…" else "Lumina is locked", color = colors.onBackground, style = MaterialTheme.typography.headlineMedium)
                    if (saving) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        Text("Use your device screen lock to continue.", color = colors.onSurfaceVariant)
                        error?.let { Text(it, color = colors.error) }
                        Button(
                            onClick = { challenge(AppLockChallenge.Unlock) },
                            enabled = pending == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text("Unlock Lumina") }
                        if (keyguard?.isDeviceSecure != true) {
                            TextButton(onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                                    .onFailure { error = "Open Android Settings and choose Security to set a screen lock." }
                            }) { Text("Open Android security settings") }
                        }
                    }
                }
            }
        }
    } else {
        content(ProAppLockControls(
            enabled = enabled,
            requestEnable = { if (!enabled && !saving) { error = null; confirmingEnable = true } },
            requestDisable = { if (enabled && !saving) challenge(AppLockChallenge.Disable) },
            lockNow = { if (enabled && !saving) locked = true },
        ))
    }

    if (confirmingEnable && !enabled && !saving) AlertDialog(
        onDismissRequest = { confirmingEnable = false },
        title = { Text("Turn on app lock?") },
        text = { Text("Lumina will ask for your device PIN, pattern or password after it goes to the background. App previews and screen capture are blocked while app lock is on. This does not encrypt or move your videos.") },
        confirmButton = { Button(onClick = { confirmingEnable = false; challenge(AppLockChallenge.Enable) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { confirmingEnable = false }) { Text("Cancel") } },
    )
    if (!saving && !(enabled && locked) && error != null && !confirmingEnable) AlertDialog(
        onDismissRequest = { error = null },
        title = { Text("App lock") },
        text = { Text(error.orEmpty()) },
        confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
    )
}
