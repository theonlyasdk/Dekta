package app.dekta

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object DektaRadii {
    val groupOuter = 24.dp
    val groupInner = 6.dp
    val card = 16.dp
    val control = 12.dp
    val sheet = 24.dp
}

val DektaShapes = Shapes(
    extraSmall = RoundedCornerShape(DektaRadii.groupInner),
    small = RoundedCornerShape(DektaRadii.control),
    medium = RoundedCornerShape(DektaRadii.card),
    large = RoundedCornerShape(DektaRadii.groupOuter),
    extraLarge = RoundedCornerShape(DektaRadii.sheet),
)

val FullRoundShape = CircleShape

fun groupShape(i: Int, n: Int, outer: Dp = DektaRadii.groupOuter, inner: Dp = DektaRadii.groupInner): RoundedCornerShape {
    val top = if (i == 0) outer else inner
    val bottom = if (i == n - 1) outer else inner
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom,
    )
}
