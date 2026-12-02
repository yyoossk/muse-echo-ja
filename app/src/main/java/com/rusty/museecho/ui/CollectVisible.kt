package com.rusty.museecho.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/**
 * [collectAsState] that stops collecting while the UI is not
 * visible (round-4 lightweighting): below STARTED the upstream flow
 * stops being observed, so a screen sitting behind another — the
 * dashboard under the muse screen, the muse screen under the
 * dashboard — doesn't keep recomposing, or keep its collectors
 * awake, for state it isn't showing. The last seen value is
 * retained, and collection resumes with the current value when the
 * UI comes back, exactly the shape [collectAsState] promises.
 */
@Composable
fun <T> StateFlow<T>.collectAsStateWhileVisible(): State<T> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = remember(this, lifecycle) { flowWithLifecycle(lifecycle, Lifecycle.State.STARTED) }
    return visible.collectAsState(initial = value)
}
