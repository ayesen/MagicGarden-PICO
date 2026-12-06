package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RewardTableTest {
    @get:Rule val dir=TemporaryFolder()
    private fun json():String = listOf(File("src/main/assets/config/magic-tree-rewards.json"),File("app/src/main/assets/config/magic-tree-rewards.json"))
        .first {it.exists()}.readText()
    private fun config(text:String=json())=RewardTableCodec().decode(text)
    /** The shipped table without the Mushroom Cluster stage: the two Ivy stages in a row, as these capacity tests need. */
    private fun ivyJson():String=json().replace(Regex("""\{\s*"id": "gift_mushroom_cluster".*?\]\s*\},\s*""",RegexOption.DOT_MATCHES_ALL),"")
        .also {check(it!=json() && "ivy_capacity_plus_one" in it)}
    private fun owner(c:PlantRewardConfiguration=config(),file:File?=null)=ProductivityRewards(c,file?.let {FileProgressionRepository(it,c)})
    private fun charge(o:ProductivityRewards,id:String)=o.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(o:ProductivityRewards)=o.claimReward(o.state.value.currentStage!!.id)
    private fun tutorial(o:ProductivityRewards) {charge(o,"tutorial-task");assertTrue(claim(o) is PlantRewardClaimResult.Granted)}
    private fun ivy(o:ProductivityRewards) {tutorial(o);charge(o,"ivy-a");charge(o,"ivy-b");assertTrue(claim(o) is PlantRewardClaimResult.Granted)}
    private fun finish(o:ProductivityRewards,prefix:String="work") {
        val required=o.state.value.bottle!!.requiredEnergy
        repeat(required) {charge(o,"$prefix-$it")};assertTrue(claim(o) is PlantRewardClaimResult.Granted)
    }
    private fun invalid(text:String) {assertThrows(Exception::class.java) {config(text)}}
    private fun table(stages:List<PlantRewardStage>)=PlantRewardConfiguration.fromRewardTable(stages)
    /** The two Ivy stages of the shipped table; these tests append their own stage after them. */
    private fun base()=config().stages.drop(1).filter {it.id in setOf("unlock_magic_ivy","ivy_capacity_plus_one")}

    @Test fun initialStateAndFixedTutorialAreNotControlledByJson() {
        val c=config();val o=owner(c)
        assertEquals(11,c.stages.size)
        assertSame(FixedTutorial.Pomodoro,c.stages.first())
        assertEquals(1,o.state.value.seedQuantities[PlantTypes.ToDoTree])
        assertTrue(MagicTreeDesign.isAvailable(MagicTreeDesign.MagicTree,o.state.value))
        assertFalse(o.state.value.tutorialCompleted)
        invalid(json().replace("unlock_magic_ivy","unlock_pomodoro"))
        invalid(json().replace("\"magic_ivy\"","\"pomodoro_plant\""))
    }

    @Test fun tutorialRequiresUniqueTodoNotFocusOrRestAndTransitionHasNoCarryover() {
        val file=File(dir.root,"progression");var o=owner(file=file)
        val session=ProductivityRewardEvent.SessionEnded("before",SessionType.Focus,EndReason.Completed)
        assertTrue(o.accept(session));assertEquals(0,o.state.value.bottle!!.energy)
        charge(o,"first");charge(o,"extra-while-full")
        assertTrue(o.state.value.bottle!!.awaitingRewardClaim)
        assertFalse(PlantTypes.PomodoroPlant in o.state.value.unlockedPlants)
        claim(o);o=owner(file=file)
        assertTrue(o.state.value.tutorialCompleted)
        assertEquals(0,o.state.value.bottle!!.energy);assertEquals(2,o.state.value.bottle!!.requiredEnergy)
        assertFalse(charge(o,"first"));assertFalse(charge(o,"extra-while-full"));assertFalse(o.accept(session))
        assertTrue(o.accept(session.copy(sessionId="after",type=SessionType.ShortBreak)))
        assertEquals(1,o.state.value.bottle!!.energy)
    }

    @Test fun externalSetTwoThenAddOneUpdatesLivePolicyWithoutAutomaticClaim() {
        val o=owner(config(ivyJson()));ivy(o)
        assertEquals(2,o.state.value.ivyCapacity)
        assertEquals(IvyCapacitySource.Progression,IvyCapacityPolicy.resolve(o.state.value,false).source)
        assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),o.state.value.unlockedFeatures)
        charge(o,"add-a");charge(o,"add-b");charge(o,"add-c")
        assertEquals(2,IvyCapacityPolicy.resolve(o.state.value,false).limit)
        val id=o.state.value.currentStage!!.id
        assertTrue(o.claimReward(id) is PlantRewardClaimResult.Granted)
        assertEquals(3,IvyCapacityPolicy.resolve(o.state.value,false).limit)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward(id))
        assertEquals(3,o.state.value.ivyCapacity)
    }

    @Test fun configurableWorkCountsAreNotHardcodedToLegacyStageTwo() {
        val c=config(json().replace(Regex("\"requiredWork\": \\d"),"\"requiredWork\": 5"))
        val o=owner(c);tutorial(o)
        assertEquals(5,o.state.value.bottle!!.requiredEnergy)
        repeat(4) {charge(o,"five-$it")};assertEquals(PlantRewardClaimResult.NotFull,claim(o))
        charge(o,"five-4");claim(o)
        assertEquals(5,o.state.value.bottle!!.requiredEnergy)
    }

    @Test fun quantitiesAndMultipleRewardsPersistExactlyOnce() {
        val c=table(base()+PlantRewardStage("seed_bundle",1,listOf(
            PlantReward.GrantSeeds(PlantTypes.MagicIvy,2),PlantReward.GrantSeeds(PlantTypes.ToDoTree,3),
            PlantReward.GrantSeeds(PlantTypes.MagicIvy,4))))
        val file=File(dir.root,"seeds");var o=owner(c,file);ivy(o);finish(o,"add");finish(o,"seeds")
        o=owner(c,file)
        assertEquals(6,o.state.value.seedQuantities[PlantTypes.MagicIvy])
        assertEquals(4,o.state.value.seedQuantities[PlantTypes.ToDoTree])
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward("seed_bundle"))
        assertEquals(6,owner(c,file).state.value.seedQuantities[PlantTypes.MagicIvy])
    }

    @Test fun editedClaimedStagesDoNotChangeHistoricalGrantsOrSeedQuantities() {
        val file=File(dir.root,"edited");val original=config(ivyJson())
        var o=owner(original,file);ivy(o)
        // Pending ADD 1 is pinned too; a designer changes both SET and ADD for future offers.
        val edited=config(ivyJson().replace("\"capacity\": 2","\"capacity\": 4").replaceFirst("\"increment\": 1","\"increment\": 2"))
        val bytes=file.readBytes();o=owner(edited,file)
        assertNull(o.storageError.value);assertEquals(2,o.state.value.ivyCapacity)
        assertArrayEquals(bytes,file.readBytes())
        finish(o);assertEquals(3,o.state.value.ivyCapacity)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward(PlantRewardConfiguration.IvyStageId))
        val fresh=owner(edited);ivy(fresh);finish(fresh);assertEquals(6,fresh.state.value.ivyCapacity)
        assertEquals(3,owner(edited,file).state.value.ivyCapacity)
    }

    @Test fun activeOfferSurvivesWorkCountEditsAndRemoval() {
        val seed=PlantRewardStage("pinned_seed",3,listOf(PlantReward.GrantSeeds(PlantTypes.PomodoroPlant,2)))
        val c=table(base()+seed)
        val file=File(dir.root,"pin");var o=owner(c,file);ivy(o);finish(o,"add");charge(o,"partial")
        val edited=table(base()) // Removes the seed stage for NEW offers only.
        o=owner(edited,file);assertNull(o.storageError.value)
        assertEquals("pinned_seed",o.state.value.currentStage!!.id)
        assertEquals(3,o.state.value.bottle!!.requiredEnergy);assertEquals(1,o.state.value.bottle!!.energy)
        charge(o,"rest-a");charge(o,"rest-b");claim(o)
        o=owner(edited,file)
        assertTrue(o.state.value.completed)
        assertEquals(2,o.state.value.seedQuantities[PlantTypes.PomodoroPlant])
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward("pinned_seed"))
    }

    @Test fun completedLegacySequenceCanContinueWithNewUnclaimedIds() {
        val file=File(dir.root,"old-complete")
        var o=owner(PlantRewardConfiguration(),file);ivy(o);assertTrue(o.state.value.completed)
        o=owner(config(),file)
        assertNull(o.storageError.value)
        assertEquals("gift_mushroom_cluster",o.state.value.currentStage!!.id)
        assertEquals(0,o.state.value.bottle!!.energy)
        assertEquals(2,o.state.value.ivyCapacity)
        finish(o,"mushroom");finish(o);assertEquals(3,owner(config(),file).state.value.ivyCapacity)
    }

    @Test fun schemaOneMigratesOnMutationRetainsOriginalAndDoesNotReinterpretClaims() {
        val bytes=Base64.getMimeDecoder().decode(javaClass.getResourceAsStream("/progression/5a5-partial-stage-two.b64")!!.bufferedReader().use {it.readText()})
        val file=File(dir.root,"schema1").apply {writeBytes(bytes)}
        var o=owner(config(),file)
        assertNull(o.storageError.value);assertEquals(1,o.state.value.bottle!!.energy)
        assertArrayEquals(bytes,file.readBytes());assertFalse(File(file.path+".schema1").exists())
        assertFalse(charge(o,"first"));assertFalse(charge(o,"second"))
        charge(o,"new");assertArrayEquals(bytes,File(file.path+".schema1").readBytes())
        assertEquals(2,java.io.DataInputStream(file.inputStream()).use {it.readInt();it.readInt()})
        claim(o);o=owner(config(),file)
        assertEquals(2,o.state.value.ivyCapacity)
        assertEquals("gift_mushroom_cluster",o.state.value.currentStage!!.id)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward(PlantRewardConfiguration.IvyStageId))
    }

    @Test fun maxTenAndOverflowAreValidatedWithoutClamping() {
        val c=table(base()+PlantRewardStage("ten",1,listOf(PlantReward.AddMagicIvyCapacity(7))))
        val o=owner(c);ivy(o);finish(o,"three");finish(o,"ten")
        assertEquals(10,o.state.value.ivyCapacity)
        assertThrows(IllegalArgumentException::class.java) {table(c.stages.drop(1)+PlantRewardStage("eleven",1,listOf(PlantReward.AddMagicIvyCapacity(1))))}
        invalid(json().replace("\"capacity\": 2","\"capacity\": 11"))
        invalid(json().replace("\"increment\": 1","\"increment\": 9"))
        invalid(json().replace("\"increment\": 1","\"increment\": 0"))
    }

    @Test fun historicalCapacityConflictWithNewOfferFailsClosedWithoutLosingTen() {
        val file=File(dir.root,"conflict")
        val c=PlantRewardConfiguration(listOf(PlantRewardStage("old_ten",1,listOf(PlantReward.UpgradeMagicIvyCapacity(10)))))
        val o=owner(c,file);ivy(o);finish(o)
        val before=file.readBytes();val conflict=owner(config(ivyJson()),file)
        assertNotNull(conflict.storageError.value)
        assertEquals(10,conflict.state.value.ivyCapacity)
        assertFalse(charge(conflict,"blocked"));assertArrayEquals(before,file.readBytes())
        assertEquals(10,owner(c,file).state.value.ivyCapacity)
    }

    @Test fun invalidJsonUnknownFieldsPlantsAndRewardsAreRejected() {
        for(text in listOf("{}","[]",json()+"x",json().replace("\"schemaVersion\": 1","\"schemaVersion\": 2"),
            json().replace("unlock_plant","unknown_type"),json().replace("magic_ivy\"","unknown_plant\""),
            json().replace("\"requiredWork\": 2","\"requiredWork\": 0"),json().replace("\"requiredWork\": 2","\"requiredWork\": 6"),
            json().replace("\"requiredWork\": 2","\"requiredWork\": 2.0"),json().replace("\"requiredWork\": 2","\"requiredWork\": 02"),
            json().replace("\"schemaVersion\": 1","\"schemaVersion\": 1, \"schemaVersion\": 1"),
            json().replace("\"capacity\": 2","\"capacity\": 2, \"typo\": 1"))) invalid(text)
        assertThrows(Exception::class.java) {RewardTableCodec().decode(byteArrayOf(0xc3.toByte(),0x28))}
        assertThrows(IllegalArgumentException::class.java) {RewardTableCodec().decode(" ".repeat(RewardTableCodec.MAX_BYTES+1))}
    }

    @Test fun negativeExcessiveAndConflictingQuantitiesOrCapacityRewardsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {PlantReward.GrantSeeds(PlantTypes.MagicIvy,0)}
        assertThrows(IllegalArgumentException::class.java) {PlantReward.GrantSeeds(PlantTypes.MagicIvy,Int.MAX_VALUE)}
        assertThrows(IllegalArgumentException::class.java) {table(base()+PlantRewardStage("overflow",1,listOf(PlantReward.GrantSeeds(PlantTypes.ToDoTree,MAX_SEEDS_PER_TYPE))))}
        assertThrows(IllegalArgumentException::class.java) {table(base()+PlantRewardStage("conflicting",1,listOf(PlantReward.AddMagicIvyCapacity(1),PlantReward.SetMagicIvyCapacity(5))))}
    }

    @Test fun initializationErrorBlocksAllRewardMutationsWithoutTouchingRepository() {
        val o=ProductivityRewards(initializationError="bad JSON")
        assertNotNull(o.storageError.value)
        assertFalse(charge(o,"task"));assertEquals(PlantRewardClaimResult.StorageUnavailable,o.claimReward(FixedTutorial.Pomodoro.id))
    }

    @Test fun badTableCanExposeSavedCapacityReadOnlyWithoutDowngradeOrRewrite() {
        val file=File(dir.root,"read-only");val c=config(ivyJson());val original=owner(c,file)
        ivy(original);finish(original)
        val bytes=file.readBytes()
        val readOnly=PlantRewardConfiguration.fromRewardTable(emptyList())
        val blocked=ProductivityRewards(readOnly,FileProgressionRepository(file,readOnly),initializationError="bad JSON")
        assertNotNull(blocked.storageError.value)
        assertEquals(3,blocked.state.value.ivyCapacity)
        assertFalse(charge(blocked,"work"))
        assertArrayEquals(bytes,file.readBytes())
    }

    @Test fun jsonSeedQuantitiesAreAtomicAndNeedNoHardcodedIvyStage() {
        val source="""{"schemaVersion":1,"stages":[{"id":"seeds_only","requiredWork":3,"rewards":[
            {"type":"grant_seed","plantId":"todo_tree","quantity":3},
            {"type":"grant_seed","plantId":"pomodoro_plant","quantity":2}]}]}"""
        val c=config(source)
        var saved:ProgressionCheckpoint?=null;var fail=false
        val repository=object:ProgressionRepository {
            override fun load()=saved
            override fun save(checkpoint:ProgressionCheckpoint) {if(fail) throw java.io.IOException("full");saved=checkpoint}
        }
        val o=ProductivityRewards(c,repository);tutorial(o)
        repeat(3) {charge(o,"seed-$it")};fail=true
        assertEquals(PlantRewardClaimResult.StorageUnavailable,claim(o))
        assertEquals(mapOf(PlantTypes.ToDoTree to 1),o.state.value.seedQuantities)
        assertTrue(o.state.value.bottle!!.awaitingRewardClaim)
        fail=false;assertTrue(claim(o) is PlantRewardClaimResult.Granted)
        val restored=ProductivityRewards(c,repository)
        assertEquals(mapOf(PlantTypes.ToDoTree to 4,PlantTypes.PomodoroPlant to 2),restored.state.value.seedQuantities)
        assertEquals(0,restored.state.value.ivyCapacity)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,restored.claimReward("seeds_only"))
        for(value in listOf("0","-1","2147483648","\"2\"")) invalid(source.replace("\"quantity\":3","\"quantity\":$value"))
    }
}
