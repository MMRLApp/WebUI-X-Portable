package com.dergoogler.mmrl.wx.ui.screens.modules.components

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.dergoogler.mmrl.wx.R
import com.dergoogler.mmrl.wx.ui.component.LocalModule
import dev.mmrlx.compose.ui.button.Button
import dev.mmrlx.compose.ui.button.ButtonSize
import dev.mmrlx.compose.ui.button.ButtonVariant
import dev.mmrlx.compose.ui.button.HorizontalButtonGroup
import dev.mmrlx.compose.ui.icon.Icon

@Composable
internal fun OptionButtonGroup(
    enabled: Boolean,
    onConfigClick: () -> Unit,
    onShortcutClick: () -> Unit,
) {
    val module = LocalModule.current
    val env = module.bundle?.env() ?: emptyMap()
    val disallowConfig = env["DISALLOW_CONFIG"].toBoolean()

    HorizontalButtonGroup {
        if (!disallowConfig) {
            Button(
                onClick = onConfigClick,
                enabled = enabled,
                variant = ButtonVariant.Outline,
                size = ButtonSize.Sm,
                shape = shape(0, 2)
            ) {
                Icon(
                    modifier = Modifier.size(20.dp),
                    painter = painterResource(id = R.drawable.settings),
                    contentDescription = null
                )
            }
        }

        Button(
            onClick = onShortcutClick,
            enabled = enabled,
            variant = ButtonVariant.Outline,
            size = ButtonSize.Sm,
            shape = if (!disallowConfig) shape(1, 2) else shape(0, 1)
        ) {
            Icon(
                modifier = Modifier.size(20.dp),
                painter = painterResource(id = R.drawable.link),
                contentDescription = null
            )
        }
    }
}
