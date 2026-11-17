package com.ivory.magicgardenspatial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenInputDiagnostics
import com.ivory.magicgardenspatial.content.SpaceVisualDiagnostics
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.MagicTreeModel
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.LookAtComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.animation.AnimationBindTarget
import com.pico.spatial.core.ecs.animation.AnimationPlayConfig
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.animation.AnimationTransitionMode
import com.pico.spatial.core.ecs.animation.EaseType
import com.pico.spatial.core.ecs.animation.MaterialTarget
import com.pico.spatial.core.ecs.animation.RepeatMode
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rune VFX Phase B spike: test APK only, run under [IsolatedUiProfileRunner].
 *
 * It attaches temporary, collider-free probe entities under the existing app-owned
 * `MagicTreeAnchor_Rune_Ring_Center` frame, records SDK behaviour, and destroys every probe
 * entity before leaving each space. No runtime source, reward, save or placement path is called.
 * Visual checkpoints are announced with `RUNE_SPIKE_CAPTURE` so the host can capture the window.
 */
@RunWith(AndroidJUnit4::class)
class RuneVfxSpikeInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val app=inst.targetContext
    private val tag="MagicGardenRuneSpike"
    private val out=JSONObject()
    private val errors=JSONArray()

    // Phase A / D2 = 0.92 geometry (runtime metres).
    private val half=0.12771899f*0.92f              // texture half-width at runtime scale 0.92
    private val standoff=0.00238f                   // recommended standoff, anchor +Z
    private val step=0.0003f                        // coplanar layer step
    private val r0=0.62f; private val r1=0.995f     // annulus radii (fraction of half-width)
    private val dormant=Color4(0.045f,0.028f,0.016f,1f)
    private val lit=Color4(1.00f,0.97f,0.92f,1f)    // scheme C
    private val cyan=Color4(0.55f,0.88f,1.00f,1f)   // scheme C glow

    @Test fun runeVfxSpike() {
        val files=prepareFiles()
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared Magic Tree",90_000) {main {GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.MAGIC_TREE)!=null}}
            SystemClock.sleep(2500)
            out.put("shared",runSpace("shared",files) {
                GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.MAGIC_TREE)
            })
            click("Enter Garden")
            await("Full Magic Tree",120_000) {main {fullTree()!=null}}
            SystemClock.sleep(3000)
            out.put("full",runSpace("full",files) {fullTree()})
            click("Back to Workspace")
            await("Back in Shared",90_000) {main {GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.MAGIC_TREE)!=null && RoomGardenScene.liveRoots.get()==0}}
        } finally {
            out.put("errors",errors)
            val target=File(app.getExternalFilesDir(null),"rune-vfx-spike-result.json")
            target.writeText(out.toString(2))
            Log.i(tag,"RUNE_SPIKE_DONE result=$target errors=${errors.length()}")
        }
        assertTrue("Spike recorded errors: $errors",errors.length()==0)
    }

    private fun fullTree():Entity? {
        val name="MagicTree_${MagicTreeModel.FullId}"
        return SpaceVisualDiagnostics.roots.values.filter {it.space==VisualSpace.Full}
            .mapNotNull {it.entity.get()}.firstNotNullOfOrNull {if(it.getName()==name) it else it.findEntity(name)}
    }

    // ------------------------------------------------------------------ per-space spike
    private fun runSpace(space:String,files:Map<String,File>,treeRoot:()->Entity?):JSONObject {
        val r=JSONObject()
        // Deterministic host handshake: request file in cache, host captures the emulator window, then acks.
        fun capture(name:String,settleMs:Long=1500) {
            SystemClock.sleep(settleMs)
            val id="$space-$name"
            val dir=File(app.cacheDir,"rune-spike")
            File(dir,"ack.txt").delete()
            File(dir,"request.txt").writeText(id)
            Log.i(tag,"RUNE_SPIKE_CAPTURE space=$space name=$name")
            val end=SystemClock.elapsedRealtime()+600_000
            while(SystemClock.elapsedRealtime()<end) {
                if(File(dir,"ack.txt").let {it.exists() && it.readText().trim()==id}) return
                SystemClock.sleep(150)
            }
            errors.put("capture ack timeout $id")
        }
        // 1. Texture load: worker thread vs Main, latency and validity.
        val opts={n:String -> TextureCreateOption().apply {
            name=n;colorSpace=TextureColorSpace.SRGB;textureEncoding=TextureEncoding.SRGB;mipmapMode=TextureMipmapMode.GENERATE_ALL}}
        val load=JSONObject()
        var workerTexture:TextureResource?=null
        val t=Thread {
            val s=SystemClock.elapsedRealtimeNanos()
            try {
                workerTexture=TextureResource.load(files.getValue("ring").absolutePath,LoadType.FROM_STORAGE,opts("RuneRing_worker_$space"))
                load.put("workerThreadMs",ms(s)).put("workerThreadValid",alive(workerTexture))
            } catch(e:Throwable) {load.put("workerThreadError",e.toString())}
        }
        t.start();t.join(30_000)
        var ring:TextureResource?=null;var uv:TextureResource?=null
        main {
            val s=SystemClock.elapsedRealtimeNanos()
            ring=TextureResource.load(files.getValue("ring").absolutePath,LoadType.FROM_STORAGE,opts("RuneRing_main_$space"))
            load.put("mainThreadMs",ms(s)).put("mainThreadValid",alive(ring))
            val s2=SystemClock.elapsedRealtimeNanos()
            uv=TextureResource.load(files.getValue("uv").absolutePath,LoadType.FROM_STORAGE,opts("UvTest_$space"))
            load.put("uvTestMainMs",ms(s2))
            try {
                val s3=SystemClock.elapsedRealtimeNanos()
                TextureResource.load("rune-spike/does-not-exist.png",LoadType.FROM_ASSETS,opts("Missing")).close()
                load.put("missingAssetLoad","returned without exception ms=${ms(s3)}")
            } catch(e:Throwable) {load.put("missingAssetLoad","threw ${e.javaClass.simpleName}")}
        }
        r.put("textureLoad",load)
        val texture=checkNotNull(ring ?: workerTexture) {"No ring texture"}

        // 2. Probe rig under the existing anchor frame.
        val probes=mutableListOf<Entity>()
        val materials=mutableMapOf<String,UnlitMaterial>()
        val meshes=mutableMapOf<String,MeshResource>()
        var root:Entity?=null
        var anchorPose:JSONObject?=null
        main {
            val tree=checkNotNull(treeRoot()) {"Magic Tree root missing"}
            val anchor=checkNotNull(tree.findEntity("MagicTreeAnchor_Rune_Ring_Center")) {"Rune anchor missing"}
            val childrenBefore=anchor.getChildren().size
            val p=anchor.transform().position;val q=anchor.transform().quaternion
            anchorPose=JSONObject().put("rootLocalPosition",JSONArray(listOf(p.x,p.y,p.z))).put("rotation",JSONArray(listOf(q.x,q.y,q.z,q.w)))
                .put("childrenBefore",childrenBefore)
            root=Entity().apply {setName("RuneSpike_Root");anchor.addChild(this);transform().setPosition(Vector3(0f,0f,standoff))}
            val group=DrawOrderGroup.create()
            fun layer(name:String,mode:BlendingMode,tint:Color4,opacity:Float,sweep:Float,scale:Float,z:Float,order:Int):Entity {
                val m=UnlitMaterial.create(mode).apply {
                    setBaseColorTexture(texture);setBaseColor(tint);setOpacity(opacity)
                    setCullingMode(MaterialCullingMode.NONE);setDepthTest(true);setDepthWrite(mode==BlendingMode.TRANSPARENT)
                }
                val model=ringModel(sweep,scale)
                val mesh=MeshResource.createWithMeshModel(model,bounds(model),"RuneSpike_$name")
                materials[name]=m;meshes[name]=mesh
                return ModelEntity(mesh,m).apply {
                    setName("RuneSpike_$name");checkNotNull(root).addChild(this)
                    transform().setPosition(Vector3(0f,0f,z))
                    components.set(DrawOrderGroupComponent(group,order))
                }.also(probes::add)
            }
            layer("Base",BlendingMode.TRANSPARENT,dormant,0.60f,360f,1f,0f,4)
            layer("Lit",BlendingMode.TRANSPARENT,lit,1f,126f,1f,step,3).enabled=false
            layer("Glow",BlendingMode.ADD,cyan,0.45f,360f,1.04f,2*step,2).enabled=false
            // Radial additive stack from the same texture: an approximation of a soft halo without a blurred asset.
            listOf(0.97f,0.985f,1.015f,1.03f).forEachIndexed {i,s -> layer("Stack$i",BlendingMode.ADD,cyan,0.14f,360f,s,2*step,2).enabled=false}
            // UV orientation board: same Cartesian UV convention, beside the trunk (+X, anchor plane).
            val uvMat=UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {setBaseColorTexture(checkNotNull(uv));setCullingMode(MaterialCullingMode.NONE)}
            val board=quadModel(0.10f)
            val boardMesh=MeshResource.createWithMeshModel(board,bounds(board),"RuneSpike_UvBoard")
            materials["UvBoard"]=uvMat;meshes["UvBoard"]=boardMesh
            ModelEntity(boardMesh,uvMat).apply {setName("RuneSpike_UvBoard");checkNotNull(root).addChild(this)
                transform().setPosition(Vector3(0.24f,0f,0f))}.also(probes::add)
            val collider=probes.any {it.components[com.pico.spatial.core.ecs.CollisionComponent::class.java]!=null ||
                it.components[com.pico.spatial.core.ecs.InteractableComponent::class.java]!=null}
            r.put("probeHasColliderOrInteractable",collider)
        }
        r.put("anchor",anchorPose)
        fun probe(name:String)=probes.first {it.getName()=="RuneSpike_$name"}
        SystemClock.sleep(1200)

        // 3. Visual states (scheme C).
        capture("01-dormant")
        main {probe("Lit").enabled=true}
        capture("02-lit-35pct")
        main {check(meshes.getValue("Lit").replaceWithMeshModel(ringModel(360f,1f),bounds(ringModel(360f,1f))))}
        capture("03-lit-100pct")
        main {probe("Glow").enabled=true}
        capture("04-lit-100pct-glow-add-104")
        main {check(meshes.getValue("Glow").replaceWithMeshModel(ringModel(360f,1f),bounds(ringModel(360f,1f))))}
        capture("05-lit-100pct-glow-add-100")
        main {probe("Glow").enabled=false;(0..3).forEach {probe("Stack$it").enabled=true}}
        capture("05b-lit-100pct-glow-stack-radial")
        main {(0..3).forEach {probe("Stack$it").enabled=false};probe("Glow").enabled=false}
        // Vertex colours on the lit wedge (fill-front candidates for Phase C), via replaceWithMeshModel.
        val vc=JSONObject()
        main {val m=ringModel(126f,1f,1);vc.put("alphaRampReplaceOk",meshes.getValue("Lit").replaceWithMeshModel(m,bounds(m)))}
        capture("05c-lit-35pct-vertex-alpha-ramp")
        main {val m=ringModel(126f,1f,2);vc.put("rgbRampReplaceOk",meshes.getValue("Lit").replaceWithMeshModel(m,bounds(m)))}
        capture("05d-lit-35pct-vertex-rgb-ramp")
        main {val m=ringModel(360f,1f);check(meshes.getValue("Lit").replaceWithMeshModel(m,bounds(m)));probe("Glow").enabled=true}
        r.put("vertexColors",vc)

        // 4. Coplanar layers with DrawOrderGroup only (no +Z step).
        main {probe("Lit").transform().setPosition(Vector3(0f,0f,0f));probe("Glow").transform().setPosition(Vector3(0f,0f,0f))}
        capture("06-coplanar-draworder")
        main {probe("Lit").transform().setPosition(Vector3(0f,0f,step));probe("Glow").transform().setPosition(Vector3(0f,0f,2*step))}

        // 5. replaceWithMeshModel cost and shrink/grow caveats on Main.
        val replace=JSONObject()
        main {
            val mesh=meshes.getValue("Lit")
            val samples=mutableListOf<Double>()
            var ok=0
            for(i in 1..120) {
                val sweep=3f*i
                val m=ringModel(sweep,1f)
                val s=SystemClock.elapsedRealtimeNanos()
                if(mesh.replaceWithMeshModel(m,bounds(m))) ok++
                samples+=ms(s)
            }
            val shrink=ringModel(10f,1f)
            val shrinkOk=mesh.replaceWithMeshModel(shrink,bounds(shrink))
            val b=probe("Lit").getVisualBounds(probe("Lit"),true,true)
            val sorted=samples.sorted()
            replace.put("calls",samples.size).put("succeeded",ok).put("medianMs",sorted[sorted.size/2])
                .put("p95Ms",sorted[(sorted.size*95)/100]).put("maxMs",sorted.last()).put("totalMs",samples.sum())
                .put("shrinkTo10degOk",shrinkOk).put("boundsAfterShrink",JSONArray(listOf(b.size.x,b.size.y,b.size.z)))
                .put("vertexRange","4..${2*(120+1)}")
        }
        r.put("replaceWithMeshModel",replace)
        main {val m=ringModel(126f,1f);check(meshes.getValue("Lit").replaceWithMeshModel(m,bounds(m)))}
        capture("07-after-replace-loop-35pct",2500)

        // 6. Opacity tween (REVERSE loop) on the glow material and an entity-level opacity controller.
        val tween=JSONObject()
        var controller:AnimationPlaybackController?=null
        main {
            try {
                val anim=TweenAnimation.createTweenAnimation("RuneSpikeGlowPulse",AnimationBindTarget.bindMaterial(0,MaterialTarget.OPACITY),
                    0.10f,0.60f,null,1.2f,0f,RepeatMode.REVERSE,1000,EaseType.EASE_INOUT,0f,1f,false,null,null,null,null)
                val res=AnimationResource.generateWithTweenAnimation(anim)
                controller=probe("Glow").playAnimation(res,AnimationPlayConfig(0f,AnimationTransitionMode.DEFAULT,0,1f))
                tween.put("started",true).put("duration",controller?.getDuration()).put("isPlaying0",controller?.isPlaying())
                    .put("materialOpacity0",refl(materials.getValue("Glow"),"getOpacity"))
            } catch(e:Throwable) {tween.put("error",e.toString())}
        }
        val times=JSONArray()
        repeat(6) {
            SystemClock.sleep(500)
            main {times.put(JSONObject().put("time",controller?.getTime()).put("playing",controller?.isPlaying())
                .put("materialOpacity",refl(materials.getValue("Glow"),"getOpacity")))}
        }
        tween.put("samples",times)
        capture("08-glow-tween-a",600)
        capture("09-glow-tween-b",600)
        main {
            try {controller?.stop();tween.put("stoppedPlaying",controller?.isPlaying())} catch(e:Throwable) {tween.put("stopError",e.toString())}
            materials.getValue("Glow").setOpacity(0.45f)
        }
        r.put("opacityTween",tween)
        val fade=JSONObject()
        main {
            try {
                val rr=checkNotNull(root)
                rr.components.set(OpacityControllerComponent(0.3f))
                fade.put("set",true).put("read",refl(rr.components[OpacityControllerComponent::class.java],"getOpacity"))
            } catch(e:Throwable) {fade.put("error",e.toString())}
        }
        capture("10-opacity-controller-0.3")
        main {checkNotNull(root).components.remove(OpacityControllerComponent::class.java)}
        r.put("opacityController",fade)

        // 7. LookAtComponent (viewer target) on a small board at the hollow.
        val look=JSONObject()
        main {
            try {
                val m=quadModel(0.06f)
                val mesh=MeshResource.createWithMeshModel(m,bounds(m),"RuneSpike_LookMesh")
                meshes["Look"]=mesh
                // Both boards start yawed 70 deg (edge-on-ish); only the upper one has LookAt(viewer).
                val half35=Math.toRadians(35.0);val yaw=com.pico.spatial.core.math.Quat(0f,sin(half35).toFloat(),0f,cos(half35).toFloat())
                val control=ModelEntity(mesh,materials.getValue("UvBoard")).apply {
                    setName("RuneSpike_LookControl");checkNotNull(root).addChild(this)
                    transform().setPosition(Vector3(-0.24f,-0.05f,0.02f));transform().setQuaternion(yaw)
                }
                val e=ModelEntity(mesh,materials.getValue("UvBoard")).apply {
                    setName("RuneSpike_Look");checkNotNull(root).addChild(this)
                    transform().setPosition(Vector3(-0.24f,0.05f,0.02f));transform().setQuaternion(yaw)
                }
                // Attach first, then target (run 3/4 logged "Entity nullptr" when targeting before attach).
                val lookComp=LookAtComponent();e.components.set(lookComp);lookComp.setViewerAsTarget()
                probes+=control;probes+=e
                val q=e.transform().quaternion
                look.put("set",true).put("targetType",e.components[LookAtComponent::class.java]?.getLookAtTargetType().toString())
                    .put("q0",JSONArray(listOf(q.x,q.y,q.z,q.w)))
            } catch(e:Throwable) {look.put("error",e.toString())}
        }
        SystemClock.sleep(800)
        main {probes.firstOrNull {it.getName()=="RuneSpike_Look"}?.transform()?.quaternion?.let {look.put("q1",JSONArray(listOf(it.x,it.y,it.z,it.w)))}}
        capture("11-lookat-board")
        r.put("lookAt",look)

        // 8. Resource lifetime: what happens to shared resources when one owner entity is destroyed.
        val life=JSONObject()
        main {
            try {
                val shared=UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {setBaseColorTexture(texture);setBaseColor(lit)}
                val m=quadModel(0.02f)
                val sharedMesh=MeshResource.createWithMeshModel(m,bounds(m),"RuneSpike_LifeMesh")
                val a=ModelEntity(sharedMesh,shared).apply {setName("RuneSpike_LifeA");checkNotNull(root).addChild(this)}
                val b=ModelEntity(sharedMesh,shared).apply {setName("RuneSpike_LifeB");checkNotNull(root).addChild(this)}
                life.put("before",JSONObject().put("material",alive(shared)).put("mesh",alive(sharedMesh)).put("texture",alive(texture)))
                a.destroy(true)
                life.put("afterDestroyA",JSONObject().put("material",alive(shared)).put("mesh",alive(sharedMesh)).put("texture",alive(texture))
                    .put("bStillHasModel",b.components[ModelComponent::class.java]!=null))
                try {
                    val again=UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {setBaseColorTexture(texture)}
                    life.put("reuseTextureAfterDestroy",alive(again))
                    again.close()
                } catch(e:Throwable) {life.put("reuseTextureAfterDestroy","threw $e")}
                b.destroy(true)
                life.put("afterDestroyB",JSONObject().put("material",alive(shared)).put("mesh",alive(sharedMesh)).put("texture",alive(texture)))
                // Global variant: an explicitly globalised texture survives its owners and must be closed.
                val g=TextureResource.load(files.getValue("uv").absolutePath,LoadType.FROM_STORAGE,TextureCreateOption().apply {name="RuneSpike_Global"})
                g.toGlobal()
                val gm=UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {setBaseColorTexture(g)}
                val ge=ModelEntity(sharedMesh.takeIf {alive(it)==true} ?: MeshResource.createWithMeshModel(m,bounds(m),"RuneSpike_LifeMesh2"),gm)
                    .apply {checkNotNull(root).addChild(this)}
                ge.destroy(true)
                life.put("globalTextureAfterOwnerDestroy",alive(g)).put("globalMaterialAfterOwnerDestroy",alive(gm))
                g.close()
                life.put("globalTextureAfterClose",alive(g))
            } catch(e:Throwable) {life.put("error",e.toString())}
        }
        r.put("resourceLifetime",life)

        // 9. Cleanup: remove every probe and verify the anchor is back to its original children.
        main {
            val anchorEntity=checkNotNull(root).getParent()
            checkNotNull(root).destroy(true)
            val after=anchorEntity?.getChildren()?.size
            r.put("cleanup",JSONObject().put("anchorChildrenAfter",after).put("expected",anchorPose?.getInt("childrenBefore"))
                .put("textureValidAfterRootDestroy",alive(texture)).put("workerTextureValid",alive(workerTexture)))
            if(after!=anchorPose?.getInt("childrenBefore")) errors.put("$space: anchor children not restored ($after)")
            listOf(ring,uv,workerTexture).forEach {try {if(alive(it)==true) it?.close()} catch(_:Throwable) {}}
        }
        SystemClock.sleep(800)
        capture("12-after-cleanup",2500)
        Log.i(tag,"RUNE_SPIKE_RESULT space=$space json=$r")
        return r
    }

    // ------------------------------------------------------------------ geometry
    /** Annulus (sweep 360) or clockwise wedge from 12 o'clock, Cartesian UV: u=0.5+x/D, v=0.5-y/D. */
    /** colorMode: 0 none, 1 alpha ramp over the last [fadeDeg], 2 RGB ramp white->red over the last [fadeDeg]. */
    private fun ringModel(sweepDeg:Float,scale:Float,colorMode:Int=0,fadeDeg:Float=20f):MeshModel {
        val sectors=max(1,Math.ceil(sweepDeg/3.75).toInt())
        val closed=sweepDeg>=360f
        val count=if(closed) sectors else sectors+1
        val pos=ArrayList<Vector3>();val uv=ArrayList<Vector2>();val nrm=ArrayList<Vector3>();val tan=ArrayList<Vector4>();val col=ArrayList<Color4>()
        val d=2*half
        for(k in 0 until count) {
            val deg=minOf(sweepDeg,k*sweepDeg/sectors)
            val f=((sweepDeg-deg)/fadeDeg).coerceIn(0f,1f)
            val c=when(colorMode) {1 -> Color4(1f,1f,1f,f);2 -> Color4(1f,f,f,1f);else -> Color4(1f,1f,1f,1f)}
            val th=Math.toRadians(deg.toDouble())
            for(r in floatArrayOf(r0,r1)) {
                val x=(r*half*scale*sin(th)).toFloat();val y=(r*half*scale*cos(th)).toFloat()
                pos+=Vector3(x,y,0f);nrm+=Vector3(0f,0f,1f);tan+=Vector4(1f,0f,0f,1f);col+=c
                // Glow at scale != 1 keeps the same UV extent so the artwork itself scales up.
                // Run 1 showed MeshModel uv0 has a bottom-left origin (v up), so image-top maps to v=1.
                uv+=Vector2(0.5f+x/(d*scale),0.5f+y/(d*scale))
            }
        }
        val idx=ArrayList<Int>()
        for(k in 0 until sectors) {
            val a=2*k;val b=if(closed) 2*((k+1)%count) else 2*(k+1)
            idx+=listOf(a,b,b+1,a,b+1,a+1)
        }
        return if(colorMode==0) MeshModel(pos,idx,nrm,tan,uv) else MeshModel(pos,idx,nrm,tan,uv,uv,col)
    }

    private fun quadModel(size:Float):MeshModel {
        val h=size/2
        val pos=listOf(Vector3(-h,h,0f),Vector3(h,h,0f),Vector3(h,-h,0f),Vector3(-h,-h,0f))
        // Same convention as the ring: v = 0.5 + y/D (bottom-left origin), so the image top maps to +Y.
        val uv=listOf(Vector2(0f,1f),Vector2(1f,1f),Vector2(1f,0f),Vector2(0f,0f))
        return MeshModel(pos,listOf(0,2,1,0,3,2),List(4) {Vector3(0f,0f,1f)},List(4) {Vector4(1f,0f,0f,1f)},uv)
    }

    private fun bounds(m:MeshModel):BoundingBox {
        val p=m.positions
        val min=Vector3(p.minOf {it.x},p.minOf {it.y},p.minOf {it.z} - 0.001f)
        val mx=Vector3(p.maxOf {it.x},p.maxOf {it.y},p.maxOf {it.z} + 0.001f)
        return BoundingBox((min+mx)*0.5f,(mx-min)*0.5f)
    }

    // ------------------------------------------------------------------ files and helpers
    private fun prepareFiles():Map<String,File> {
        val dir=File(app.cacheDir,"rune-spike").apply {mkdirs()}
        val ring=File(dir,"MagicTree_RuneRing_bw.runtime.1024.png")
        inst.context.assets.open("rune-spike/MagicTree_RuneRing_bw.runtime.1024.png").use {input -> ring.outputStream().use {input.copyTo(it)}}
        val uv=File(dir,"uv-orientation-256.png")
        val bmp=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888)
        val c=Canvas(bmp);val p=Paint().apply {isAntiAlias=true}
        listOf(Triple(0,0,0xFFD03030.toInt()),Triple(128,0,0xFF30B040.toInt()),Triple(0,128,0xFF3050D0.toInt()),Triple(128,128,0xFFE0C020.toInt()))
            .forEach {(x,y,col) -> p.color=col;c.drawRect(x.toFloat(),y.toFloat(),x+128f,y+128f,p)}
        p.color=0xFFFFFFFF.toInt();p.textSize=56f;p.isFakeBoldText=true
        c.drawText("TL",24f,84f,p);c.drawText("TR",152f,84f,p);c.drawText("BL",24f,212f,p);c.drawText("BR",152f,212f,p)
        p.color=0xFF000000.toInt();p.strokeWidth=6f;c.drawLine(128f,8f,128f,60f,p);c.drawLine(128f,8f,110f,30f,p);c.drawLine(128f,8f,146f,30f,p)
        uv.outputStream().use {bmp.compress(Bitmap.CompressFormat.PNG,100,it)};bmp.recycle()
        Log.i(tag,"RUNE_SPIKE_FILES ring=${ring.length()} uv=${uv.length()}")
        return mapOf("ring" to ring,"uv" to uv)
    }

    /** Diagnostic only: Resource.isValid() is public bytecode but hidden from Kotlin source. */
    private fun alive(r:Any?):Any=if(r==null) "null" else try {r.javaClass.getMethod("isValid").invoke(r) as Boolean} catch(e:Throwable) {"n/a:${e.javaClass.simpleName}"}

    /** Diagnostic only: some public getters are hidden from Kotlin source in SDK 6.1.9. */
    private fun refl(o:Any?,getter:String):Any=if(o==null) "null" else try {o.javaClass.getMethod(getter).invoke(o) ?: "null"} catch(e:Throwable) {"n/a:${e.javaClass.simpleName}"}

    private fun ms(startNanos:Long)=(SystemClock.elapsedRealtimeNanos()-startNanos)/1_000_000.0

    private fun <T> main(block:()->T):T {
        var result:Result<T>?=null
        inst.runOnMainSync {result=runCatching(block)}
        return result!!.getOrElse {e -> errors.put(e.toString());Log.e(tag,"RUNE_SPIKE_ERROR",e);throw e}
    }

    private fun await(message:String,timeout:Long,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) {if(condition()) return;SystemClock.sleep(100)}
        fail(message)
    }

    private fun click(label:String) {
        await("Navigation $label",90_000) {
            var clicked=false
            inst.runOnMainSync {
                fun node(n:SemanticsNode):Boolean {
                    val match=(n.config.getOrElseNullable(SemanticsProperties.Text) {null} ?: emptyList()).any {it.text==label}
                    if(match && n.config.contains(SemanticsActions.OnClick)) return n.config[SemanticsActions.OnClick].action?.invoke()==true
                    return n.children.any(::node)
                }
                fun view(v:View):Boolean {
                    if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    return v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))}
                }
                clicked=WindowInspector.getGlobalWindowViews().any(::view)
            }
            clicked
        }
    }
}
