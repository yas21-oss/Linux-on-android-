package com.example.ui.components

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalReduceEffects
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Angular cut-corner futuristic Shape for cards, containers, and buttons.
 */
class CyberCutShape(
  private val topStartCut: Dp = 12.dp,
  private val topEndCut: Dp = 6.dp,
  private val bottomEndCut: Dp = 12.dp,
  private val bottomStartCut: Dp = 6.dp,
) : Shape {
  constructor(cutSize: Dp) : this(
    topStartCut = cutSize,
    topEndCut = cutSize * 0.6f,
    bottomEndCut = cutSize,
    bottomStartCut = cutSize * 0.6f,
  )

  override fun createOutline(
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
  ): Outline {
    val maxCut = min(size.width, size.height) / 2f
    val ts = with(density) { topStartCut.toPx().coerceIn(0f, maxCut) }
    val te = with(density) { topEndCut.toPx().coerceIn(0f, maxCut) }
    val be = with(density) { bottomEndCut.toPx().coerceIn(0f, maxCut) }
    val bs = with(density) { bottomStartCut.toPx().coerceIn(0f, maxCut) }

    val leftCutTop = if (layoutDirection == LayoutDirection.Ltr) ts else te
    val rightCutTop = if (layoutDirection == LayoutDirection.Ltr) te else ts
    val rightCutBottom = if (layoutDirection == LayoutDirection.Ltr) be else bs
    val leftCutBottom = if (layoutDirection == LayoutDirection.Ltr) bs else be

    val path =
      Path().apply {
        moveTo(leftCutTop, 0f)
        lineTo(size.width - rightCutTop, 0f)
        lineTo(size.width, rightCutTop)
        lineTo(size.width, size.height - rightCutBottom)
        lineTo(size.width - rightCutBottom, size.height)
        lineTo(leftCutBottom, size.height)
        lineTo(0f, size.height - leftCutBottom)
        lineTo(0f, leftCutTop)
        close()
      }
    return Outline.Generic(path)
  }
}

fun performLightHaptic(view: View) {
  view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

@Composable
fun CyberCard(
  modifier: Modifier = Modifier,
  cutSize: Dp = 12.dp,
  containerColor: Color = MaterialTheme.colorScheme.surface,
  borderColor: Color = MaterialTheme.colorScheme.outline,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  highlighted: Boolean = false,
  reduceEffects: Boolean = LocalReduceEffects.current,
  onClick: (() -> Unit)? = null,
  content: @Composable BoxScope.() -> Unit,
) {
  val view = LocalView.current
  val shape = remember(cutSize) { CyberCutShape(cutSize) }
  val activeBorderColor = if (highlighted) accentColor else borderColor
  val glowColor = accentColor.copy(alpha = if (highlighted) 0.30f else 0.16f)
  val glowOuterColor = accentColor.copy(alpha = if (highlighted) 0.12f else 0.06f)

  val clickableModifier =
    if (onClick != null) {
      Modifier.clickable {
        performLightHaptic(view)
        onClick()
      }
    } else {
      Modifier
    }

  Box(
    propagateMinConstraints = true,
    modifier =
      modifier
        .drawWithCache {
          val outline = shape.createOutline(size, layoutDirection, this)
          val outlinePath =
            (outline as? Outline.Generic)?.path
              ?: Path().apply {
                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
              }
          val bracketLen = 10.dp.toPx()
          val inset = 3.dp.toPx()
          val bracketStroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Square, join = StrokeJoin.Miter)
          val glowWideStroke = Stroke(width = 5.dp.toPx(), join = StrokeJoin.Miter)
          val glowTightStroke = Stroke(width = 2.4.dp.toPx(), join = StrokeJoin.Miter)

          val bracketPath =
            Path().apply {
              // Top-left corner bracket
              moveTo(inset, inset + bracketLen)
              lineTo(inset, inset)
              lineTo(inset + bracketLen, inset)
              // Bottom-right corner bracket
              moveTo(size.width - inset - bracketLen, size.height - inset)
              lineTo(size.width - inset, size.height - inset)
              lineTo(size.width - inset, size.height - inset - bracketLen)
            }

          onDrawBehind {
            if (!reduceEffects) {
              drawPath(path = outlinePath, color = glowOuterColor, style = glowWideStroke)
              drawPath(path = outlinePath, color = glowColor, style = glowTightStroke)
            }
          }
          onDrawWithContent {
            drawContent()
            drawPath(
              path = bracketPath,
              color = accentColor.copy(alpha = if (highlighted) 0.95f else 0.72f),
              style = bracketStroke,
            )
          }
        }
  ) {
    Surface(
      modifier = Modifier.clip(shape).then(clickableModifier),
      shape = shape,
      color = containerColor,
      border = BorderStroke(if (highlighted) 1.4.dp else 1.dp, activeBorderColor),
    ) {
      Box(content = content)
    }
  }
}

enum class CyberButtonStyle {
  PRIMARY,
  TONAL,
  OUTLINED,
  DANGER,
}

@Composable
fun CyberButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  style: CyberButtonStyle = CyberButtonStyle.PRIMARY,
  cutSize: Dp = 9.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
  reduceEffects: Boolean = LocalReduceEffects.current,
  content: @Composable RowScope.() -> Unit,
) {
  val view = LocalView.current
  val shape = remember(cutSize) { CyberCutShape(cutSize) }

  val containerColor =
    when (style) {
      CyberButtonStyle.PRIMARY -> MaterialTheme.colorScheme.primary
      CyberButtonStyle.TONAL -> MaterialTheme.colorScheme.primaryContainer
      CyberButtonStyle.OUTLINED -> MaterialTheme.colorScheme.surfaceContainerLow
      CyberButtonStyle.DANGER -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
    }

  val contentColor =
    when (style) {
      CyberButtonStyle.PRIMARY -> MaterialTheme.colorScheme.onPrimary
      CyberButtonStyle.TONAL -> MaterialTheme.colorScheme.onPrimaryContainer
      CyberButtonStyle.OUTLINED -> MaterialTheme.colorScheme.primary
      CyberButtonStyle.DANGER -> MaterialTheme.colorScheme.error
    }

  val borderColor =
    when (style) {
      CyberButtonStyle.PRIMARY -> MaterialTheme.colorScheme.primary
      CyberButtonStyle.TONAL -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
      CyberButtonStyle.OUTLINED -> MaterialTheme.colorScheme.outline
      CyberButtonStyle.DANGER -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
    }

  val glowBaseColor =
    when (style) {
      CyberButtonStyle.DANGER -> MaterialTheme.colorScheme.error
      else -> MaterialTheme.colorScheme.primary
    }

  val alphaModifier = if (enabled) Modifier else Modifier.alpha(0.45f)

  Surface(
    modifier =
      modifier
        .defaultMinSize(minHeight = 48.dp)
        .then(alphaModifier)
        .drawWithCache {
          val outline = shape.createOutline(size, layoutDirection, this)
          val outlinePath = (outline as? Outline.Generic)?.path
          val outerGlowStroke = Stroke(width = 4.5.dp.toPx(), join = StrokeJoin.Miter)
          val innerGlowStroke = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Miter)
          onDrawBehind {
            if (!reduceEffects && enabled && outlinePath != null) {
              drawPath(
                path = outlinePath,
                color = glowBaseColor.copy(alpha = 0.14f),
                style = outerGlowStroke,
              )
              drawPath(
                path = outlinePath,
                color = glowBaseColor.copy(alpha = 0.26f),
                style = innerGlowStroke,
              )
            }
          }
        }
        .clip(shape)
        .clickable(enabled = enabled) {
          performLightHaptic(view)
          onClick()
        },
    shape = shape,
    color = containerColor,
    contentColor = contentColor,
    border = BorderStroke(1.dp, borderColor),
  ) {
    CompositionLocalProvider(LocalContentColor provides contentColor) {
      Row(
        modifier = Modifier.padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }
  }
}

@Composable
fun GlitchTitle(
  text: String,
  modifier: Modifier = Modifier,
  style: TextStyle = MaterialTheme.typography.headlineMedium,
  color: Color = MaterialTheme.colorScheme.onBackground,
  maxLines: Int = 1,
  overflow: TextOverflow = TextOverflow.Ellipsis,
  reduceEffects: Boolean = LocalReduceEffects.current,
) {
  var glitchActive by remember(text, reduceEffects) { mutableStateOf(!reduceEffects) }
  var primaryOffsetX by remember(text, reduceEffects) { mutableFloatStateOf(0f) }
  var ghostOffsetX by remember(text, reduceEffects) { mutableFloatStateOf(0f) }
  var ghostOffsetY by remember(text, reduceEffects) { mutableFloatStateOf(0f) }

  LaunchedEffect(text, reduceEffects) {
    if (reduceEffects) {
      glitchActive = false
      primaryOffsetX = 0f
      ghostOffsetX = 0f
      ghostOffsetY = 0f
      return@LaunchedEffect
    }
    glitchActive = true
    val steps =
      listOf(
        Triple(5f, -7f, -2f),
        Triple(-4f, 6f, 2f),
        Triple(3f, -4f, -1f),
        Triple(-1.5f, 3f, 1f),
      )
    steps.forEach { (px, gx, gy) ->
      primaryOffsetX = px
      ghostOffsetX = gx
      ghostOffsetY = gy
      delay(48L)
    }
    primaryOffsetX = 0f
    ghostOffsetX = 0f
    ghostOffsetY = 0f
    glitchActive = false
  }

  val cyanGhost = MaterialTheme.colorScheme.primary
  val magentaGhost = MaterialTheme.colorScheme.tertiary

  Box(modifier = modifier) {
    if (glitchActive && !reduceEffects) {
      Text(
        text = text,
        style = style,
        color = cyanGhost.copy(alpha = 0.72f),
        maxLines = maxLines,
        overflow = overflow,
        modifier = Modifier.offset { IntOffset(ghostOffsetX.roundToInt(), ghostOffsetY.roundToInt()) },
      )
      Text(
        text = text,
        style = style,
        color = magentaGhost.copy(alpha = 0.68f),
        maxLines = maxLines,
        overflow = overflow,
        modifier =
          Modifier.offset { IntOffset((-ghostOffsetX).roundToInt(), (-ghostOffsetY).roundToInt()) },
      )
    }
    Text(
      text = text,
      style = style,
      color = color,
      maxLines = maxLines,
      overflow = overflow,
      modifier = Modifier.offset { IntOffset(primaryOffsetX.roundToInt(), 0) },
    )
  }
}

@Composable
fun CyberBackground(
  modifier: Modifier = Modifier,
  animatedGrid: Boolean = true,
  reduceEffects: Boolean = LocalReduceEffects.current,
  content: @Composable BoxScope.() -> Unit,
) {
  val bgColor = MaterialTheme.colorScheme.background
  val gridColor = MaterialTheme.colorScheme.primary
  val secondaryAccent = MaterialTheme.colorScheme.tertiary

  val driftProgress =
    if (animatedGrid && !reduceEffects) {
      val transition = rememberInfiniteTransition(label = "cyber_grid_drift")
      val value by
        transition.animateFloat(
          initialValue = 0f,
          targetValue = 1f,
          animationSpec =
            infiniteRepeatable(
              animation = tween(durationMillis = 8000, easing = LinearEasing),
              repeatMode = RepeatMode.Restart,
            ),
          label = "grid_phase",
        )
      value
    } else {
      0f
    }

  Box(
    modifier =
      modifier
        .background(bgColor)
        .drawWithCache {
          val spacing = 36.dp.toPx()
          val majorLineColor = gridColor.copy(alpha = 0.085f)
          val gridStroke = Stroke(width = 1f)
          val cachedGridPath =
            Path().apply {
              var x = -spacing
              while (x <= size.width + spacing) {
                moveTo(x, -spacing)
                lineTo(x, size.height + spacing)
                x += spacing
              }
              var y = -spacing
              while (y <= size.height + spacing) {
                moveTo(-spacing, y)
                lineTo(size.width + spacing, y)
                y += spacing
              }
            }
          val topGlowBrush =
            Brush.verticalGradient(
              colors =
                listOf(
                  gridColor.copy(alpha = if (reduceEffects) 0f else 0.08f),
                  Color.Transparent,
                  secondaryAccent.copy(alpha = if (reduceEffects) 0f else 0.04f),
                )
            )
          onDrawBehind {
            drawRect(color = bgColor)
            if (animatedGrid && !reduceEffects) {
              drawRect(brush = topGlowBrush)
              val phaseOffset = driftProgress * spacing
              translate(left = phaseOffset, top = phaseOffset) {
                drawPath(path = cachedGridPath, color = majorLineColor, style = gridStroke)
              }
            }
          }
        },
    content = content,
  )
}

@Composable
fun CyberSectionLabel(
  text: String,
  modifier: Modifier = Modifier,
  color: Color = MaterialTheme.colorScheme.primary,
) {
  Text(
    text = "// ${text.uppercase()}",
    style = MaterialTheme.typography.labelSmall,
    color = color,
    modifier = modifier,
  )
}
