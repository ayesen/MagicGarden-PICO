package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Fail closed on corrupt/future data. A valid backup is exposed read-only; recovery is explicit. */
class FileIvyRepository(val file:File,private val fault:(String)->Unit = {}) {
    var readNanos=0L;private set
    var validationNanos=0L;private set
    data class Loaded(val snapshot:IvySnapshot,val error:String?=null)
    private val backup get()=File(file.path+".bak")
    @Synchronized fun load():Loaded {
        readNanos=0;validationNanos=0
        if(!file.exists()) return if(backup.exists()) Loaded(read(backup),"Primary missing; backup preserved read-only") else Loaded(IvySnapshot())
        return try {Loaded(read(file))} catch(e:Exception) {
            Loaded(runCatching {read(backup)}.getOrDefault(IvySnapshot()),"Ivy save requires recovery: ${e.message}")
        }
    }
    @Synchronized fun save(value:IvySnapshot) {
        check(load().error==null) {"Ivy recovery required; files preserved"}
        val bytes=encode(value.validate());decode(bytes)
        if(file.exists()) atomic(backup,file.readBytes())
        fault("backup-written");atomic(file,bytes)
    }
    /** Called only by the explicit verified-backup clearing service. Primary rename is the commit. */
    @Synchronized internal fun replaceWithEmpty(empty:IvySnapshot) {
        require(empty.strokes.isEmpty())
        val bytes=encode(empty)
        atomic(backup,bytes)
        fault("clear-backup-written")
        atomic(file,bytes)
        check(decode(backup.readBytes())==empty && decode(file.readBytes())==empty)
    }
    /** Never overwrites damaged evidence; callers must explicitly invoke this recovery operation. */
    @Synchronized fun restoreBackup() {
        val bytes=backup.readBytes();decode(bytes)
        if(file.exists()) {
            val archive=File(file.path+".damaged-"+java.util.UUID.randomUUID())
            Files.copy(file.toPath(),archive.toPath())
        }
        atomic(file,bytes)
    }
    private fun read(f:File):IvySnapshot {
        val begin=System.nanoTime();require(f.length() in 48..MAX_BYTES.toLong());val bytes=f.readBytes()
        val read=System.nanoTime();readNanos+=read-begin
        return try {decode(bytes)} finally {validationNanos+=System.nanoTime()-read}
    }
    private fun atomic(target:File,bytes:ByteArray) {
        target.parentFile?.let {check(it.isDirectory || it.mkdirs() || it.isDirectory)}
        val temp=File(target.path+".tmp")
        FileOutputStream(temp).use {it.write(bytes);it.fd.sync()}
        fault("before-rename:${target.name}")
        Files.move(temp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        // An interrupted temporary file is retained as evidence, never promoted on load.
    }
    companion object {
        const val NAME="ivy-strokes-v1.bin"
        const val MAX_BYTES=32*1024*1024
        fun encode(value:IvySnapshot):ByteArray {
            value.validate()
            val buffer=ByteArrayOutputStream()
            DataOutputStream(buffer).use {o ->
                fun point(p:SurfacePoint) {o.writeFloat(p.x);o.writeFloat(p.y);o.writeFloat(p.z)}
                fun pose(p:IvyWallPose) {point(p.position);with(p.rotation) {o.writeFloat(x);o.writeFloat(y);o.writeFloat(z);o.writeFloat(w)}}
                o.writeInt(0x4d474956);o.writeInt(1);o.writeLong(value.nextId);o.writeInt(value.strokes.size)
                value.strokes.forEach {s ->
                    val p=s.path;o.writeLong(p.id);o.writeLong(s.order);o.writeInt(s.style);o.writeUTF(p.planeId);o.writeUTF(p.variationKey)
                    o.writeInt(p.points.size);p.points.forEach(::point)
                    o.writeInt(p.rawSamples.size);p.rawSamples.forEach {o.writeLong(it.timeMs);point(it.point)}
                    o.writeBoolean(p.outwardNormal!=null);p.outwardNormal?.let(::point)
                    pose(s.wall.pose);o.writeUTF(s.wall.local.orientation.name);o.writeUTF(s.wall.local.label)
                    o.writeInt(s.wall.local.vertices.size);s.wall.local.vertices.forEach(::point)
                    o.writeInt(s.wall.local.indices.size);s.wall.local.indices.forEach(o::writeInt)
                    o.writeUTF(s.session);o.writeUTF(s.emulatorScene ?: "");o.writeUTF(s.anchorId ?: "")
                    s.anchorPose?.let(::pose)
                }
            }
            val payload=buffer.toByteArray();require(payload.size+32<=MAX_BYTES)
            return payload+MessageDigest.getInstance("SHA-256").digest(payload)
        }
        fun decode(bytes:ByteArray):IvySnapshot {
            require(bytes.size in 48..MAX_BYTES)
            val data=bytes.copyOf(bytes.size-32)
            require(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(data),bytes.copyOfRange(data.size,bytes.size))) {"Checksum mismatch"}
            return DataInputStream(ByteArrayInputStream(data)).use {i ->
                fun point()=SurfacePoint(i.readFloat(),i.readFloat(),i.readFloat())
                fun pose()=IvyWallPose(point(),PotRotation(i.readFloat(),i.readFloat(),i.readFloat(),i.readFloat()))
                fun count(max:Int):Int=i.readInt().also {require(it in 0..max && it<=i.available()/4)}
                require(i.readInt()==0x4d474956);require(i.readInt()==1) {"Unsupported Ivy schema"}
                val next=i.readLong()
                val saved=List(count(IvySnapshot.MAX_SAVED)) {
                    val id=i.readLong();val order=i.readLong();val style=i.readInt();val plane=i.readUTF();val variation=i.readUTF()
                    val points=List(count(2048)) {point()};val raw=List(count(2048)) {IvyRawSample(i.readLong(),point())}
                    val normal=if(i.readBoolean()) point() else null
                    val wallPose=pose();val orientation=SurfaceOrientation.valueOf(i.readUTF());val label=i.readUTF()
                    val vertices=List(count(4096)) {point()};val indices=List(count(24576)) {i.readInt()}
                    val session=i.readUTF();val emulator=i.readUTF().ifEmpty {null};val anchor=i.readUTF().ifEmpty {null}
                    val anchorPose=if(anchor!=null) pose() else null
                    IvySavedStroke(IvyPath(id,plane,points,raw,normal,variation),order,
                        IvyWall(plane,DetectedSurface(plane,vertices,indices,orientation,label),wallPose),session,emulator,anchor,anchorPose,style)
                }
                require(i.available()==0);IvySnapshot(next,saved).validate()
            }
        }
    }
}
