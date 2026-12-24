/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jamesellette.trailmaster.core.data.sensors.AndroidSensorCalibrationStore
import com.jamesellette.trailmaster.core.model.LevelReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SensorCalibrationStoreTest {
    @Test fun levelReferencePersistsAndResetDoesNotTouchHorizons() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("sensor-tool-calibration", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("horizons", Context.MODE_PRIVATE).edit().putFloat("heading", 7f).commit()
        val store = AndroidSensorCalibrationStore(context)
        store.setLevel(LevelReference(2.0, -3.0, true))
        val reopened = AndroidSensorCalibrationStore(context)
        assertEquals(2.0, reopened.level.value.xDegrees, 0.01)
        assertEquals(-3.0, reopened.level.value.yDegrees, 0.01)
        assertTrue(reopened.level.value.isSet)
        reopened.resetLevel()
        assertFalse(AndroidSensorCalibrationStore(context).level.value.isSet)
        assertEquals(7f, context.getSharedPreferences("horizons", Context.MODE_PRIVATE).getFloat("heading", 0f), 0f)
    }
}
