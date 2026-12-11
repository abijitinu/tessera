// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.abijitinu.tessera.ui.TesseraApp
import io.github.abijitinu.tessera.ui.TesseraTheme

class MainActivity : ComponentActivity() {
    private val model: CameraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent { TesseraTheme { TesseraApp(model) } }
    }

    /** Volume keys work as a shutter button while the camera is live. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!volume || model.state.value.screen != Screen.CAMERA) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) model.capture()
        return true
    }
}
