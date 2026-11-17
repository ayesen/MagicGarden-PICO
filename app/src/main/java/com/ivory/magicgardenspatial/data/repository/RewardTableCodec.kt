package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.progression.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Small strict JSON contract, JVM-testable without Android JSON stubs or a new dependency. */
class RewardTableCodec {
    fun decode(bytes:ByteArray):PlantRewardConfiguration {
        require(bytes.size<=MAX_BYTES) {"Reward table too large"}
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        return decode(text)
    }
    fun decode(text:String):PlantRewardConfiguration {
        require(text.length<=MAX_BYTES) {"Reward table too large"}
        val root=obj(Json(text).parse(),setOf("schemaVersion","stages"))
        require(number(root,"schemaVersion")==1) {"Unsupported reward table schema"}
        val stages=list(root["stages"]); require(stages.size<=128)
        val configuration=PlantRewardConfiguration.fromRewardTable(stages.map {value ->
            val stage=obj(value,setOf("id","requiredWork","rewards"))
            val rewards=list(stage["rewards"]);require(rewards.size in 1..16)
            PlantRewardStage(string(stage,"id"),number(stage,"requiredWork"),rewards.map(::reward))
        })
        require(configuration.persistenceKey().length<=60_000) {"Reward table definition too large"}
        return configuration
    }
    private fun reward(value:Any?):PlantReward {
        require(value is Map<*,*>)
        return when(value["type"]) {
            "unlock_plant" -> obj(value,setOf("type","plantId")).let {PlantReward.UnlockPlant(PlantTypeId(string(it,"plantId")))}
            "grant_seed" -> obj(value,setOf("type","plantId","quantity")).let {PlantReward.GrantSeeds(PlantTypeId(string(it,"plantId")),number(it,"quantity"))}
            "set_ivy_capacity" -> obj(value,setOf("type","capacity")).let {PlantReward.SetMagicIvyCapacity(number(it,"capacity"))}
            "add_ivy_capacity" -> obj(value,setOf("type","increment")).let {PlantReward.AddMagicIvyCapacity(number(it,"increment"))}
            "unlock_feature" -> obj(value,setOf("type","featureId")).let {PlantReward.UnlockFeature(FeatureId(string(it,"featureId")))}
            else -> throw IllegalArgumentException("Unknown reward type")
        }
    }
    private fun obj(value:Any?,fields:Set<String>):Map<*,*> {
        require(value is Map<*,*> && value.keys==fields) {"Missing or unknown reward table fields"};return value
    }
    private fun list(value:Any?):List<*> {require(value is List<*>);return value}
    private fun string(map:Map<*,*>,key:String):String {val value=map[key];require(value is String);return value}
    private fun number(map:Map<*,*>,key:String):Int {
        val value=map[key];require(value is Long && value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong());return value.toInt()
    }
    companion object {const val MAX_BYTES=256*1024}

    private class Json(private val source:String) {
        private var at=0
        fun parse():Any {val result=value(0);space();require(at==source.length) {"Trailing JSON data"};return result}
        private fun space() {while(at<source.length && source[at] in " \t\r\n") at++}
        private fun take(char:Char):Boolean {space();return if(at<source.length && source[at]==char) {at++;true} else false}
        private fun expect(char:Char) {require(take(char)) {"Expected '$char' in reward JSON"}}
        private fun value(depth:Int):Any {
            require(depth<=16) {"JSON nesting too deep"};space();require(at<source.length)
            return when(source[at]) {
                '{' -> {
                    at++;val result=linkedMapOf<String,Any>()
                    if(!take('}')) {do {val key=string();require(key !in result) {"Duplicate JSON field"};expect(':');result[key]=value(depth+1)} while(take(','));expect('}')}
                    result
                }
                '[' -> {
                    at++;val result=mutableListOf<Any>()
                    if(!take(']')) {do {result+=value(depth+1)} while(take(','));expect(']')}
                    result
                }
                '"' -> string()
                else -> {
                    val start=at
                    if(source[at]=='-') at++
                    require(at<source.length && source[at] in '0'..'9') {"Expected integer in reward JSON"}
                    if(source[at]=='0') at++ else while(at<source.length && source[at] in '0'..'9') at++
                    source.substring(start,at).toLongOrNull() ?: throw IllegalArgumentException("JSON integer overflow")
                }
            }
        }
        private fun string():String {
            expect('"');val result=StringBuilder()
            while(at<source.length) {
                val char=source[at++]
                if(char=='"') return result.toString()
                require(char.code>=32) {"Unescaped JSON control character"}
                if(char!='\\') result.append(char) else {
                    require(at<source.length)
                    result.append(when(val escaped=source[at++]) {
                        '"','\\','/' -> escaped
                        'b' -> '\b'
                        'f' -> '\u000C'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {require(at+4<=source.length);val hex=source.substring(at,at+4);require(hex.all {it in "0123456789abcdefABCDEF"});at+=4;hex.toInt(16).toChar()}
                        else -> throw IllegalArgumentException("Invalid JSON escape")
                    })
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }
    }
}
