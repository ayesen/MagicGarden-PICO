package com.ivory.magicgardenspatial

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.sense.world.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Copy active live profile read-only. All subsequent app writes go to a retained cache clone. */
class IvyP0LiveCopyRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val dir=File(context.cacheDir,"ui-qa-ivy-p0-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
            ?.forEach {it.copyTo(File(dir,it.name))}
        val profiles=DeveloperProfileFiles(context.filesDir)
        val active=profiles.directory(profiles.selected())
        DeveloperProfileFiles.names.forEach {name->File(active,name).takeIf {it.isFile}?.copyTo(File(dir,name),overwrite=true)}
        return dir
    }
}

class IvyP0RestartInstrumentedTest {
    @Test fun liveCopyRestoresEveryResolvableSelectedRecord()=runBlocking {
        val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
        val app=ctx.applicationContext as SpatialApplication
        check(app.filesDir.name.startsWith("ui-qa-ivy-p0-"))
        val source=File(app.filesDir,"ivy-strokes-v1.bin");val before=source.readBytes()
        IvyPersistenceInstrumentedTest().openFullForProbe()
        val store=app.developerProfiles.services.value.ivy;store.initialize()
        val selected=IvySpatialBinding.eligible(store.state.value.snapshot,IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit).map {it.path.id}
        val end=SystemClock.uptimeMillis()+150_000
        var restored=false
        while(SystemClock.uptimeMillis()<end && !restored) {
            inst.runOnMainSync {restored=RoomIvySession.current?.let {s ->s.retainedStrokeIds()==selected && s.completeStems()==selected.size}==true}
            SystemClock.sleep(50)
        }
        assertTrue("Every selected live source must restore: $selected",restored)
        store.flush();assertArrayEquals(before,source.readBytes())
        Log.i("MagicGardenQa","IVY_P0_LIVE_RESTORED ids=$selected saved=${store.state.value.snapshot.strokes.map {it.path.id}} pid=${android.os.Process.myPid()} sourceBytesUnchanged=true")
        Unit
    }
    @Test fun inspectLiveCopyBinding()=runBlocking {
        val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
        val app=ctx.applicationContext as SpatialApplication
        check(app.filesDir.name.startsWith("ui-qa-ivy-p0-"))
        // Reuse existing semantic Full entry, without making or erasing any source stroke.
        val helper=IvyPersistenceInstrumentedTest()
        helper.openFullForProbe()
        SystemClock.sleep(6000)
        val store=app.developerProfiles.services.value.ivy;store.initialize()
        for(s in store.state.value.snapshot.strokes) {
            val result=s.anchorId?.let {WorldTrackingManager.loadAnchor(arrayOf(UUID.fromString(it)))}
            val pose=(result as? WorldTrackingResult.Success)?.data?.firstOrNull()?.transform?.let {
                val p=it.position;val q=it.rotation.toQuat()
                IvyWallPose(SurfacePoint(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w))
            }
            inst.runOnMainSync {
                val walls=checkNotNull(RoomIvySession.current).trackedWalls()
                val digest=IvySpatialBinding.scene(walls.values)
                val bound=IvySpatialBinding.bind(s,walls,"diagnostic-new-process",digest,pose)
                Log.i("MagicGardenQa","IVY_P0_LIVE_RECORD id=${s.path.id} order=${s.order} anchor=${s.anchorId} load=$result pose=$pose savedPose=${s.anchorPose} sceneMatch=${digest==s.emulatorScene} currentScene=$digest reference=${bound?.reference} active=${RoomIvySession.current?.retainedStrokeIds()}")
            }
        }
        store.flush()
        Log.i("MagicGardenQa","IVY_P0_LIVE_PASS count=${store.state.value.snapshot.strokes.size} pid=${android.os.Process.myPid()}")
        Unit
    }
}
