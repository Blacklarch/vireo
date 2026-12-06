// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    private val workspace get() = vireo.workspace

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTransparentSystemBars(dark = true)
        workspace.start()
        val folds = WindowInfoTracker.getOrCreate(this).windowLayoutInfo(this).map { layout ->
            layout.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating }
        }
        // Lowest-priority back action: leave sessions running instead of ending them.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (workspace.keepAlive.value && workspace.sessionCount.value > 0) moveTaskToBack(true)
                else exit()
            }
        })
        setContent {
            val fold by folds.collectAsState(initial = null)
            var onboarding by remember { mutableStateOf(needsOnboarding(this@MainActivity)) }
            VireoTheme(workspace) {
                WorkspaceScreen(workspace, fold, onExit = ::exit)
                if (onboarding) Onboarding(workspace) { onboarding = false }
            }
            val count by workspace.sessionCount.collectAsState()
            val keepAlive by workspace.keepAlive.collectAsState()
            LaunchedEffect(count, keepAlive) { TerminalService.sync(this@MainActivity) }
            LaunchedEffect(Unit) { workspace.exits.collect { finishAndRemoveTask() } }
        }
    }

    override fun onStart() {
        super.onStart()
        workspace.windowStarted()
        TerminalService.sync(this)
    }

    override fun onStop() {
        // Shells may have changed folders since the last tab change.
        workspace.persistSession()
        workspace.windowStopped()
        super.onStop()
    }

    override fun onDestroy() {
        // Without background sessions, closing the last window ends its shells as before.
        if (isFinishing && !isChangingConfigurations && !workspace.keepAlive.value) workspace.exitAll()
        super.onDestroy()
    }

    /** Ends every session and closes Vireo. */
    internal fun exit() {
        workspace.exitAll()
        finishAndRemoveTask()
    }
}

@Composable
private fun VireoTheme(workspace: TerminalWorkspace, content: @Composable () -> Unit) {
    val appearance = workspace.appearance
    val mode by appearance.mode.collectAsState()
    val dynamic by appearance.dynamic.collectAsState()
    val scheme by appearance.scheme.collectAsState()
    val typeface by appearance.typeface.collectAsState()
    val context = LocalContext.current
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark, ThemeMode.Oled, ThemeMode.Amoled -> true
    }
    val colors = remember(mode, dark, dynamic) { appColorScheme(context, mode, dark, dynamic) }
    val terminal = remember(scheme, colors) { scheme.resolve(colors) }
    LaunchedEffect(terminal) { workspace.terminalColors.value = terminal }
    LaunchedEffect(dark) {
        (context as? ComponentActivity)?.setTransparentSystemBars(dark)
    }
    CompositionLocalProvider(LocalTerminalColors provides terminal, LocalTerminalTypeface provides typeface) {
        MaterialTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
    }
}

private fun ComponentActivity.setTransparentSystemBars(dark: Boolean) {
    val transparent = android.graphics.Color.TRANSPARENT
    val bars = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    window.isNavigationBarContrastEnforced = false
}
