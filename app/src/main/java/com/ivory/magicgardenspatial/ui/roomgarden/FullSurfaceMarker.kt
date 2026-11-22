package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * MVP B2 receipt: the Full Space core plants that already rest on a detected surface or were moved by the
 * player. A plant missing here is placed once by the surface rules; this is also the one-time re-placement
 * for profiles saved before the rules existed. It is a new, separate file: no existing save format changes.
 * An unreadable file counts as "all settled", so a doubt never moves a plant.
 */
class FullSurfaceMarker(private val file:File) {
    private var loaded:Set<SpatialObjectType>?=null
    @Synchronized fun settled():Set<SpatialObjectType> = loaded ?: run {
        val read=try {
            if(!file.exists()) emptySet() else file.readLines(Charsets.UTF_8).single { it.startsWith("settled=") }.removePrefix("settled=")
                .split(',').filter { it.isNotBlank() }.map { SpatialObjectType.valueOf(it) }.toSet().also { require(Core.containsAll(it)) }
        } catch(e:Exception) { Core }
        loaded=read;read
    }
    fun unsettled():Set<SpatialObjectType> = Core-settled()
    /** @return false when the receipt could not be saved; the plant is then placed again on a later entry. */
    @Synchronized fun settle(types:Set<SpatialObjectType>):Boolean {
        val next=settled()+types
        if(next==settled()) return true
        return try {
            val temp=File(file.parentFile,file.name+".tmp")
            temp.writeText("version=1\nsettled=${Core.filter { it in next }.joinToString(",") { it.name }}\n",Charsets.UTF_8)
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
            loaded=next;true
        } catch(e:Exception) { false }
    }
    companion object {
        const val FILE="full-surface-placement-v1.properties"
        val Core:Set<SpatialObjectType> =linkedSetOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE)
    }
}
