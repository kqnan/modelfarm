package com.example.modelfarm.monitor

import com.example.modelfarm.network.models.ApiResponse
import retrofit2.http.*

data class Overview(val metrics: List<Metric>?)
data class Metric(val metricName:String?, val metricCode:String?, val configured:Boolean,
                  val value:Double?, val unit:String?, val status:String?, val collectedAt:String?)
data class Session(val sessionId:String, val relayEnabled:Boolean, val lanUrl:String?, val lanProbeAgentId:String?)
data class DetectionSession(val streamId:String, val algoEpoch:Long, val wsUrl:String, val ticket:String, val outputMode:String?, val frameMetadataEnabled:Boolean?)
interface MonitorApi {
    @GET("environment-data/overview")
    suspend fun overview(@Query("farmSiteId") id:Int):ApiResponse<Overview>
    @POST("live/camera/open")
    suspend fun open(@Body body:Map<String,Int>):ApiResponse<Session>
    @POST("live/camera/relay")
    suspend fun relay(@Body body:Map<String,String>):ApiResponse<Boolean>
    @POST("live/camera/heartbeat")
    suspend fun heartbeat(@Body body:Map<String,String>):ApiResponse<Session>
    @POST("live/camera/close")
    suspend fun close(@Body body:Map<String,String>):ApiResponse<Session>
    @POST("live/detection-session")
    suspend fun detect(@Body body:Map<String,@JvmSuppressWildcards Any>):ApiResponse<DetectionSession>
}

class ApiFailure(val code:Int, message:String):Exception(message)
fun <T> ApiResponse<T>.checked():T? {
    if(code != 200 && code != 0) throw ApiFailure(code,message.orEmpty().take(70))
    return data
}
