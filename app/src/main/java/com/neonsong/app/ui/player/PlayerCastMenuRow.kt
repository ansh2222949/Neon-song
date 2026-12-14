package com.neonsong.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.playback.MusicPlayer

@Composable
internal fun PlayerCastMenuRow(
    player: MusicPlayer,
    castViewModel: CastControlViewModel = hiltViewModel(),
) {
    val castHub = castViewModel.castHub
    val liveCastState = castHub.state.collectAsStateWithLifecycle()
    val castState by remember(liveCastState) {
        derivedStateOf(structuralEqualityPolicy()) { liveCastState.value.copy(positionMs = 0L) }
    }
    val device by player.castDeviceName.collectAsStateWithLifecycle()
    var showCastSheet by remember { mutableStateOf(false) }

    val activeTitle = when {
        !device.isNullOrBlank() -> stringResource(R.string.cast_connected_to, device!!)
        castState.isTvDisplayRunning -> stringResource(R.string.cast_tv_display_active, castState.tvDisplayUrl.orEmpty().substringBefore("#"))
        else -> stringResource(R.string.cast_choose_device)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showCastSheet = true }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val badgeColor = if (castState.isAnyCastActive) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
        }
        val badgeTint = if (castState.isAnyCastActive) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(com.neonsong.app.ui.theme.SquircleShape(10.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (castState.isAnyCastActive) Icons.Filled.CastConnected else Icons.Filled.Cast,
                contentDescription = null,
                tint = badgeTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.cast_menu_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (castState.isAnyCastActive && castState.qualityBadge.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = castState.qualityBadge.substringBefore(" • ").ifBlank { castState.qualityBadge },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = activeTitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (castState.isAnyCastActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (showCastSheet) {
        CastControlSheet(
            onDismiss = { showCastSheet = false },
            viewModel = castViewModel,
        )
    }
}
