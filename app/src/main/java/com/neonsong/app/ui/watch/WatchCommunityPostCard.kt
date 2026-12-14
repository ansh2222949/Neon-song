package com.neonsong.app.ui.watch

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchPostItem
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import kotlin.math.roundToInt

/**
 * YouTube Mobile-styled Community Post card supporting creator header navigation,
 * expandable rich text, single & multi-image carousels, interactive polls with animated
 * vote percentages, attached clickable videos, and like/comment/share actions.
 */
@Composable
fun WatchCommunityPostCard(
    post: WatchPostItem,
    isLiked: Boolean,
    votedChoiceIndex: Int?,
    onToggleLike: () -> Unit,
    onVoteChoice: (Int) -> Unit,
    onOpenChannel: ((channelIdOrUrl: String, name: String, avatarUrl: String?) -> Unit)? = null,
    onOpenVideo: ((WatchVideoItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    var expanded by remember(post.postId) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = SquircleShape(20.dp),
                borderWidth = 0.75.dp,
                alphaScale = 1.04f,
            )
            .padding(14.dp)
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Creator header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = onOpenChannel != null && (!post.authorChannelId.isNullOrBlank() || !post.authorChannelUrl.isNullOrBlank())) {
                    val target = post.authorChannelId?.takeIf(String::isNotBlank) ?: post.authorChannelUrl.orEmpty()
                    if (target.isNotBlank()) {
                        onOpenChannel?.invoke(target, post.authorName, post.authorAvatarUrl)
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ChannelAvatarThumb(
                url = post.authorAvatarUrl,
                name = post.authorName,
                size = 38.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = post.authorName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (post.isVerified) {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = "Verified creator",
                            tint = primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                if (!post.publishedTimeText.isNullOrBlank()) {
                    Text(
                        text = post.publishedTimeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
            ) {
                Text(
                    text = if (post.pollChoices.isNotEmpty()) "Poll" else "Post",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        // 2. Post text with expandable preview
        if (post.text.isNotBlank()) {
            val isLong = post.text.length > 180 || post.text.count { it == '\n' } >= 4
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = post.text,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (expanded) Int.MAX_VALUE else 5,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isLong) {
                    Text(
                        text = if (expanded) "Show less" else "Read more",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { expanded = !expanded }
                            .padding(vertical = 2.dp),
                    )
                }
            }
        }

        // 3. Single or Multi-Image Gallery
        if (post.images.size == 1) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(SquircleShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                AsyncImage(
                    model = remember(post.images.first()) {
                        ImageRequest.Builder(context)
                            .data(post.images.first())
                            .crossfade(true)
                            .build()
                    },
                    contentDescription = "Post image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (post.images.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp),
            ) {
                itemsIndexed(post.images, key = { idx, url -> "${post.postId}_img_${idx}_$url" }) { idx, imgUrl ->
                    Box(
                        modifier = Modifier
                            .width(240.dp)
                            .height(190.dp)
                            .clip(SquircleShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        AsyncImage(
                            model = remember(imgUrl) {
                                ImageRequest.Builder(context)
                                    .data(imgUrl)
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = "Post image ${idx + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Surface(
                            color = Color.Black.copy(alpha = 0.68f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp),
                        ) {
                            Text(
                                text = "${idx + 1}/${post.images.size}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }

        // 4. Interactive Community Poll
        if (post.pollChoices.isNotEmpty()) {
            val activeChoice = votedChoiceIndex ?: post.pollChoices.indexOfFirst { it.isSelected }.takeIf { it >= 0 }
            val hasVoted = activeChoice != null
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                post.pollChoices.forEachIndexed { idx, choice ->
                    val chosen = idx == activeChoice
                    val targetRatio = when {
                        !hasVoted -> 0f
                        choice.voteRatio != null -> choice.voteRatio.coerceIn(0f, 1f)
                        chosen -> 0.56f
                        else -> (0.44f / (post.pollChoices.size - 1).coerceAtLeast(1)).coerceIn(0.05f, 0.5f)
                    }
                    val animatedFill by animateFloatAsState(
                        targetValue = targetRatio,
                        label = "pollFill_${post.postId}_$idx",
                    )
                    val pctLabel = when {
                        !hasVoted -> null
                        !choice.votePercentageText.isNullOrBlank() -> choice.votePercentageText
                        else -> "${(targetRatio * 100f).roundToInt()}%"
                    }

                    Surface(
                        onClick = { onVoteChoice(idx) },
                        shape = SquircleShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        border = BorderStroke(
                            width = if (chosen) 1.3.dp else 0.7.dp,
                            color = if (chosen) primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                        ) {
                            if (hasVoted && animatedFill > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(fraction = animatedFill)
                                        .background(
                                            if (chosen) primary.copy(alpha = 0.24f)
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                        ),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (chosen) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (chosen) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = choice.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (pctLabel != null) {
                                    Text(
                                        text = pctLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (chosen) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.HowToVote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = buildString {
                            append(post.totalPollVotesText ?: "Community Poll")
                            if (activeChoice != null) append(" • You voted")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 5. Embedded Attached Video Card (if post links a YouTube video)
        val attached = post.attachedVideo
        if (attached != null) {
            Surface(
                onClick = { onOpenVideo?.invoke(attached) },
                shape = SquircleShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(124.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black),
                    ) {
                        val thumb = attached.thumbnailUrl ?: "https://i.ytimg.com/vi/${attached.videoId}/hqdefault.jpg"
                        AsyncImage(
                            model = remember(thumb) {
                                ImageRequest.Builder(context)
                                    .data(thumb)
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = attached.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.Center),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "Play video",
                                tint = Color.White,
                                modifier = Modifier.padding(5.dp).size(18.dp),
                            )
                        }
                        attached.durationText?.let { dur ->
                            Surface(
                                color = Color.Black.copy(alpha = 0.8f),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                            ) {
                                Text(
                                    text = dur,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = attached.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = listOfNotNull(
                            attached.channelName.takeIf(String::isNotBlank),
                            attached.viewCountText,
                        ).joinToString(" • ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 6. Action footer (Like, Comments, Share)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                onClick = onToggleLike,
                shape = RoundedCornerShape(50),
                color = if (isLiked) primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                        contentDescription = "Like post",
                        tint = if (isLiked) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = post.likeCountText?.takeIf(String::isNotBlank) ?: if (isLiked) "Liked" else "Like",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isLiked) FontWeight.Bold else FontWeight.Medium,
                        color = if (isLiked) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!post.commentCountText.isNullOrBlank() || attached != null) {
                Surface(
                    onClick = {
                        if (attached != null) {
                            onOpenVideo?.invoke(attached)
                        } else if (!post.authorChannelId.isNullOrBlank()) {
                            onOpenChannel?.invoke(post.authorChannelId, post.authorName, post.authorAvatarUrl)
                        }
                    },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Comment,
                            contentDescription = "Comments",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = post.commentCountText ?: "Discuss",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            IconButton(
                onClick = {
                    val shareUrl = "https://www.youtube.com/post/${post.postId}"
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${post.authorName}: ${post.text.take(120)}\n$shareUrl")
                    }
                    runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share community post")) }
                },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = "Share post",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}
