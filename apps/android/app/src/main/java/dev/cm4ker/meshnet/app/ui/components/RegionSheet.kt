package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.ThemeLook
import dev.cm4ker.meshnet.app.ui.theme.ommeshClassicSunken

/** Whose region the sheet sets: the one the radio keeps, or one channel's own. */
sealed class RegionTarget {
    data object Radio : RegionTarget()
    data class Channel(val index: Int) : RegionTarget()
}

private enum class ChannelRegionChoice { RADIO, NONE, OWN }

/**
 * 1-to-1 port of `apps/web/src/components/RegionSheet.tsx` styled with the exact tokens
 * of `apps/web/src/styles/{base,controls,rows,about,sheets,radio}.css`.
 * Picks a region by its name, typed or taken from what the repeaters nearby say they carry.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RegionSheet(
    snapshot: SessionSnapshot,
    target: RegionTarget,
    onSetRadioRegion: (String?) -> Unit,
    onSetChannelRegion: (Int, String?) -> Unit,
    onAskRegions: () -> Unit,
    onClearSurvey: () -> Unit,
    onSavedToRadio: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val online = snapshot.status == SessionStatus.READY
    val support = DomainHelpers.regionSupport(snapshot.deviceInfo)
    val radio = snapshot.floodRegion?.takeIf { it.isNotBlank() }
    val channel = (target as? RegionTarget.Channel)?.let { t ->
        snapshot.channels.find { it.index == t.index }
    }
    val current = when (target) {
        RegionTarget.Radio -> radio
        is RegionTarget.Channel -> channel?.secret?.lowercase()?.let { snapshot.channelRegions[it] }
    }

    var choice by remember(target) {
        mutableStateOf(
            when (current) {
                null -> ChannelRegionChoice.RADIO
                DomainHelpers.REGION_UNSCOPED -> ChannelRegionChoice.NONE
                else -> ChannelRegionChoice.OWN
            }
        )
    }
    var text by remember(target) {
        mutableStateOf(
            if (current != null && current != DomainHelpers.REGION_UNSCOPED) current else ""
        )
    }
    var inputFocused by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { onClearSurvey() }
    }

    val survey = snapshot.regionSurvey
    val busy = survey?.busy == true
    val completedSurvey = survey?.takeIf { it.phase == "done" }
    val surveyError = survey?.takeIf { it.phase == "error" }?.error
    val found = completedSurvey?.regions?.filter { it.name != DomainHelpers.REGION_UNSCOPED }.orEmpty()
    val unscoped = completedSurvey?.regions?.find { it.name == DomainHelpers.REGION_UNSCOPED }

    // A name a repeater gave goes as it was given: its key is worked out from it to the letter.
    val name = if (found.any { it.name == text }) text else DomainHelpers.regionName(text)
    val typed = text.trim().isNotEmpty()
    val invalid = typed && name == null
    val own = target is RegionTarget.Radio || choice == ChannelRegionChoice.OWN
    val next: String? = when (target) {
        RegionTarget.Radio -> if (typed) name else null
        is RegionTarget.Channel -> when (choice) {
            ChannelRegionChoice.RADIO -> null
            ChannelRegionChoice.NONE -> DomainHelpers.REGION_UNSCOPED
            ChannelRegionChoice.OWN -> name
        }
    }
    val ready = !(own && invalid) &&
        !(target is RegionTarget.Channel && choice == ChannelRegionChoice.OWN && name == null)
    // The radio's region is written to the radio; a channel's is kept here, and waits for no link.
    val canSave = ready && next != current && (online || target is RegionTarget.Channel)
    // Without a region of the radio's, a channel under the radio's goes without one too.
    val offerNone = target is RegionTarget.Channel && support.unscoped && radio != null

    fun pick(picked: String) {
        text = picked
        choice = ChannelRegionChoice.OWN
    }

    fun save() {
        if (!canSave) return
        when (target) {
            RegionTarget.Radio -> {
                onSetRadioRegion(next)
                onSavedToRadio()
                onDismiss()
            }
            is RegionTarget.Channel -> {
                onSetChannelRegion(target.index, next)
                onDismiss()
            }
        }
    }

    val sheetTitle = when (target) {
        RegionTarget.Radio -> i18n("radio.region.title")
        is RegionTarget.Channel -> i18n("radio.region.channelTitle")
    }

    // Measure the widest repeater count in the survey result so every row's count starts on the same vertical line.
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val baseTextStyle = LocalTextStyle.current
    val countTextStyle = remember(baseTextStyle) {
        baseTextStyle.merge(TextStyle(fontSize = 14.sp, fontFeatureSettings = "tnum"))
    }
    val countColumnWidth: Dp? = remember(found, unscoped, density, countTextStyle, lang) {
        if (found.isEmpty()) {
            null
        } else {
            val labels = buildList {
                found.forEach { add(OmmeshI18n.t("radio.region.repeaters", count = it.repeaters, lang = lang)) }
                if (unscoped != null) add(OmmeshI18n.t("radio.region.repeaters", count = unscoped.repeaters, lang = lang))
            }
            val maxPx = labels.maxOfOrNull { textMeasurer.measure(it, style = countTextStyle).size.width } ?: 0
            with(density) { maxPx.toDp() + 2.dp }
        }
    }

    val isClassic = c.look == ThemeLook.CLASSIC
    val sheetShape = c.sheetShape()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        shape = sheetShape,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp)
        ) {
            // Exact `.sheet-grab` (22dp box with 40x5dp pill) + `.sheet-title` (15sp SemiBold), no close button.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(5.dp)
                        .clip(c.shape(3.dp))
                        .background(c.borderStrong)
                )
            }
            Text(
                text = sheetTitle,
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            )

            if (target is RegionTarget.Channel) {
                SheetGroup {
                    RegionChoiceRow(
                        label = i18n("radio.region.asRadio"),
                        value = radio ?: i18n("radio.region.none"),
                        checked = choice == ChannelRegionChoice.RADIO,
                        onSelect = { choice = ChannelRegionChoice.RADIO }
                    )
                    if (offerNone) {
                        OmmeshRowDivider()
                        RegionChoiceRow(
                            label = i18n("radio.region.unscoped"),
                            hint = i18n("radio.region.unscopedHint"),
                            checked = choice == ChannelRegionChoice.NONE,
                            onSelect = { choice = ChannelRegionChoice.NONE }
                        )
                    }
                    OmmeshRowDivider()
                    RegionChoiceRow(
                        label = i18n("radio.region.own"),
                        checked = choice == ChannelRegionChoice.OWN,
                        onSelect = { choice = ChannelRegionChoice.OWN }
                    )
                }
            }

            if (own) {
                if (target is RegionTarget.Channel) {
                    Spacer(modifier = Modifier.height(16.dp))
                }
                SheetGroup(
                    note = i18n("radio.region.note")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = i18n("radio.region.name"),
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        val borderColor = when {
                            invalid -> c.danger
                            inputFocused -> c.accent
                            else -> c.borderStrong
                        }
                        val borderWidth = when {
                            inputFocused -> 2.dp
                            invalid -> 1.5.dp
                            else -> 1.dp
                        }
                        val fieldShape = c.shape(4.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 34.dp)
                                .clip(fieldShape)
                                .background(if (isClassic) c.elevated else c.bg)
                                .let { m ->
                                    if (isClassic) {
                                        m.ommeshClassicSunken(c).let {
                                            if (invalid || inputFocused) it.border(borderWidth, borderColor, fieldShape) else it
                                        }
                                    } else {
                                        m.border(borderWidth, borderColor, fieldShape)
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = text,
                                onValueChange = { raw ->
                                    if (raw.length <= 31) pick(raw)
                                },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(
                                    color = c.text,
                                    fontSize = 15.sp
                                ),
                                cursorBrush = SolidColor(c.accent),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { if (canSave) save() }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { inputFocused = it.isFocused }
                            )
                        }
                        if (invalid) {
                            Text(
                                text = i18n("radio.region.invalid"),
                                color = c.danger,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }

                    OmmeshRowDivider()

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        // Exact `.button.sm` + `.button.busy`: `heightIn(min = 26.dp)`, Classic raised bevel, fixed width while spinning.
                        OmmeshButton(
                            onClick = onAskRegions,
                            variant = OmmeshButtonVariant.DEFAULT,
                            size = OmmeshButtonSize.SM,
                            enabled = online,
                            busy = busy
                        ) {
                            OmmeshIcon(OmmeshIcons.Repeater, tint = c.text, size = 13.dp)
                            Text(
                                text = i18n("radio.region.ask"),
                                color = c.text,
                                fontSize = 12.sp
                            )
                        }

                        if (busy) {
                            val stepLabel = when (survey?.phase) {
                                "listening" -> i18n("radio.region.listening")
                                "asking" -> i18n("radio.region.asking", "done" to (survey.done + 1), "total" to survey.total)
                                else -> null
                            }
                            if (stepLabel != null) {
                                Text(
                                    text = stepLabel,
                                    color = c.textFaint,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        } else if (!surveyError.isNullOrBlank()) {
                            Text(
                                text = surveyError,
                                color = c.danger,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                if (completedSurvey != null) {
                    if (completedSurvey.answered == 0) {
                        val emptyText = if (completedSurvey.asked == 0) {
                            i18n("radio.region.nobodyNear")
                        } else {
                            i18n("radio.region.nobodyAnswered")
                        }
                        Text(
                            text = emptyText,
                            color = c.textFaint,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)
                        )
                    } else {
                        Spacer(modifier = Modifier.height(16.dp))
                        SheetGroup(
                            title = i18n("radio.region.found"),
                            note = if (found.isEmpty()) i18n("radio.region.noneFound") else null
                        ) {
                            found.forEachIndexed { idx, entry ->
                                if (idx > 0) OmmeshRowDivider()
                                RegionChoiceRow(
                                    label = entry.name,
                                    value = OmmeshI18n.t("radio.region.repeaters", count = entry.repeaters, lang = lang),
                                    valueColumnWidth = countColumnWidth,
                                    checked = text == entry.name,
                                    onSelect = { pick(entry.name) }
                                )
                            }
                            if (unscoped != null) {
                                if (found.isNotEmpty()) OmmeshRowDivider()
                                RegionInfoRow(
                                    label = i18n("radio.region.unscoped"),
                                    value = OmmeshI18n.t("radio.region.repeaters", count = unscoped.repeaters, lang = lang),
                                    valueColumnWidth = countColumnWidth,
                                    reserveCheckSlot = found.isNotEmpty()
                                )
                            }
                        }
                    }
                }
            }

            // Exact `.page-actions` (right-aligned `.button.primary.lg`, 40dp, 4dp radius).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                OmmeshButton(
                    onClick = { save() },
                    variant = OmmeshButtonVariant.PRIMARY,
                    size = OmmeshButtonSize.LG,
                    enabled = canSave
                ) {
                    Text(
                        text = i18n("radio.region.save"),
                        color = c.accentContrast,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

/**
 * Recessed `.group` inside `.sheet`: `10dp` rounded `c.bg` body without an outer border
 * (exact match to `.sheet .group-body` in `apps/web/src/styles/rows.css`).
 */
@Composable
private fun SheetGroup(
    title: String? = null,
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title.uppercase(),
                color = c.textFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.66.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(c.shape(10.dp))
                .background(c.bg),
            content = content
        )
        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                color = c.textFaint,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp)
            )
        }
    }
}

/**
 * Exact `ChoiceRow` (`.line.line-choice`) from `apps/web/src/ui/List.tsx` & `about.css`:
 * transparent background, regular label text, and an accent check mark at the right edge.
 */
@Composable
private fun RegionChoiceRow(
    label: String,
    value: String? = null,
    valueColumnWidth: Dp? = null,
    hint: String? = null,
    checked: Boolean,
    onSelect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = c.text,
                fontSize = 14.sp,
                lineHeight = 19.sp
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    color = c.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        if (!value.isNullOrBlank()) {
            if (valueColumnWidth != null) {
                Text(
                    text = value,
                    color = c.textMuted,
                    fontSize = 14.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.width(valueColumnWidth)
                )
            } else {
                Text(
                    text = value,
                    color = c.textMuted,
                    fontSize = 14.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 155.dp)
                )
            }
        }
        OmmeshIcon(
            imageVector = OmmeshIcons.Check,
            tint = c.accent,
            size = 16.dp,
            modifier = Modifier.alpha(if (checked) 1f else 0f)
        )
    }
}

/**
 * Exact `InfoRow` (`.line`) from `apps/web/src/ui/List.tsx` with optional alignment
 * to the ChoiceRows above it (shared left-aligned count column + trailing check slot).
 */
@Composable
private fun RegionInfoRow(
    label: String,
    value: String,
    valueColumnWidth: Dp? = null,
    reserveCheckSlot: Boolean
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = label,
            color = c.text,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            modifier = Modifier.weight(1f)
        )
        if (valueColumnWidth != null) {
            Text(
                text = value,
                color = c.textMuted,
                fontSize = 14.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Start,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(valueColumnWidth)
            )
        } else {
            Text(
                text = value,
                color = c.textMuted,
                fontSize = 14.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (reserveCheckSlot) {
            Spacer(modifier = Modifier.size(16.dp))
        }
    }
}
