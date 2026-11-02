package com.ivory.magicgardenspatial.domain.surface

import org.junit.Assert.*
import org.junit.Test

class PlaneCoverageAuditTest {
    private fun fact(id:String="plane",label:String="FLOOR",orientation:String="HORIZONTAL_UPWARD",width:Float=2f)=
        RawPlaneFact(id,label,orientation,width,2f,4,6)
    @Test fun explanationMatchesExistingSafetyPolicyWithoutChangingIt() {
        val base=SurfaceFixtures.floor()
        for(label in listOf("FLOOR","TABLE","UNKNOWN","CABINET","BED","CHAIR","WALL","CEILING")) {
            for(orientation in SurfaceOrientation.values()) {
                for(plane in listOf(base,SurfaceFixtures.wall())) {
                    val candidate=plane.copy(label=label,orientation=orientation)
                    val diagnosis=PlaneCoverageRules.assess(candidate)
                    assertEquals(candidate.kind(),diagnosis.kind)
                    assertEquals(candidate.kind()==SurfaceKind.Support,diagnosis.supportReasons.isEmpty())
                    assertEquals(candidate.kind()==SurfaceKind.Wall,diagnosis.wallReasons.isEmpty())
                }
            }
        }
    }
    @Test fun unknownUpwardAcceptedButCabinetBedAndChairTopsArePolicyRejected() {
        val plane=SurfaceFixtures.floor()
        assertTrue(PlaneCoverageRules.assess(plane.copy(label="UNKNOWN")).supportReasons.isEmpty())
        for(label in listOf("CABINET","BED","CHAIR")) {
            assertEquals(listOf("support_semantic_not_whitelisted"),PlaneCoverageRules.assess(plane.copy(label=label)).supportReasons)
        }
    }
    @Test fun geometryAndOrientationReasonsAreExplicit() {
        val plane=SurfaceFixtures.floor()
        assertTrue("orientation_not_upward" in PlaneCoverageRules.assess(plane.copy(orientation=SurfaceOrientation.Down)).supportReasons)
        assertTrue("horizontal_tilt_over_policy" in PlaneCoverageRules.assess(plane.copy(vertices=plane.vertices.map { it.copy(y=it.x*0.1f) })).supportReasons)
        assertTrue("nonplanar_over_15mm" in PlaneCoverageRules.assess(plane.copy(vertices=plane.vertices.mapIndexed { i,p -> if(i==3) p.copy(y=0.1f) else p })).supportReasons)
        assertEquals(listOf("invalid_or_degenerate_geometry"),PlaneCoverageRules.assess(plane.copy(indices=listOf(0,0,0))).supportReasons)
    }
    @Test fun rawUpdatesDoNotInflateInventoryAndRemovalClearsClassification() {
        val audit=PlaneCoverageAudit()
        assertTrue(audit.raw("ADDED",fact()))
        assertFalse(audit.raw("UPDATED",fact()))
        assertTrue(audit.raw("UPDATED",fact(width=3f)))
        audit.classified(SurfaceFixtures.floor(id="plane"))
        assertTrue(audit.summary().contains("rawObserved=1")); assertTrue(audit.summary().contains("supportEligible=1"))
        audit.raw("REMOVED",fact(width=3f))
        assertTrue(audit.summary().contains("rawObserved=0")); assertTrue(audit.summary().contains("classified=0"))
        assertTrue(audit.summary().contains("REMOVED=1"))
    }
    @Test fun rawMeshFailuresRemainVisibleInsteadOfPretendingSourceWasMissing() {
        val audit=PlaneCoverageAudit()
        audit.raw("ADDED",fact()); audit.classified(SurfaceFixtures.floor(id="plane"))
        audit.failure("mesh_IllegalStateException")
        assertTrue(audit.summary().contains("rawObserved=1"))
        assertTrue(audit.summary().contains("mesh_IllegalStateException=1"))
        audit.reset(); assertTrue(audit.summary().contains("uniqueSeen=0"))
    }
}
