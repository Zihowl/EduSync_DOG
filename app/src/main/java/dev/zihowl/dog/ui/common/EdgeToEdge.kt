package dev.zihowl.dog.ui.common

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Aplica padding equivalente a los insets de system bars + display cutout al
 * view dado para que el contenido no quede cubierto por la status bar ni por
 * la home indicator / barra de gestos en dispositivos edge-to-edge (Android 15+).
 */
fun View.applySystemBarsPadding(
    top: Boolean = true,
    bottom: Boolean = true,
    left: Boolean = true,
    right: Boolean = true
) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        v.updatePadding(
            top = if (top) bars.top else v.paddingTop,
            bottom = if (bottom) bars.bottom else v.paddingBottom,
            left = if (left) bars.left else v.paddingLeft,
            right = if (right) bars.right else v.paddingRight
        )
        insets
    }
}
