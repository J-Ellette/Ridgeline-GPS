/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.MarkerWaterOffer
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.WaterDraft
import com.jamesellette.trailmaster.core.model.WaterProblem
import com.jamesellette.trailmaster.core.model.WaterReport
import com.jamesellette.trailmaster.core.model.WaterReports
import com.jamesellette.trailmaster.core.model.WaterStatus
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.feature.account.AccountErrorCard
import com.jamesellette.trailmaster.feature.account.SignInPanel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val WATER_SECTION_TAG = "water_section"
const val WATER_FORM_TAG = "water_form"
const val WATER_OFFER_TAG = "water_marker_offer"

data class WaterUiState(
    val available: Boolean,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val problems: List<WaterProblem> = emptyList(),
    val error: LocatorException.Reason? = null,
    val sent: Boolean = false,
)

/**
 * Community water reports (Session 23F): the reports on a source for its sheet, reporting one, and the
 * Water dry markers from a hike that can become reports.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WaterViewModel @Inject constructor(
    private val reports: WaterReportRepository,
    private val accounts: AccountRepository,
    private val pois: PoiRepository,
    private val recordings: RecordingRepository,
    private val clock: Clock,
) : ViewModel() {
    private val transient = MutableStateFlow(WaterUiState(reports.available))
    private val source = MutableStateFlow<Poi?>(null)
    private val recordingId = MutableStateFlow<Long?>(null)

    val state: StateFlow<WaterUiState> = combine(accounts.account, transient) { a, t -> t.copy(signedIn = a != null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WaterUiState(reports.available, accounts.account.value != null))

    /** The current reports on the shown source, newest seen first. */
    val forSource: StateFlow<List<WaterReport>> = source.flatMapLatest { poi ->
        if (poi == null) flowOf(emptyList()) else reports.reports(around(poi)).map { WaterReports.forSource(poi, it, clock.instant()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Water dry markers from the shown hike that sit by a mapped source and haven't been offered yet. */
    val offers: StateFlow<List<MarkerWaterOffer>> = recordingId.flatMapLatest { id ->
        if (id == null) return@flatMapLatest flowOf(emptyList())
        recordings.observeMarkers(id).flatMapLatest { markers ->
            val dry = markers.filter { it.kind == com.jamesellette.trailmaster.core.model.MarkerKind.WATER_DRY }
            val box = BoundingBox.of(dry.map { it.point }) ?: return@flatMapLatest flowOf(emptyList())
            val pad = 0.002
            combine(
                pois.poisInArea(BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad), WaterReports.SOURCES),
                reports.offeredMarkers(),
            ) { sources, offered -> WaterReports.markerOffers(dry, sources, offered, clock.instant()) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun show(poi: Poi) {
        source.value = poi
        viewModelScope.launch { runCatching { reports.refreshArea(around(poi)) } }
    }

    fun showRecording(id: Long) {
        recordingId.value = id
    }

    fun report(draft: WaterDraft) {
        val problems = WaterReports.problems(draft, clock.instant())
        if (problems.isNotEmpty()) {
            transient.update { it.copy(problems = problems) }
            return
        }
        run {
            reports.report(draft)
            transient.update { it.copy(sent = true) }
        }
    }

    /** "Not now" on a marker offer. */
    fun decline(markerId: Long) {
        viewModelScope.launch { reports.markOffered(markerId) }
    }

    fun flag(id: String) = run { reports.flag(id, com.jamesellette.trailmaster.core.integration.locator.HazardFlag.WRONG) }

    fun takeDown(id: String) = run { reports.takeDown(id) }

    fun edited() = transient.update { it.copy(problems = emptyList(), error = null) }

    fun formClosed() = transient.update { it.copy(sent = false, problems = emptyList(), error = null) }

    fun dismissError() = transient.update { it.copy(error = null) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            transient.update { it.copy(busy = true, error = null, problems = emptyList()) }
            try {
                block()
            } catch (e: LocatorException) {
                transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }

    private fun around(poi: Poi): BoundingBox {
        val pad = 0.002 // about 200 m
        return BoundingBox(poi.point.latitude - pad, poi.point.longitude - pad, poi.point.latitude + pad, poi.point.longitude + pad)
    }
}

fun waterLabel(status: WaterStatus): Int = when (status) {
    WaterStatus.FLOWING -> R.string.water_flowing
    WaterStatus.LOW -> R.string.water_low
    WaterStatus.DRY -> R.string.water_dry
}

private fun waterColor(status: WaterStatus): Color = when (status) {
    WaterStatus.FLOWING -> Color(0xFF1E88E5)
    WaterStatus.LOW -> Color(0xFFF9A825)
    WaterStatus.DRY -> Color(0xFFB71C1C)
}

/** "Dry · 3 days ago": a source's latest report, for lists along a trail or stage. */
@Composable
fun WaterBadge(report: WaterReport, modifier: Modifier = Modifier) {
    val now = rememberNow()
    val color = waterColor(report.status)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        androidx.compose.foundation.layout.Box(Modifier.size(10.dp).background(color, RoundedCornerShape(50)))
        Text(
            stringResource(R.string.water_badge, stringResource(waterLabel(report.status)), ago(report.observedAt, now)),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (report.status == WaterStatus.FLOWING) MaterialTheme.colorScheme.onSurfaceVariant else color,
        )
    }
}

/** The water reports section of a spring's or tap's sheet. */
@Composable
internal fun WaterSection(poi: Poi, viewModel: WaterViewModel = hiltViewModel()) {
    LaunchedEffect(poi.id) { viewModel.show(poi) }
    val reports by viewModel.forSource.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val now = rememberNow()
    var reporting by remember { mutableStateOf(false) }
    var flagging by remember { mutableStateOf<String?>(null) }
    if (reporting) WaterReportSheet(poi, viewModel, onDismiss = { reporting = false })
    Column(Modifier.testTag(WATER_SECTION_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.water_title), style = MaterialTheme.typography.titleSmall)
        if (reports.isEmpty()) {
            Text(stringResource(R.string.water_none, WaterReports.AGE_OUT.toDays()), style = MaterialTheme.typography.bodyMedium)
        }
        reports.take(4).forEach { r ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    WaterBadge(r, Modifier.weight(1f))
                    when {
                        r.mine -> TextButton(onClick = { viewModel.takeDown(r.id) }, enabled = !state.busy) { Text(stringResource(R.string.water_take_down)) }
                        state.signedIn -> TextButton(onClick = { flagging = r.id }, enabled = !state.busy) { Text(stringResource(R.string.water_flag)) }
                    }
                }
                if (r.note.isNotBlank()) Text(r.note, style = MaterialTheme.typography.bodyMedium)
                if (r.observedAt.isBefore(r.reportedAt.minusSeconds(3 * 3600))) {
                    Text(stringResource(R.string.water_seen_earlier, ago(r.reportedAt, now)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!r.synced) Text(stringResource(R.string.water_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
        if (state.available) OutlinedButton(onClick = { reporting = true }) { Text(stringResource(R.string.water_report)) }
        Text(stringResource(R.string.water_disclaimer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    flagging?.let { id ->
        AlertDialog(
            onDismissRequest = { flagging = null },
            title = { Text(stringResource(R.string.water_flag_title)) },
            text = { Text(stringResource(R.string.water_flag_body)) },
            confirmButton = { TextButton(onClick = { viewModel.flag(id); flagging = null }) { Text(stringResource(R.string.water_flag)) } },
            dismissButton = { TextButton(onClick = { flagging = null }) { Text(stringResource(R.string.hazard_cancel)) } },
        )
    }
}

/** The form: flowing, low or dry, and a note. [seenAt] and [markerId] come from a field marker. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WaterReportSheet(
    poi: Poi,
    viewModel: WaterViewModel,
    onDismiss: () -> Unit,
    seenAt: Instant? = null,
    markerId: Long? = null,
    initial: WaterStatus? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close = {
        viewModel.formClosed()
        onDismiss()
    }
    TrailMasterBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).testTag(WATER_FORM_TAG),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            val name = poi.name.ifBlank { stringResource(poi.category.label) }
            if (state.sent) {
                Text(stringResource(R.string.water_sent_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.water_sent), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = close) { Text(stringResource(R.string.hazard_done)) }
                return@Column
            }
            Text(stringResource(R.string.water_report_title, name), style = MaterialTheme.typography.titleLarge)
            if (!state.signedIn) {
                Text(stringResource(R.string.water_sign_in), style = MaterialTheme.typography.bodyMedium)
                SignInPanel()
                return@Column
            }
            var status by rememberSaveable { mutableStateOf(initial) }
            var note by rememberSaveable { mutableStateOf("") }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                WaterStatus.entries.forEach { s ->
                    FilterChip(selected = status == s, onClick = { status = s; viewModel.edited() }, label = { Text(stringResource(waterLabel(s))) })
                }
            }
            if (WaterProblem.NO_STATUS in state.problems) Text(stringResource(R.string.water_problem_status), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (WaterProblem.TOO_OLD in state.problems) Text(stringResource(R.string.water_problem_old), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (seenAt != null) {
                val now = rememberNow()
                Text(stringResource(R.string.water_seen_at, ago(seenAt, now)), style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(WaterReports.MAX_NOTE); viewModel.edited() },
                label = { Text(stringResource(R.string.water_note)) },
                minLines = 2,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !state.busy, onClick = {
                    viewModel.report(WaterDraft(poi, status, note, seenAt ?: Instant.now(), markerId))
                }) { Text(stringResource(R.string.water_send)) }
                TextButton(onClick = close) { Text(stringResource(R.string.hazard_cancel)) }
                if (state.busy) CircularProgressIndicator(Modifier.size(24.dp))
            }
            Text(stringResource(R.string.water_public), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * After a hike (Session 23F): Water dry markers dropped by a mapped spring or tap, each offered once as a
 * report that keeps the marker's time. Nothing goes up unless the hiker says yes.
 */
@Composable
fun MarkerWaterOffers(recordingId: Long, modifier: Modifier = Modifier, viewModel: WaterViewModel = hiltViewModel()) {
    LaunchedEffect(recordingId) { viewModel.showRecording(recordingId) }
    val offers by viewModel.offers.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var sharing by remember { mutableStateOf<MarkerWaterOffer?>(null) }
    sharing?.let { o ->
        WaterReportSheet(o.poi, viewModel, onDismiss = { sharing = null }, seenAt = o.marker.time, markerId = o.marker.id, initial = WaterStatus.DRY)
    }
    if (offers.isEmpty() || !state.available) return
    val now = rememberNow()
    Card(
        modifier = modifier.fillMaxWidth().testTag(WATER_OFFER_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.water_offer_title), style = MaterialTheme.typography.titleMedium)
            offers.forEach { o ->
                val name = o.poi.name.ifBlank { stringResource(o.poi.category.label) }
                Text(stringResource(R.string.water_offer_row, name, ago(o.marker.time, now)), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Button(onClick = { sharing = o }) { Text(stringResource(R.string.water_offer_share)) }
                    TextButton(onClick = { viewModel.decline(o.marker.id) }) { Text(stringResource(R.string.water_offer_not_now)) }
                }
            }
            Text(stringResource(R.string.water_offer_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

