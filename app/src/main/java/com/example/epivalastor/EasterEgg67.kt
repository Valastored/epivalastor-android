package com.example.epivalastor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private const val SWAP_MS = 320

/**
 * Bouton « Aujourd'hui ». Appui court : retour à aujourd'hui.
 * Appui long : petit easter egg « 67 ».
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TodayFab(accentColor: Color, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var show67 by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    Surface(
        modifier = modifier
            .size(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); show67 = true }
            ),
        shape = RoundedCornerShape(16.dp),
        color = accentColor,
        shadowElevation = 6.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Today, contentDescription = description, tint = onAccentColor())
        }
    }
    if (show67) SixSevenOverlay(accentColor) { show67 = false }
}

@Composable
private fun SixSevenOverlay(accentColor: Color, onDismiss: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) {
        // ~3 s : une petite vibration à chaque fois que les mains changent de côté
        repeat(3000 / SWAP_MS) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            delay(SWAP_MS.toLong())
        }
        onDismiss()
    }
    val t = rememberInfiniteTransition(label = "67")
    val phase by t.animateFloat(
        initialValue = -1f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SWAP_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "hands"
    )
    val amp = 36f

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("6", fontSize = 140.sp, fontWeight = FontWeight.Black, color = Color.White,
                        modifier = Modifier.graphicsLayer { translationY = -phase * amp * 0.4f; rotationZ = -phase * 4f })
                    Text("7", fontSize = 140.sp, fontWeight = FontWeight.Black, color = accentColor,
                        modifier = Modifier.graphicsLayer { translationY = phase * amp * 0.4f; rotationZ = phase * 4f })
                }
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    // Main gauche (miroir) et main droite : l'une monte quand l'autre descend
                    Image(painterResource(R.drawable.ic_hand), contentDescription = null,
                        modifier = Modifier.size(96.dp, 116.dp).graphicsLayer { scaleX = -1f; translationY = -phase * amp; rotationZ = phase * 6f })
                    Image(painterResource(R.drawable.ic_hand), contentDescription = null,
                        modifier = Modifier.size(96.dp, 116.dp).graphicsLayer { translationY = phase * amp; rotationZ = phase * 6f })
                }
            }
        }
    }
}
