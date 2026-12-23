package io.github.zyvrae.aicam

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.zyvrae.aicam.design.Haptics
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderScreen
import io.github.zyvrae.aicam.screen.finder.FinderState

@Composable
fun Finder(scene: SampleScene = SampleScene.Dusk, engine: CoachEngine? = null, onState: (FinderState) -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember { FinderState(scope, Haptics { }, scene, engine).also(onState) }
    FinderScreen(state, onOptions = {})
}
