package com.neonsong.app.ui.common

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.rotate
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import com.neonsong.app.ui.theme.GlassActionButton as Button
import androidx.compose.material3.ButtonDefaults
import com.neonsong.app.ui.theme.GlassTonalIconActionButton as FilledTonalIconButton
import androidx.compose.material3.Icon
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive Profile Picture (DP) Cropper dialog.
 * Enables pan, pinch-to-zoom, 90° rotation, and real-time circular framing preview
 * before saving a high-resolution cropped avatar.
 */
@Composable
fun DpCropDialog(
    sourceUri: Uri,
    onDismiss: () -> Unit,
    onCropSuccess: (File) -> Unit,
) {
    val context = LocalContext.current
    PhotoCropDialog(sourceUri, "Crop Profile Picture", onDismiss) { cropped ->
        val file = withContext(Dispatchers.IO) {
            File(context.filesDir, "custom_profile_dp.jpg").also { file ->
                FileOutputStream(file).use { check(cropped.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            }
        }
        onCropSuccess(file)
    }
}

@Composable
internal fun PhotoCropDialog(
    sourceUri: Uri,
    title: String,
    onDismiss: () -> Unit,
    onSave: suspend (Bitmap) -> Unit,
) {
    val context = LocalContext.current
    val hapticManager = LocalHapticManager.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }

    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var rotationDegrees by remember { mutableIntStateOf(0) }

    var saveFailed by remember { mutableStateOf(false) }
    LaunchedEffect(sourceUri) {
        sourceBitmap = withContext(Dispatchers.IO) {
            try {
                require(sourceUri.scheme == "content")
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, sourceUri)) { decoder, info, _ ->
                    val largest = max(info.size.width, info.size.height)
                    require(largest > 0)
                    if (largest > 1600) decoder.setTargetSampleSize((largest - 1) / 1600 + 1)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = {
            if (!isSaving) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isSaving,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0A0A0C),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // ── Top Bar ──
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            hapticManager.click()
                            onDismiss()
                        },
                        enabled = !isSaving,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White)
                    }

                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )

                    Button(
                        onClick = {
                            val bitmap = sourceBitmap ?: return@Button
                            if (isSaving) return@Button
                            isSaving = true
                            hapticManager.click()
                            val offset = panOffset
                            val zoom = scale
                            val angle = rotationDegrees
                            scope.launch {
                                try {
                                    val cropped = withContext(Dispatchers.Default) {
                                        performCrop(bitmap, zoom, offset, angle)
                                    }
                                    onSave(cropped)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    saveFailed = true
                                    isSaving = false
                                }
                            }
                        },
                        enabled = !isSaving && sourceBitmap != null,
                        shape = RoundedCornerShape(100),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        if (isSaving) {
                            Text("Saving...")
                        } else {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── Interactive Crop Canvas ──
                if (saveFailed) Text("Could not save photo. Try again.", color = Color.White)
                val frameShape = remember { SquircleShape(26.dp) }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(frameShape)
                        .background(Color.Black)
                        .border(0.9.dp, Color.White.copy(alpha = 0.16f), frameShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val density = LocalDensity.current
                    val viewportSizePx = with(density) { min(maxWidth.toPx(), maxHeight.toPx()) * 0.78f }
                    val cropCircleRadius = viewportSizePx / 2f

                    val currentBitmap = sourceBitmap
                    if (currentBitmap != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(viewportSizePx) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        scale = (scale * zoom).coerceIn(1f, 4f)
                                        if (viewportSizePx > 0f) {
                                            panOffset = cropOffset(
                                                panOffset + pan / viewportSizePx, currentBitmap.width, currentBitmap.height,
                                                scale, rotationDegrees,
                                            )
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val imageBitmap = remember(currentBitmap) { currentBitmap.asImageBitmap() }
                            val circlePath = remember { Path() }

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val canvasCenter = center

                                // 1. Draw Image with user pan & zoom
                                val baseScale = max(
                                    viewportSizePx / imageBitmap.width.toFloat(),
                                    viewportSizePx / imageBitmap.height.toFloat(),
                                )
                                val effectiveScale = baseScale * scale
                                val dstWidth = (imageBitmap.width * effectiveScale).roundToInt()
                                val dstHeight = (imageBitmap.height * effectiveScale).roundToInt()

                                val imageCenter = canvasCenter + panOffset * viewportSizePx
                                rotate(rotationDegrees.toFloat(), imageCenter) {
                                    drawImage(
                                        image = imageBitmap,
                                        dstOffset = IntOffset(
                                            (imageCenter.x - dstWidth / 2f).roundToInt(),
                                            (imageCenter.y - dstHeight / 2f).roundToInt(),
                                        ),
                                        dstSize = IntSize(dstWidth, dstHeight),
                                    )
                                }

                                // 2. Darkened Mask around circular viewport
                                circlePath.rewind()
                                circlePath.addOval(
                                    Rect(
                                        center = canvasCenter,
                                        radius = cropCircleRadius,
                                    )
                                )

                                clipPath(circlePath, clipOp = ClipOp.Difference) {
                                    drawRect(
                                        color = Color.Black.copy(alpha = 0.72f),
                                        size = size,
                                    )
                                }

                                // 3. Guide outline circle
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.85f),
                                    radius = cropCircleRadius,
                                    center = canvasCenter,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                                )
                            }
                        }
                    } else if (isLoading) {
                        ExpressiveLoadingIndicator(message = "Preparing photo for crop...")
                    } else {
                        Text("Could not load selected image", color = Color.White.copy(alpha = 0.7f))
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── Controls (Zoom slider, Rotate, Reset) ──
                val controlsShape = remember { SquircleShape(22.dp) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = controlsShape,
                            borderWidth = 0.85.dp,
                            alphaScale = 0.95f,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Filled.ZoomOut,
                                contentDescription = "Zoom out",
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp),
                            )
                            Slider(
                                value = scale,
                                onValueChange = { zoom ->
                                    scale = zoom
                                    sourceBitmap?.let {
                                        panOffset = cropOffset(panOffset, it.width, it.height, zoom, rotationDegrees)
                                    }
                                },
                                valueRange = 1f..4f,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                                ),
                            )
                            Icon(
                                Icons.Filled.ZoomIn,
                                contentDescription = "Zoom in",
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalIconButton(
                                onClick = {
                                    hapticManager.click()
                                    rotationDegrees = (rotationDegrees + 90) % 360
                                    panOffset = Offset(-panOffset.y, panOffset.x)
                                },
                                modifier = Modifier.size(48.dp),
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = Color.White.copy(alpha = 0.12f),
                                    contentColor = Color.White,
                                ),
                            ) {
                                Icon(Icons.Filled.RotateRight, contentDescription = "Rotate 90 degrees")
                            }

                            Spacer(Modifier.width(20.dp))

                            FilledTonalIconButton(
                                onClick = {
                                    hapticManager.click()
                                    scale = 1f
                                    panOffset = Offset.Zero
                                    rotationDegrees = 0
                                },
                                modifier = Modifier.size(48.dp),
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = Color.White.copy(alpha = 0.12f),
                                    contentColor = Color.White,
                                ),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Reset positioning")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Pan is measured in crop diameters so the preview survives density and orientation changes. */
internal fun cropOffset(pan: Offset, width: Int, height: Int, scale: Float, rotation: Int): Offset {
    val side = min(width, height).coerceAtLeast(1)
    val turned = rotation % 180 != 0
    val x = (((if (turned) height else width) * scale / side - 1f) / 2f).coerceAtLeast(0f)
    val y = (((if (turned) width else height) * scale / side - 1f) / 2f).coerceAtLeast(0f)
    return Offset(
        if (x == 0f) 0f else pan.x.coerceIn(-x, x),
        if (y == 0f) 0f else pan.y.coerceIn(-y, y),
    )
}

/**
 * Extracts a high-res square Bitmap matching the circular crop preview.
 */
private fun performCrop(
    src: Bitmap,
    scale: Float,
    pan: Offset,
    rotation: Int,
): Bitmap {
    val rotatedSrc = if (rotation != 0) {
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    } else {
        src
    }

    val targetSize = 640
    val output = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(output)

    val baseScale = max(
        targetSize / rotatedSrc.width.toFloat(),
        targetSize / rotatedSrc.height.toFloat(),
    )
    val finalScale = baseScale * scale

    val matrix = Matrix().apply {
        postScale(finalScale, finalScale)
        // Pan is a fraction of the actual on-screen crop circle, independent of density.
        val dx = (targetSize - rotatedSrc.width * finalScale) / 2f + pan.x * targetSize
        val dy = (targetSize - rotatedSrc.height * finalScale) / 2f + pan.y * targetSize
        postTranslate(dx, dy)
    }

    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }
    canvas.drawBitmap(rotatedSrc, matrix, paint)

    return output
}
