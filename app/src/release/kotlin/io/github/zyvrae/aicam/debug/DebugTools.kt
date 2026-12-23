package io.github.zyvrae.aicam.debug

import androidx.compose.runtime.Composable
import io.github.zyvrae.aicam.screen.finder.FinderState

const val HasDebugTools = false

@Composable
fun DebugTools(finder: FinderState, onClose: () -> Unit) = Unit

@Composable
fun DebugOverlay(finder: FinderState) = Unit
