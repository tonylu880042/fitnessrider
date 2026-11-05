package com.fitnessrider.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fitnessrider.model.WorkoutSegment
import com.fitnessrider.theme.colorForZone

fun intensityBarHeightFraction(intensityZone: Int): Float = intensityZone.coerceIn(1, 5) / 5f

@Composable
fun SegmentProgressBar(
    segments: List<WorkoutSegment>,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp
) {
    val totalDuration = segments.sumOf { it.durationMs }.coerceAtLeast(1)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        for (seg in segments) {
            val weight = (seg.durationMs.toFloat() / totalDuration.toFloat()).coerceAtLeast(0.01f)
            Box(
                modifier = Modifier
                    .weight(weight)
                    .fillMaxHeight(intensityBarHeightFraction(seg.intensityZone))
                    .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                    .background(colorForZone(seg.intensityZone))
            )
        }
    }
}
