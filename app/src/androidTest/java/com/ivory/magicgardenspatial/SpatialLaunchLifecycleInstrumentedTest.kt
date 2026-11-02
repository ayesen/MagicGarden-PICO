package com.ivory.magicgardenspatial

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.ivory.magicgardenspatial.platform.LaunchActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android launch lifecycle test; does not simulate spatial/controller input. */
@RunWith(AndroidJUnit4::class)
class SpatialLaunchLifecycleInstrumentedTest {
    @Test fun repeatedLaunchReusesTheExistingSpatialActivity() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        val intent=Intent(app,LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        @Suppress("DEPRECATION")
        val info=app.packageManager.getActivityInfo(intent.component!!,0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK,info.launchMode)
        fun liveActivities(): List<android.app.Activity> {
            var activities=emptyList<android.app.Activity>()
            inst.runOnMainSync {
                activities=listOf(Stage.CREATED,Stage.STARTED,Stage.RESUMED,Stage.PAUSED,Stage.STOPPED)
                    .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }
                    .filterIsInstance<LaunchActivity>().distinct()
            }
            return activities
        }
        app.startActivity(intent); inst.waitForIdleSync(); SystemClock.sleep(1500)
        val original=liveActivities().single()
        repeat(3) {
            app.startActivity(intent); inst.waitForIdleSync(); SystemClock.sleep(500)
            val current=liveActivities()
            assertEquals("Relaunch created overlapping SpatialView/attachment owners",1,current.size)
            assertSame("Relaunch recreated the garden composition",original,current.single())
        }
    }
}
