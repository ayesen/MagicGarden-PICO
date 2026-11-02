package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class EditPotsUseCaseTest {
    private val a=FlowerpotData("00000000-0000-0000-0000-000000000001")
    private val b=FlowerpotData("00000000-0000-0000-0000-000000000002")
    @Test fun movingAndRemovingOnePotPreservesOther() {
        val edit=EditPotsUseCase(); val moved=PotTransform(position=PotVector(0.2f,0.1f,-0.2f))
        val result=edit.move(listOf(a,b),a.id,moved)
        assertEquals(moved,result[0].transform); assertEquals(b,result[1])
        assertEquals(listOf(b),edit.remove(result,a.id))
    }
    @Test fun addRejectsDuplicateIdAndPreservesOriginal() {
        val original=listOf(a)
        assertTrue(runCatching { EditPotsUseCase { a.id }.add(original,PotTransform()) }.isFailure)
        assertEquals(listOf(a),original)
    }
    @Test fun unknownMoveDoesNotChangeLayout() {
        assertEquals(listOf(a),EditPotsUseCase().move(listOf(a),b.id,PotTransform(position=PotVector(1f,0f,0f))))
    }
    @Test fun newIdsAreUnique() {
        val edit=EditPotsUseCase(); val first=edit.add(emptyList(),PotTransform())
        val two=edit.add(first,PotTransform())
        assertEquals(2,two.map { it.id }.toSet().size)
    }
}
