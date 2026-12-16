package com.neonsong.app.ui.settings.autoeq

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.data.autoeq.AutoEqMeasurement
import com.neonsong.app.data.autoeq.AutoEqState
import com.neonsong.app.data.autoeq.AutoEqTargets
import com.neonsong.app.data.autoeq.FormFactor
import com.neonsong.app.data.autoeq.PeqFilter
import com.neonsong.app.data.autoeq.PeqFilterType
import com.neonsong.app.data.autoeq.PeqMath
import com.neonsong.app.data.autoeq.PeqSettings
import com.neonsong.app.ui.common.LiquidGlassCard
import com.neonsong.app.ui.settings.SettingsGlassScaffold
import com.neonsong.app.ui.settings.SettingsGlassSection
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassCircularProgressIndicator as CircularProgressIndicator
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassLinearProgressIndicator as LinearProgressIndicator
import com.neonsong.app.ui.theme.GlassOutlinedActionButton as OutlinedButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton
import com.neonsong.app.ui.theme.LiquidGlassFilterChip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import java.util.Locale
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private val FilterCardShape = SquircleShape(20.dp)
private val FilterBadgeShape = SquircleShape(9.dp)

/** Full-screen AutoEQ editor, opened from Settings → Audio. */
@Composable
fun AutoEqDialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Transparent) {
            AutoEqScreen(onBack = onDismiss)
        }
    }
}

/** One-line status for the Settings row. */
@Composable
fun autoEqSummary(viewModel: AutoEqViewModel = hiltViewModel()): String {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    return when {
        !enabled -> stringResource(R.string.autoeq_row_off)
        state.isCustom -> stringResource(R.string.autoeq_row_custom, state.entry?.name ?: stringResource(R.string.autoeq_manual))
        state.entry != null -> stringResource(R.string.autoeq_row_on, state.entry!!.name)
        else -> stringResource(R.string.autoeq_row_off)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoEqScreen(onBack: () -> Unit, viewModel: AutoEqViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val measurement by viewModel.measurement.collectAsStateWithLifecycle()
    val device by viewModel.currentDevice.collectAsStateWithLifecycle()
    val deviceProfiles by viewModel.deviceProfiles.collectAsStateWithLifecycle()
    val deviceLabels by viewModel.deviceLabels.collectAsStateWithLifecycle()
    val autoPerDevice by viewModel.autoPerDevice.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var expandedFilter by remember { mutableStateOf(-1) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { res -> Toast.makeText(context, context.getString(res), Toast.LENGTH_SHORT).show() }
    }

    SettingsGlassScaffold(
        title = stringResource(R.string.autoeq_title),
        subtitle = device?.label ?: stringResource(R.string.autoeq_filters_title),
        onBack = onBack,
        listState = listState,
        reuseParentBackdrop = false,
        actions = {
            val label = stringResource(R.string.autoeq_title)
            Switch(
                modifier = Modifier.semantics { contentDescription = label },
                checked = enabled,
                onCheckedChange = viewModel::setEnabled,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            )
        },
    ) { contentPadding, _ ->
        Column(Modifier.fillMaxSize()) {
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = com.neonsong.app.ui.theme.NeonSpacing.ScreenHorizontal),
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(com.neonsong.app.ui.theme.NeonSpacing.CardGap),
            ) {
                item { ProfileCard(state, enabled, onSearch = { searchOpen = true }, viewModel = viewModel) }

                item {
                    SectionCard {
                        Text(stringResource(R.string.autoeq_curve_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        ResponseChart(state = state, measurement = measurement, targetDelta = viewModel.targetDelta(state))
                    }
                }

                if (state.base != null) {
                    item { TargetCard(state = state, viewModel = viewModel) }
                }

                item {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.autoeq_filters_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (state.settings.filters.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.autoeq_bands, state.settings.filters.count { it.enabled }, state.settings.filters.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Text(
                            stringResource(R.string.autoeq_filters_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        PreampRow(state.settings, viewModel)
                        if (state.settings.filters.isEmpty()) {
                            TextButton(onClick = { viewModel.startManual() }) { Text(stringResource(R.string.autoeq_manual_start)) }
                        }
                    }
                }
                itemsIndexed(state.settings.filters) { index, filter ->
                    FilterRow(
                        index = index,
                        filter = filter,
                        expanded = expandedFilter == index,
                        onToggleExpanded = { expandedFilter = if (expandedFilter == index) -1 else index },
                        onChange = { viewModel.updateFilter(index, it) },
                        onDelete = {
                            expandedFilter = -1
                            viewModel.removeFilter(index)
                        },
                    )
                }
                if (state.settings.filters.isNotEmpty() && state.settings.filters.size < PeqSettings.MAX_FILTERS) {
                    item {
                        OutlinedButton(onClick = { viewModel.addFilter() }, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.autoeq_add_filter))
                        }
                    }
                }

                item {
                    SectionCard {
                        Text(stringResource(R.string.autoeq_devices_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.autoeq_devices_auto),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(checked = autoPerDevice, onCheckedChange = viewModel::setAutoPerDevice)
                        }
                        val current = device
                        if (current != null) {
                            FilledTonalButton(onClick = { viewModel.saveForCurrentDevice() }, enabled = state.settings.filters.isNotEmpty()) {
                                Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.autoeq_devices_save, current.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        deviceProfiles.forEach { (key, saved) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(deviceLabels[key] ?: key, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        profileLabel(saved),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { viewModel.forgetDevice(key) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.autoeq_devices_forget))
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        stringResource(R.string.autoeq_attribution, state.entry?.subtitle ?: "—"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (searchOpen) {
        SearchSheet(viewModel = viewModel, onDismiss = { searchOpen = false })
    }
}

@Composable
private fun profileLabel(state: AutoEqState): String {
    val name = state.entry?.name ?: stringResource(R.string.autoeq_manual)
    return if (state.isCustom) "$name · ${stringResource(R.string.autoeq_custom)}" else name
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    SettingsGlassSection(content = content)
}

@Composable
private fun ProfileCard(state: AutoEqState, enabled: Boolean, onSearch: () -> Unit, viewModel: AutoEqViewModel) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (enabled) scheme.primary else scheme.onSurfaceVariant
    val empty = state.entry == null && state.settings.filters.isEmpty()
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).background(
                    Brush.linearGradient(listOf(scheme.primary.copy(alpha = .24f), scheme.tertiary.copy(alpha = .10f))),
                    SquircleShape(18.dp),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Headphones, null, Modifier.size(28.dp), tint = scheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(7.dp)) { drawCircle(tint) }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(if (enabled) R.string.autoeq_active else R.string.autoeq_paused),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tint,
                    )
                }
                Text(
                    if (empty) stringResource(R.string.autoeq_no_profile) else profileLabel(state),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        empty -> stringResource(R.string.autoeq_intro)
                        state.entry != null -> state.entry.subtitle
                        else -> stringResource(R.string.autoeq_custom_hint)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.autoeq_choose))
        }
        if (state.isCustom && state.base != null) {
            TextButton(onClick = { viewModel.resetToProfile() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.autoeq_reset))
            }
        }
    }
}

@Composable
private fun TargetCard(state: AutoEqState, viewModel: AutoEqViewModel) {
    SectionCard {
        Text(stringResource(R.string.autoeq_target_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.autoeq_target_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        var menuOpen by remember { mutableStateOf(false) }
        val currentName = if (state.targetId == AutoEqTargets.DEFAULT_TARGET_ID) {
            stringResource(R.string.autoeq_target_default)
        } else {
            viewModel.targets.firstOrNull { it.id == state.targetId }?.name ?: state.targetId
        }
        Box {
            OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(currentName, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Filled.ExpandMore, contentDescription = null)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.autoeq_target_default)) },
                    onClick = {
                        menuOpen = false
                        viewModel.setTarget(AutoEqTargets.DEFAULT_TARGET_ID)
                    },
                )
                viewModel.targets.forEach { target ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (target.family == "in") "${target.name} ${stringResource(R.string.autoeq_target_iem_suffix)}" else target.name,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            viewModel.setTarget(target.id)
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        AdjustSlider(
            label = stringResource(R.string.autoeq_bass),
            value = state.bassDb,
            range = -6.0..12.0,
            step = 0.5,
            format = { "%+.1f dB".format(Locale.ROOT, it) },
            onCommit = { viewModel.setBass(it) },
        )
        AdjustSlider(
            label = stringResource(R.string.autoeq_tilt),
            value = state.tiltDbPerOctave,
            range = -1.0..1.0,
            step = 0.1,
            format = { "%+.1f dB/oct".format(Locale.ROOT, it) },
            onCommit = { viewModel.setTilt(it) },
        )
    }
}

@Composable
private fun AdjustSlider(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    step: Double,
    format: (Double) -> String,
    onCommit: (Double) -> Unit,
) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(format(local.toDouble()), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
    }
    Slider(
        value = local,
        onValueChange = { local = (PeqMath.roundTo(it.toDouble(), step)).toFloat() },
        onValueChangeFinished = { onCommit(local.toDouble()) },
        valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
    )
}

@Composable
private fun PreampRow(settings: PeqSettings, viewModel: AutoEqViewModel) {
    var local by remember(settings.preampDb) { mutableFloatStateOf(settings.preampDb.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.autoeq_preamp), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("%+.1f dB".format(Locale.ROOT, local), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
        TextButton(onClick = { viewModel.autoPreamp() }) { Text(stringResource(R.string.autoeq_preamp_auto)) }
    }
    Slider(
        value = local,
        onValueChange = { local = PeqMath.roundTo(it.toDouble(), 0.1).toFloat() },
        onValueChangeFinished = { viewModel.setPreamp(local.toDouble()) },
        valueRange = -24f..6f,
    )
}

@Composable
private fun FilterRow(
    index: Int,
    filter: PeqFilter,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onChange: (PeqFilter) -> Unit,
    onDelete: () -> Unit,
) {
    val chevronRotationState = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = com.neonsong.app.ui.common.ExpressiveMotion.FloatFluidSpring,
        label = "filterChevron",
    )

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = FilterCardShape,
        accentTint = if (filter.enabled) MaterialTheme.colorScheme.primary else Color.Unspecified,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleExpanded,
                    ),
            ) {
                Surface(
                    shape = FilterBadgeShape,
                    color = if (filter.enabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    },
                    modifier = Modifier.size(26.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = if (filter.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        formatHz(filter.frequencyHz),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (filter.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        summary(filter),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val filterLabel = formatHz(filter.frequencyHz)
                Switch(modifier = Modifier.semantics { contentDescription = filterLabel }, checked = filter.enabled, onCheckedChange = { onChange(filter.copy(enabled = it)) })
                Icon(
                    Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .graphicsLayer { rotationZ = chevronRotationState.value },
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                ) + fadeIn(animationSpec = tween(150)),
                exit = shrinkVertically(
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                ) + fadeOut(animationSpec = tween(120)),
            ) {
                Column(Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        PeqFilterType.entries.forEach { type ->
                            val selected = type == filter.type
                            TextButton(onClick = { onChange(filter.copy(type = type)) }) {
                                Text(
                                    type.code,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LogSlider(
                        label = stringResource(R.string.autoeq_frequency),
                        value = filter.frequencyHz,
                        min = 20.0,
                        max = 20_000.0,
                        format = { formatHz(it) },
                        onCommit = { onChange(filter.copy(frequencyHz = PeqMath.roundTo(it, 1.0))) },
                    )
                    if (filter.type.hasGain) {
                        var gain by remember(filter.gainDb) { mutableFloatStateOf(filter.gainDb.toFloat()) }
                        Row {
                            Text(stringResource(R.string.autoeq_gain), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text("%+.1f dB".format(Locale.ROOT, gain), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
                        }
                        Slider(
                            value = gain,
                            onValueChange = { gain = PeqMath.roundTo(it.toDouble(), 0.1).toFloat() },
                            onValueChangeFinished = { onChange(filter.copy(gainDb = gain.toDouble())) },
                            valueRange = -20f..20f,
                        )
                    }
                    LogSlider(
                        label = stringResource(R.string.autoeq_q),
                        value = filter.q,
                        min = 0.1,
                        max = 10.0,
                        format = { "%.2f".format(Locale.ROOT, it) },
                        onCommit = { onChange(filter.copy(q = PeqMath.roundTo(it, 0.01))) },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDelete) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.autoeq_remove_filter))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogSlider(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    format: (Double) -> String,
    onCommit: (Double) -> Unit,
) {
    val lnMin = ln(min)
    val lnMax = ln(max)
    var position by remember(value) {
        mutableFloatStateOf(((ln(value.coerceIn(min, max)) - lnMin) / (lnMax - lnMin)).toFloat())
    }
    val current = kotlin.math.exp(lnMin + position * (lnMax - lnMin))
    Row {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(format(current), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
    }
    Slider(
        value = position,
        onValueChange = { position = it },
        onValueChangeFinished = { onCommit(current) },
    )
}

private fun summary(f: PeqFilter): String = buildString {
    append(f.type.code)
    if (f.type.hasGain) append(" · %+.1f dB".format(Locale.ROOT, f.gainDb))
    append(" · Q %.2f".format(Locale.ROOT, f.q))
}

private fun formatHz(hz: Double): String =
    if (hz >= 1000) "%.2f kHz".format(Locale.ROOT, hz / 1000.0).replace(".00", "") else "${hz.roundToInt()} Hz"

/**
 * Correction curve (always) plus, when the lab published its measurement:
 * raw response, chosen target and the corrected result.
 */
@Composable
private fun ResponseChart(state: AutoEqState, measurement: AutoEqMeasurement?, targetDelta: List<Double>?) {
    val eqColor = MaterialTheme.colorScheme.primary
    val rawColor = MaterialTheme.colorScheme.outline
    val targetColor = MaterialTheme.colorScheme.tertiary
    val resultColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val grid = PeqMath.LOG_GRID
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant

    val curveGrid = remember { DoubleArray(361) { cursorHz(it / 360f) } }
    val eqCurve = remember(state.settings.filters) {
        curveGrid.map { f -> PeqMath.filtersDb(state.settings.filters, f) }
    }
    val series = remember(state, measurement, targetDelta) {
        val m = measurement ?: return@remember null
        val freqs = m.frequencies
        val delta = targetDelta?.takeIf { state.targetId != AutoEqTargets.DEFAULT_TARGET_ID }
        val target = freqs.indices.map { i ->
            val t = m.target[i]
            if (t.isNaN()) Double.NaN else t + (delta?.let { interpolate(grid, it, freqs[i]) } ?: 0.0) +
                PeqMath.bassShelfDb(state.bassDb, freqs[i]) + PeqMath.tiltDb(state.tiltDbPerOctave, freqs[i])
        }
        val corrected = freqs.indices.map { i -> m.raw[i] + PeqMath.filtersDb(state.settings.filters, freqs[i]) }
        Triple(m.raw.toList(), target, corrected)
    }

    val yBounds = remember(eqCurve, series) {
        var maxVal = 6.0
        var minVal = -6.0
        fun scan(list: List<Double>) {
            for (v in list) {
                if (v.isFinite()) {
                    if (v > maxVal) maxVal = v
                    if (v < minVal) minVal = v
                }
            }
        }
        scan(eqCurve)
        series?.let { (raw, target, corrected) ->
            scan(raw)
            scan(target)
            scan(corrected)
        }
        ((maxVal + 2.0).coerceAtMost(30.0)) to ((minVal - 2.0).coerceAtLeast(-30.0))
    }

    val cursor = rememberSaveable { mutableFloatStateOf((log10(1000.0 / 20.0) / 3.0).toFloat()) }
    ChartReadout(cursor.floatValue, state.settings, eqColor)
    Spacer(Modifier.height(8.dp))
    val chartShape = remember { SquircleShape(20.dp) }
    val linePath = remember { Path() }
    val areaPath = remember { Path() }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) }
    val gridFreqs = remember { doubleArrayOf(100.0, 1000.0, 10_000.0) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = chartShape,
                borderWidth = 0.85.dp,
                accentTint = eqColor,
                alphaScale = 0.88f,
            )
            .padding(start = 36.dp, end = 16.dp, top = 18.dp, bottom = 30.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .drawWithCache {
                    val (top, bottom) = yBounds
                    val invSpanY = 1.0 / (top - bottom)
                    val logMin = log10(20.0)
                    val invLogSpan = 1.0 / (log10(20_000.0) - logMin)
                    fun x(f: Double) = ((log10(f) - logMin) * invLogSpan * size.width).toFloat()
                    fun y(db: Double) = ((top - db) * invSpanY * size.height).toFloat()

                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(eqColor.copy(alpha = 0.22f), Color.Transparent),
                        startY = 0f,
                        endY = size.height,
                    )
                    val axisPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = axisColor.toArgb()
                        textSize = 10.sp.toPx()
                    }
                    val rawStroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val targetStroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
                    val resultStroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val eqStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val gridXs = FloatArray(gridFreqs.size) { x(gridFreqs[it]) }
                    val zeroY = y(0.0)

                    val yLabels = listOf("+${top.roundToInt()}" to 0f, "0" to zeroY, "${bottom.roundToInt()}" to size.height)
                    val xLabels = listOf("20" to 0f, "100" to gridXs[0], "1k" to gridXs[1], "10k" to gridXs[2], "20k" to size.width)
                    onDrawBehind {
                        axisPaint.textAlign = android.graphics.Paint.Align.RIGHT
                        for ((text, ypos) in yLabels) {
                            drawContext.canvas.nativeCanvas.drawText(text, -6.dp.toPx(), ypos + 3.dp.toPx(), axisPaint)
                        }
                        axisPaint.textAlign = android.graphics.Paint.Align.CENTER
                        for ((text, xpos) in xLabels) {
                            drawContext.canvas.nativeCanvas.drawText(text, xpos, size.height + 17.dp.toPx(), axisPaint)
                        }
                        for (gx in gridXs) {
                            drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                        }
                        drawLine(gridColor, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.5f)

                        fun drawSeries(
                            freqs: DoubleArray,
                            values: List<Double>,
                            color: Color,
                            stroke: Stroke,
                            fillUnder: Boolean = false,
                        ) {
                            linePath.rewind()
                            if (fillUnder) areaPath.rewind()
                            var started = false
                            var firstX = 0f
                            var lastX = 0f
                            for (i in freqs.indices) {
                                val f = freqs[i]
                                if (f < 20.0 || f > 20_000.0) continue
                                val v = values.getOrNull(i) ?: continue
                                if (!v.isFinite()) continue
                                val px = x(f)
                                val py = y(v).coerceIn(0f, size.height)
                                if (!started) {
                                    linePath.moveTo(px, py)
                                    if (fillUnder) areaPath.moveTo(px, py)
                                    firstX = px
                                    started = true
                                } else {
                                    linePath.lineTo(px, py)
                                    if (fillUnder) areaPath.lineTo(px, py)
                                }
                                lastX = px
                            }
                            if (fillUnder && started) {
                                val baselineY = zeroY.coerceIn(0f, size.height)
                                areaPath.lineTo(lastX, baselineY)
                                areaPath.lineTo(firstX, baselineY)
                                areaPath.close()
                                drawPath(areaPath, brush = fillBrush)
                            }
                            drawPath(linePath, color, style = stroke)
                        }

                        series?.let { (raw, target, corrected) ->
                            val freqs = measurement!!.frequencies
                            drawSeries(freqs, raw, rawColor, rawStroke)
                            drawSeries(freqs, target, targetColor, targetStroke)
                            drawSeries(freqs, corrected, resultColor, resultStroke)
                        }
                        drawSeries(curveGrid, eqCurve, eqColor, eqStroke, fillUnder = true)
                    }
                },
        ) {
            val label = stringResource(R.string.autoeq_graph_label)
            val description = cursorReading(cursor.floatValue, state.settings)
            Canvas(
                Modifier
                    .matchParentSize()
                    .semantics {
                        contentDescription = label
                        stateDescription = description
                        progressBarRangeInfo = ProgressBarRangeInfo(cursor.floatValue, 0f..1f)
                        setProgress {
                            cursor.floatValue = it.coerceIn(0f, 1f)
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { cursor.floatValue = (it.x / size.width).coerceIn(0f, 1f) }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            cursor.floatValue = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                    },
            ) {
                val (top, bottom) = yBounds
                val px = cursor.floatValue * size.width
                val db = PeqMath.filtersDb(state.settings.filters, cursorHz(cursor.floatValue))
                val py = ((top - db) / (top - bottom)).toFloat().coerceIn(0f, 1f) * size.height
                drawLine(eqColor.copy(alpha = .65f), Offset(px, 0f), Offset(px, size.height), 1.dp.toPx())
                drawCircle(eqColor.copy(alpha = .2f), 10.dp.toPx(), Offset(px, py))
                drawCircle(eqColor, 4.dp.toPx(), Offset(px, py))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Legend(stringResource(R.string.autoeq_legend_eq), eqColor)
        if (series != null) {
            Legend(stringResource(R.string.autoeq_legend_raw), rawColor)
            Legend(stringResource(R.string.autoeq_legend_target), targetColor)
            Legend(stringResource(R.string.autoeq_legend_result), resultColor)
        }
    }
    Text(
        stringResource(R.string.autoeq_graph_hint),
        style = MaterialTheme.typography.bodySmall,
        color = axisColor,
        modifier = Modifier.padding(top = 6.dp),
    )
}

internal fun cursorHz(fraction: Float) = 20.0 * 1000.0.pow(fraction.coerceIn(0f, 1f).toDouble())

private fun cursorReading(fraction: Float, settings: PeqSettings): String {
    val hz = cursorHz(fraction)
    return formatHz(hz) + "   %+.1f dB".format(Locale.ROOT, PeqMath.filtersDb(settings.filters, hz))
}

@Composable
private fun ChartReadout(fraction: Float, settings: PeqSettings, tint: Color) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            cursorReading(fraction, settings),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = tint,
        )
        Text(
            stringResource(R.string.autoeq_preamp) + "  %+.1f dB".format(Locale.ROOT, settings.preampDb),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun Legend(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

private fun interpolate(grid: DoubleArray, values: List<Double>, f: Double): Double {
    if (values.isEmpty()) return 0.0
    if (f <= grid.first()) return values.first()
    if (f >= grid.last()) return values.last()
    val position = ln(f / grid.first()) / ln(2.0) * 12.0
    val i = position.toInt().coerceIn(0, values.size - 2)
    val t = position - i
    return values[i] + (values[i + 1] - values[i]) * t
}

@Composable
private fun SearchSheet(viewModel: AutoEqViewModel, onDismiss: () -> Unit) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val factor by viewModel.formFactor.collectAsStateWithLifecycle()
    val profile by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val indexState by viewModel.indexState.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadIndex() }
    LaunchedEffect(query, factor) { listState.scrollToItem(0) }

    com.neonsong.app.ui.common.NeonPopupCardSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 6.dp)) {
            Text(stringResource(R.string.autoeq_search_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Filled.Close, stringResource(R.string.settings_search_clear))
                        }
                    }
                },
                placeholder = { Text(stringResource(R.string.autoeq_search_hint)) },
                singleLine = true,
                shape = SquircleShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (type in listOf(null, FormFactor.IN_EAR, FormFactor.OVER_EAR)) {
                    val label = when (type) {
                        FormFactor.IN_EAR -> R.string.autoeq_in_ear
                        FormFactor.OVER_EAR -> R.string.autoeq_over_ear
                        null -> R.string.autoeq_all
                    }
                    LiquidGlassFilterChip(
                        selected = type == factor,
                        onClick = { viewModel.setFormFactor(type) },
                        label = { Text(stringResource(label)) },
                        accentTint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            when (indexState) {
                AutoEqViewModel.IndexState.LOADING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.autoeq_search_loading), style = MaterialTheme.typography.bodySmall)
                }
                AutoEqViewModel.IndexState.ERROR -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.autoeq_search_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.loadIndex(force = true) }) { Text(stringResource(R.string.autoeq_retry)) }
                }
                else -> Unit
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (results.isNotEmpty()) {
                Text(
                    stringResource(if (query.isBlank()) R.string.autoeq_browse else R.string.autoeq_matches),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).weight(1f, fill = false),
                    state = listState,
                ) {
                    items(results, key = { it.encodedPath }) { entry ->
                        val current = profile.entry?.encodedPath == entry.encodedPath
                        val scheme = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (current) scheme.primary.copy(alpha = .10f) else Color.Transparent, FilterCardShape)
                                .clickable(enabled = !busy) { viewModel.select(entry, onDone = onDismiss) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(38.dp).background(scheme.primary.copy(alpha = .12f), SquircleShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Headphones, null, Modifier.size(21.dp), tint = scheme.primary)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                            Icon(
                                if (current) Icons.Filled.Check else Icons.Filled.ChevronRight,
                                contentDescription = null,
                                tint = if (current) scheme.primary else scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (results.isEmpty() && indexState == AutoEqViewModel.IndexState.READY) {
                Text(
                    stringResource(R.string.autoeq_search_empty),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
