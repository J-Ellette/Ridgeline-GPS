package com.jamesellette.trailmaster.core.guardian

import android.content.Context
import com.jamesellette.trailmaster.core.model.GuardianNotice
import com.jamesellette.trailmaster.core.model.GuardianWarning
import com.jamesellette.trailmaster.core.model.UnitSystem
import java.time.Instant

object GuardianExercise {
    const val ID = "guardian-exercise-handset"

    fun post(context: Context, expires: Instant) {
        val report = GuardianWarning(ID, "Evacuation Immediate", "Exercise only", "Practice area", null,
            issuer = "Exercise agency", message = "Exercise only\nPractice message\nTraining instruction", expires = expires)
        val notice = GuardianNotice(report)
        GuardianNotifications.post(context, notice, GuardianText(context, UnitSystem.IMPERIAL, 25).notice(notice))
    }
}
