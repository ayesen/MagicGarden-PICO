package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.data.repository.FileIvyRepository
import com.pico.spatial.core.container.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IvyPersistenceInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val app=context.applicationContext as SpatialApplication
    private fun await(message:String,test:()->Boolean) {
        val end=SystemClock.uptimeMillis()+150_000
        while(SystemClock.uptimeMillis()<end) {if(test()) return;SystemClock.sleep(75)}
        fail(message)
    }
    private fun main(test:()->Boolean):Boolean {var result=false;inst.runOnMainSync {result=test()};return result}
    internal fun click(text:String) {
        await("Native action $text") {main {
            fun node(n:SemanticsNode):Boolean {
                val label=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
                    text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
                if(label && n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled))
                    return n.config[SemanticsActions.OnClick].action?.invoke()==true
                return n.children.any(::node)
            }
            fun view(v:View):Boolean {
                if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                return v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))}
            }
            WindowInspector.getGlobalWindowViews().any(::view)
        }}
    }
    private fun session()=checkNotNull(RoomIvySession.current)
    internal fun full() {
        click("Enter Garden")
        await("Full Space walls and Ivy storage") {main {
            context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomIvySession.current?.let {
                it.savedStatus()?.ready==true && it.trackedWalls().isNotEmpty()}==true
        }}
        // Require stable complete detection before recording the strict simulated-room signature.
        SystemClock.sleep(2000)
    }
    internal fun openFullForProbe() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        full()
    }
    private fun expected(ids:List<Long>) {
        await("Restored native source IDs $ids") {main {session().retainedStrokeIds()==ids && session().completeStems()==ids.size} &&
            app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id}==ids}
        assertEquals(ids,app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id})
        assertNull(app.developerProfiles.services.value.ivy.state.value.error)
    }
    internal fun create(id:Long) {
        inst.runOnMainSync {
            val s=session();val wall=s.trackedWalls().values.maxBy {w->w.local.triangles().maxOf {(a,b,c)->(b-a).cross(c-a).length()}}
            val triangle=wall.local.triangles().maxBy {(a,b,c)->(b-a).cross(c-a).length()}
            val (a,b,c)=triangle
            val row=(id%12)*.025f
            val start=a*(.35f-row)+b*.30f+c*(.35f+row)
            val end=start+(b-a)*.06f
            val points=(0..100).map {start+(end-start)*(it/100f)}
            val path=IvyPath(id,wall.id,points,outwardNormal=wall.normal)
            assertNotNull(IvyStemGeometry.create(path,wall));assertTrue(s.drawing.restoreCompleted(path))
        }
        await("Completed stroke $id durable") {app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.any {it.path.id==id}}
    }
    internal fun erase(id:Long) {
        await("Mature source $id") {main {session().completeStems()>=session().retainedStrokeIds().size && id in session().retainedStrokeIds()}}
        var accepted=false
        inst.runOnMainSync {
            val s=session();val source=s.stemSources().first {it.path.id==id}
            val saved=app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.first {it.path.id==id}
            val point=saved.wall.pose.toStage(source.path.points[source.path.points.size/2])
            val wall=s.trackedWalls().values.first {it.contains(it.pose.toLocal(point))}
            s.enterErase()
            accepted=s.eraseEvent(771,wall.id,point,true,true,SystemClock.uptimeMillis())
            s.exit()
        }
        assertTrue("Existing native erase transition accepted",accepted)
        await("Erase is durable") {app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.none {it.path.id==id}}
    }
    private fun signature(s:IvySavedStroke):String {
        val plan=IvyLeafPlan.create(IvyStemGeometry.create(s.path,s.wall)!!.source)
        return MessageDigest.getInstance("SHA-256").digest((s.path.toString()+plan.toString()).toByteArray()).joinToString("") {"%02x".format(it)}
    }
    internal fun mature(ids:List<Long>) {
        await("All restored source clocks and foliage mature $ids") {main {
            session().retainedStrokeIds()==ids && session().completeStems()==ids.size &&
                session().visibleStrokeIds().toSet()==ids.toSet() &&
                ids.all {session().strokePhases()[it]==IvyStrokePhase.MATURE} &&
                session().leafStats().let {it.first && it.second>0 && it.second==it.third}
        }}
        assertTrue(app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id}.containsAll(ids))
        assertNull(app.developerProfiles.services.value.ivy.state.value.error)
    }
    internal fun reverse(id:Long,action:()->Unit) {
        var rings=0;var scales=emptyMap<String,Float>()
        inst.runOnMainSync {rings=session().strokeRings().getValue(id);scales=session().strokeScales(id)}
        action()
        await("Restored victim $id remains visible during reverse growth") {main {
            session().strokePhases()[id]==IvyStrokePhase.RETRACTING && id in session().visibleStrokeIds() &&
                (session().strokeRings().getValue(id)<rings || session().strokeScales(id).any {it.value<(scales[it.key] ?: 0f)})
        }}
        android.util.Log.i("MagicGardenQa","IVY_P0_REVERSE_OBSERVED id=$id fifo=${session().retainedStrokeIds()}")
        await("Reverse cleanup $id completes") {main {id !in session().strokePhases()}}
    }
    @Test fun p0RestartProbe()=runBlocking {
        check(app.filesDir.name.startsWith("ui-qa-ivy-persistence-p0-"))
        val phase=InstrumentationRegistry.getArguments().getString("ivyPhase")!!.toInt()
        if(phase==1) {
            // The probe owns its precondition (capacity exactly 2) instead of reading it from the live profile.
            var serial=0
            while(app.productivityRewards.state.value.ivyCapacity<2) {
                val stage=checkNotNull(app.productivityRewards.state.value.currentStage)
                repeat(stage.requiredEnergy) {app.productivityRewards.accept(com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.TaskCompleted("p0-probe-${serial++}"))}
                assertTrue(app.productivityRewards.claimReward(stage.id) is com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted)
            }
        }
        openFullForProbe()
        val store=app.developerProfiles.services.value.ivy
        val reward=app.productivityRewards.state.value
        val rewardBytes=File(app.filesDir,"progression-v1.bin").readBytes()
        val capacity=IvyCapacityPolicy.resolve(reward,true).limit
        assertEquals(2,capacity)
        assertNull(com.ivory.magicgardenspatial.platform.DeveloperFeatures.ivyCapacityOverride)
        android.util.Log.i("MagicGardenQa","IVY_P0_LOADED phase=$phase pid=${android.os.Process.myPid()} count=${store.state.value.snapshot.strokes.size} ids=${store.state.value.snapshot.strokes.map {it.path.id}} capacity=$capacity")
        when(phase) {
            1 -> {
                assertTrue(store.state.value.snapshot.strokes.isEmpty())
                create(1);create(2);mature(listOf(1,2))
                File(app.filesDir,"p0-signatures.txt").writeText(store.state.value.snapshot.strokes.joinToString("\n",transform=::signature))
            }
            2 -> {
                mature(listOf(1,2))
                assertEquals(File(app.filesDir,"p0-signatures.txt").readText(),store.state.value.snapshot.strokes.joinToString("\n",transform=::signature))
                click("Back to Workspace");await("Shared") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE};full();mature(listOf(1,2))
                reverse(1) {create(3)};mature(listOf(2,3))
            }
            3 -> {
                mature(listOf(2,3));reverse(2) {erase(2)};mature(listOf(3))
                create(4);mature(listOf(3,4))
            }
            4 -> {
                mature(listOf(3,4))
                val playerBytes=File(app.filesDir,FileIvyRepository.NAME).readBytes()
                app.developerProfiles.perform(DeveloperAction.CreateTest,app.developerProfiles.services.value.epoch)
                await("Test profile restore") {main {session().savedStatus()===app.developerProfiles.services.value.ivy.state.value && session().retainedStrokeIds()==listOf(3L,4L)}}
                mature(listOf(3,4));reverse(3) {erase(3)}
                assertArrayEquals(playerBytes,File(app.filesDir,FileIvyRepository.NAME).readBytes())
                app.developerProfiles.perform(DeveloperAction.ReturnPlayer,app.developerProfiles.services.value.epoch)
                mature(listOf(3,4))
                val active=app.developerProfiles.services.value.ivy
                val old=active.state.value.snapshot.strokes.last()
                active.accept(old.copy(path=old.path.copy(id=5),order=5,session="unknown",emulatorScene=null,
                    anchorId=java.util.UUID.randomUUID().toString(),anchorPose=old.wall.pose)).await()
                // Admission of unknown data never prunes the complete source snapshot.
                active.flush();assertEquals(listOf(3L,4L,5L),active.state.value.snapshot.strokes.map {it.path.id})
            }
            5 -> {
                await("Unknown reference remains saved and unresolved, older record parked") {main {
                    session().retainedStrokeIds()==listOf(4L) && session().state.value.status.contains("1 unresolved, 1 parked")
                }}
                assertEquals(listOf(3L,4L,5L),store.state.value.snapshot.strokes.map {it.path.id})
                click("Back to Workspace");await("Shared") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE};full()
                await("Unknown remains preserved across re-entry") {main {session().retainedStrokeIds()==listOf(4L)}}
            }
            6 -> {
                await("Second process does not overwrite unresolved snapshot") {main {session().retainedStrokeIds()==listOf(4L)}}
                assertEquals(listOf(3L,4L,5L),store.state.value.snapshot.strokes.map {it.path.id})
                create(6);mature(listOf(4,6))
                assertEquals(listOf(3L,4L,5L,6L),store.state.value.snapshot.strokes.map {it.path.id})
            }
            7,8 -> {
                val before=File(app.filesDir,FileIvyRepository.NAME).readBytes()
                await("Over-capacity snapshot keeps unknown source across another process") {main {
                    session().retainedStrokeIds()==listOf(6L) && session().state.value.status.contains("1 unresolved, 2 parked")
                }}
                assertEquals(listOf(3L,4L,5L,6L),store.state.value.snapshot.strokes.map {it.path.id})
                store.flush();assertArrayEquals(before,File(app.filesDir,FileIvyRepository.NAME).readBytes())
            }
            else -> error("Unknown phase")
        }
        app.developerProfiles.services.value.ivy.flush()
        assertArrayEquals(rewardBytes,File(app.filesDir,"progression-v1.bin").readBytes())
        assertEquals(capacity,IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit)
        android.util.Log.i("MagicGardenQa","IVY_P0_PROBE_PASS phase=$phase pid=${android.os.Process.myPid()} count=${app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.size} ids=${app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id}} fifo=${session().retainedStrokeIds()} capacity=$capacity controllerNotSimulated=true")
        Unit
    }
    @Test fun separateProcessPersistenceProbe()=runBlocking {
        check(app.filesDir.name.startsWith("ui-qa-ivy-persistence-"))
        val phase=InstrumentationRegistry.getArguments().getString("ivyPhase")!!.toInt()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        full()
        val marker=File(app.filesDir,"ivy-probe-capacity.txt")
        val store=app.developerProfiles.services.value.ivy
        if(phase==1) {
            assertTrue(store.state.value.snapshot.strokes.isEmpty())
            val capacity=IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit
            marker.writeText(capacity.toString())
            for(id in 1L..capacity.toLong()) create(id)
            expected((1L..capacity.toLong()).toList())
            SystemClock.sleep(6000);store.flush()
            File(app.filesDir,"ivy-probe-signatures.txt").writeText(store.state.value.snapshot.strokes.joinToString("\n",transform=::signature))
        } else {
            val capacity=marker.readText().toInt()
            when(phase) {
                2 -> {
                    expected((1L..capacity.toLong()).toList())
                    assertEquals(File(app.filesDir,"ivy-probe-signatures.txt").readText(),store.state.value.snapshot.strokes.joinToString("\n",transform=::signature))
                    click("Back to Workspace");await("Shared") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE};full()
                    expected((1L..capacity.toLong()).toList());erase(1)
                }
                3 -> {
                    expected((2L..capacity.toLong()).toList())
                    create(capacity+1L);create(capacity+2L)
                    await("FIFO victim durably removed") {store.state.value.snapshot.strokes.map {it.path.id}==(3L..capacity+2L).toList()}
                    expected((3L..capacity+2L).toList())
                }
                4 -> {
                    val ids=(3L..capacity+2L).toList();expected(ids)
                    val playerBytes=FileIvyRepository(File(app.filesDir,FileIvyRepository.NAME)).file.readBytes()
                    app.developerProfiles.perform(DeveloperAction.CreateTest,app.developerProfiles.services.value.epoch)
                    await("Test generation bound") {main {session().savedStatus()===app.developerProfiles.services.value.ivy.state.value && session().retainedStrokeIds()==ids}}
                    erase(ids.first())
                    assertArrayEquals(playerBytes,File(app.filesDir,FileIvyRepository.NAME).readBytes())
                    app.developerProfiles.perform(DeveloperAction.ReturnPlayer,app.developerProfiles.services.value.epoch)
                    expected(ids)
                    val active=app.developerProfiles.services.value.ivy
                    val old=active.state.value.snapshot.strokes.last()
                    val unknown=old.copy(path=old.path.copy(id=active.state.value.snapshot.nextId),order=active.state.value.snapshot.nextId,
                        session="unknown-session",emulatorScene=null,anchorId=java.util.UUID.randomUUID().toString(),anchorPose=old.wall.pose)
                    active.accept(unknown).await()
                    click("Back to Workspace");await("Shared") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE};full()
                    await("Unknown anchor retained unresolved") {main {unknown.path.id !in session().retainedStrokeIds() && session().state.value.status.contains("unresolved")}}
                    assertTrue(active.state.value.snapshot.strokes.any {it.path.id==unknown.path.id})
                    assertEquals(capacity+1,active.state.value.snapshot.strokes.size)
                }
            }
        }
        app.developerProfiles.services.value.ivy.flush()
        android.util.Log.i("MagicGardenQa","IVY_PERSISTENCE_PROBE_PASS phase=$phase pid=${android.os.Process.myPid()} ids=${app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id}} controllerNotSimulated=true")
        Unit
    }
}
