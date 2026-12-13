package app.dekta

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp

    val groupGap = 2.dp
    val cardPadding = lg
    val cardGap = md
    val minTouchTarget = 48.dp
    val rowMinHeight = 56.dp
    val rowMinHeightWithSupporting = 72.dp
}

@Composable
fun pageHorizontalPadding(): Dp {
    val config = LocalConfiguration.current
    return if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) Spacing.xl else Spacing.lg
}
