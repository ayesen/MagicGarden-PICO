package com.ivory.magicgardenspatial

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.PlaneMeshGeometry
import com.ivory.magicgardenspatial.content.transform
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Native bounds/conversion regressions; isolated fixture entities never touch user plants/saves. */
@RunWith(AndroidJUnit4::class)
class PlaneMeshGeometryInstrumentedTest {
    private fun checkGeometry(vertices:List<Vector3>,rotation:Quat) {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        SystemClock.sleep(3000)
        inst.runOnMainSync {
            val mesh=PlaneMeshGeometry.create(vertices,listOf(0,1,2,0,2,3),"PlaneCoordinateRegression")
            val owner=Entity()
            try {
                owner.transform().setPosition(Vector3(2f,0.7f,-3f)).setQuaternion(rotation)
                val wire=ModelEntity(mesh,UnlitMaterial.create())
                owner.addChild(wire)
                val local=wire.getVisualBounds(owner,true,true)
                val resource=mesh.getBoundingBox()
                val expectedMin=Vector3(vertices.minOf { it.x },vertices.minOf { it.y },vertices.minOf { it.z })
                val expectedMax=Vector3(vertices.maxOf { it.x },vertices.maxOf { it.y },vertices.maxOf { it.z })
                fun equal(expected:Vector3,actual:Vector3) {
                    assertEquals(expected.x,actual.x,0.00001f)
                    assertEquals(expected.y,actual.y,0.00001f)
                    assertEquals(expected.z,actual.z,0.00001f)
                }
                equal(expectedMin,local.min); equal(expectedMax,local.max)
                equal(expectedMin,resource.min); equal(expectedMax,resource.max)
                for(v in vertices) equal(Vector3(2f,0.7f,-3f)+rotation.rotateVector(v),owner.convertPositionTo(v,null))
            } finally { owner.destroy() }
        }
    }
    @Test fun rawXZMeshPreservesAxesUnderYawedAnchorPose() = checkGeometry(listOf(
        Vector3(-2f,0f,-0.5f),Vector3(2f,0f,-0.5f),Vector3(2f,0f,0.5f),Vector3(-2f,0f,0.5f)),
        Quat(0f,0.70710677f,0f,0.70710677f))

    @Test fun rawYZMeshPreservesAxesUnderRotatedAnchorPose() = checkGeometry(listOf(
        Vector3(0f,-1f,-0.5f),Vector3(0f,1f,-0.5f),Vector3(0f,1f,0.5f),Vector3(0f,-1f,0.5f)),
        Quat(0f,0f,0.70710677f,0.70710677f))
}
