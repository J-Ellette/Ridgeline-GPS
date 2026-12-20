package com.jamesellette.trailmaster

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.core.guardian.GuardianExercise
import com.jamesellette.trailmaster.core.guardian.GuardianNotifications
import java.time.Instant
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class GuardianExerciseTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun postsControlledHandsetExercise() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("guardianExercise") == "true")
        val expiry = args.getString("expiryMillis")?.toLongOrNull()?.let(Instant::ofEpochMilli)
            ?: Instant.ofEpochMilli((System.currentTimeMillis() / 60000 + 11) * 60000)
        assertTrue(expiry.isAfter(Instant.now()))
        val context = instrumentation.targetContext
        GuardianExercise.post(context, expiry)
        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = manager.activeNotifications.firstOrNull {
            it.tag == GuardianNotifications.CHANNEL && it.id == GuardianExercise.ID.hashCode()
        }?.notification
        assertNotNull(notification)
        val extras = requireNotNull(notification).extras
        assertEquals("Evacuation Immediate near you", extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(body.startsWith("Exercise agency\nExercise only\nPractice message\nTraining instruction\nExpires "))
        assertTrue(body.endsWith("\n\nGuardian isn't an official evacuation warning. Follow local authorities and emergency alerts."))
        assertTrue(body.contains("Expires "))
        Log.i("GuardianExercise", "title=${extras.getCharSequence(Notification.EXTRA_TITLE)}\n$body")
        if (Build.VERSION.SDK_INT >= 33) assertEquals(Notification.CATEGORY_ALARM, notification.category)
    }
}
