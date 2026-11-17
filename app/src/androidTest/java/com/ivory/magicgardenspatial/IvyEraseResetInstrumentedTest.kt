package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.data.repository.*
import com.pico.spatial.core.container.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Every operation is confined to the existing cache-only seed/resume runners. */
class IvyEraseResetInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx=inst.targetContext
    private val app=ctx.applicationContext as SpatialApplication
    private val helper=IvyPersistenceInstrumentedTest()
    private fun await(label:String,condition:()->Boolean) {
        val end=SystemClock.uptimeMillis()+150_000
        while(SystemClock.uptimeMillis()<end) {if(condition()) return;SystemClock.sleep(50)}
        fail(label)
    }
    private fun main(block:()->Unit)=inst.runOnMainSync(block)
    private fun saved()=app.developerProfiles.services.value.ivy.state.value.snapshot.strokes.map {it.path.id}
    private fun session()=checkNotNull(RoomIvySession.current)
    private fun log(stage:String) {
        main {Log.i("MagicGardenQa","IVY_DELETE_PROBE stage=$stage pid=${android.os.Process.myPid()} profile=${app.developerProfiles.services.value.id} saved=${saved()} fifo=${session().retainedStrokeIds()} phases=${session().strokePhases()} status=${session().state.value.status}")}
    }
    private fun empty() {
        await("No saved/visible Ivy") {
            var okay=false
            main {okay=saved().isEmpty() && session().retainedStrokeIds().isEmpty() && session().visibleStrokeIds().isEmpty() && session().strokePhases().isEmpty()}
            okay
        }
    }
    private fun unlock() {
        var serial=0
        while(app.productivityRewards.state.value.ivyCapacity<3) {
            val stage=checkNotNull(app.productivityRewards.state.value.currentStage)
            repeat(stage.requiredEnergy) {app.productivityRewards.accept(ProductivityRewardEvent.TaskCompleted("delete-probe-${serial++}"))}
            assertTrue(app.productivityRewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
    }
    private fun roundTrip() {
        helper.click("Back to Workspace")
        await("Shared") {ctx.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        helper.full()
    }
    @Test fun separateProcessEraseClearAndResetProbe()=runBlocking {
        check(app.filesDir.name.startsWith("ui-qa-ivy-persistence-p0-"))
        val phase=InstrumentationRegistry.getArguments().getString("deletePhase")!!.toInt()
        if(phase==1) unlock()
        helper.openFullForProbe()
        when(phase) {
            1 -> {
                assertTrue(saved().isEmpty())
                helper.create(1);helper.create(2);helper.create(3);helper.mature(listOf(1,2,3))
                val store=app.developerProfiles.services.value.ivy
                val others=store.state.value.snapshot.strokes.filter {it.path.id!=2L}
                log("before-erase-2")
                helper.reverse(2) {helper.erase(2)};helper.mature(listOf(1,3))
                assertEquals(others,store.state.value.snapshot.strokes)
                store.remove(2).await();store.accept(others.first().copy(path=others.first().path.copy(id=2),order=2)).await()
                assertEquals(listOf(1L,3L),saved())
                val unknown=others.last().let {it.copy(path=it.path.copy(id=4),order=4,session="unknown-other-stage",emulatorScene=null,
                    anchorId=java.util.UUID.randomUUID().toString(),anchorPose=it.wall.pose)}
                store.accept(unknown).await();log("erased-2-unresolved-4-saved")
            }
            2 -> {
                helper.mature(listOf(1,3));assertEquals(listOf(1L,3L,4L),saved())
                log("restart-erased-2-absent")
                helper.reverse(1) {helper.erase(1)};helper.mature(listOf(3))
                assertEquals(listOf(3L,4L),saved())
                val controller=app.developerPanel
                main {controller.toggle();controller.section(true)};controller.refreshStorage()
                helper.click("Remove All Ivy")
                val prompt=checkNotNull(controller.state.value.confirmation)
                assertEquals(DeveloperAction.RemoveIvy,prompt.action)
                assertEquals(listOf(3L,4L),saved()) // Request alone is not destructive.
                main {
                    val s=session();s.enter()
                    val wall=s.trackedWalls().values.maxBy {w->w.local.triangles().maxOf {(a,b,c)->(b-a).cross(c-a).length()}}
                    val triangle=wall.local.triangles().maxBy {(a,b,c)->(b-a).cross(c-a).length()}
                    val center=triangle.reduce {a,b->a+b}*(1f/3f);val now=SystemClock.uptimeMillis()
                    s.nativeEvent(991,wall.id,wall.pose.toStage(center),false,false,now)
                    SystemClock.sleep(2) // DOWN must be newer than the hover packet; preserve the production freshness gate.
                    assertTrue(s.nativeEvent(991,wall.id,wall.pose.toStage(center),true,true,SystemClock.uptimeMillis()))
                    assertNotNull("Bulk clear also cancels a real native-input draft",s.drawing.active)
                }
                log("before-confirmed-remove-all")
                controller.confirm(prompt.token)
                assertTrue(controller.state.value.message!!.contains("completed"));empty()
                main {assertFalse(session().editing);assertNull(session().drawing.active)}
                val store=app.developerProfiles.services.value.ivy
                assertTrue(IvyClearService.verifyBackup(checkNotNull(store.clearBackup)))
                assertTrue(FileIvyRepository.decode(File(store.clearBackup,FileIvyRepository.NAME).readBytes()).strokes.map {it.path.id}.containsAll(listOf(3L,4L)))
                main {controller.close()};roundTrip();empty();log("remove-all-active-and-unresolved-zero")
            }
            3 -> {
                empty();log("restart-remove-all-stays-empty")
                val next=app.developerProfiles.services.value.ivy.state.value.snapshot.nextId
                assertTrue("Canceled pre-clear draft identity remains consumed",next>=6)
                val ids=listOf(next,next+1)
                helper.create(next);helper.create(next+1);helper.mature(ids)
                val player=File(app.filesDir,FileIvyRepository.NAME).readBytes()
                app.developerProfiles.perform(DeveloperAction.CreateTest,app.developerProfiles.services.value.epoch)
                helper.mature(ids)
                app.developerProfiles.perform(DeveloperAction.Tasks,app.developerProfiles.services.value.epoch)
                helper.mature(ids);log("reset-tasks-keeps-ivy")
                app.developerProfiles.perform(DeveloperAction.All,app.developerProfiles.services.value.epoch)
                empty();val now=app.developerProfiles.services.value
                assertTrue(now.tasks.state.value.tasks.isEmpty());assertEquals(0,now.rewards.state.value.ivyCapacity)
                assertEquals("0/1",com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState.from(now.rewards.state.value,null).progress)
                assertArrayEquals(player,File(app.filesDir,FileIvyRepository.NAME).readBytes())
                main {session().enter();assertFalse(session().drawing.planting)}
                log("reset-test-progress-zero")
            }
            4 -> {
                empty();val now=app.developerProfiles.services.value
                assertTrue(now.isTest);assertTrue(now.tasks.state.value.tasks.isEmpty());assertEquals(0,now.rewards.state.value.ivyCapacity)
                assertEquals("0/1",com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState.from(now.rewards.state.value,null).progress)
                main {session().enter();assertFalse(session().drawing.planting)}
                roundTrip();empty();roundTrip();empty();log("restart-and-transitions-reset-stays-zero")
            }
            else -> error("Invalid delete phase")
        }
        app.developerProfiles.services.value.ivy.flush()
        Log.i("MagicGardenQa","IVY_ERASE_RESET_PASS phase=$phase pid=${android.os.Process.myPid()}")
        Unit
    }
}
