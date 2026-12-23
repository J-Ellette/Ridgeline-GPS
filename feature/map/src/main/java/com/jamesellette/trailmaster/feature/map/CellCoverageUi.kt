package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint
import com.jamesellette.trailmaster.core.model.CellCarriers
import com.jamesellette.trailmaster.core.model.CellCoverageOnLine
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

const val CELL_COVERAGE_TAG = "cell-coverage"

/** Shared by offline readiness and Live Locator: a gap is a carrier claim, never a signal promise. */
@Composable
fun CellCoverageNote(line: List<GeoPoint>, modifier: Modifier = Modifier) {
    if (line.size < 2) return
    val context = LocalContext.current
    val entry = remember(context) { EntryPointAccessors.fromApplication(context.applicationContext, TileNetworkEntryPoint::class.java) }
    val carrier by produceState<String?>(null, entry) {
        entry.preferences().preferences.map { it.mapLayers.carrier }.collect { value = it }
    }
    val result by produceState<CellCoverageOnLine?>(null, line, carrier) {
        value = null
        if (carrier != null) value = withContext(Dispatchers.IO) { entry.cellCoverage().along(line, carrier) }
    }
    val units = TrailTheme.units
    val name = CellCarriers.name(carrier)
    Column(modifier.testTag(CELL_COVERAGE_TAG)) {
        if (name == null) {
            Text(stringResource(R.string.cell_coverage_select), style = MaterialTheme.typography.bodySmall)
        } else if (result == null) {
            Text(stringResource(R.string.cell_coverage_loading), style = MaterialTheme.typography.bodySmall)
        } else {
            val r = result!!
            if (r.gapMeters > 0) {
                Text(stringResource(R.string.cell_coverage_gap, name, units.distance(r.gapMeters)), style = MaterialTheme.typography.bodySmall)
            } else if (r.known) {
                Text(stringResource(R.string.cell_coverage_no_gap, name), style = MaterialTheme.typography.bodySmall)
            }
            if (r.unknownMeters > 0) {
                Text(stringResource(R.string.cell_coverage_unknown, units.distance(r.unknownMeters)), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(stringResource(R.string.cell_coverage_disclaimer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
