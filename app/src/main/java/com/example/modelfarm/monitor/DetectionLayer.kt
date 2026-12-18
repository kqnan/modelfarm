package com.example.modelfarm.monitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import com.example.modelfarm.network.ApiConfig
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.upstream.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import kotlin.math.abs

// FLV video timestamps precede ExoPlayer's zero-based clock. Inspect tag headers only.
class FlvClock:TransferListener {
    @Volatile var origin=-1L
    private val buf=ByteArray(16)
    private var count=0
    private var skip=13
    @Synchronized fun reset(){origin=-1;count=0;skip=13}
    override fun onTransferInitializing(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean){}
    override fun onTransferStart(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean){
        if(dataSpec.position==0L) reset()
    }
    override fun onTransferEnd(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean){}
    override fun onBytesTransferred(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean,bytesTransferred:Int){}
    @Synchronized fun feed(bytes:ByteArray,offset:Int,length:Int){
        var i=offset
        fun n(k:Int)=buf[k].toInt() and 255
        while(i<offset+length && origin<0){
            if(skip>0){
                val step=minOf(skip,offset+length-i)
                skip-=step;i+=step;continue
            }
            buf[count++]=bytes[i++]
            if(count<16) continue
            val size=n(1)*65536+n(2)*256+n(3)
            if(n(0)==9 && n(11) shr 4==1 && n(12)==1){
                val cts=(n(13)*65536+n(14)*256+n(15)) shl 8 shr 8
                origin=n(4)*65536L+n(5)*256L+n(6)+n(7)*16777216L+cts
                return
            }
            count=0
            skip=(size-1).coerceAtLeast(0)
        }
    }
}

class TimedSource(private val upstream:DataSource,private val clock:FlvClock):DataSource by upstream {
    override fun read(buffer:ByteArray,offset:Int,length:Int):Int{
        val got=upstream.read(buffer,offset,length)
        if(got>0 && clock.origin<0) clock.feed(buffer,offset,got)
        return got
    }
}
private val sockets=OkHttpClient.Builder().pingInterval(15,java.util.concurrent.TimeUnit.SECONDS).build()
// A late result may be held briefly. Never draw far-future boxes on an earlier image.
internal fun validOffset(deltaMs:Long)=deltaMs in -300L..95L

private data class Mark(val rect:Rect,val stop:Boolean)
private data class Frame(val time:Long,val w:Float,val h:Float,val marks:List<Mark>,val generation:String)

@Composable fun DetectionLayer(api:MonitorApi,id:Int,player:ExoPlayer,clock:FlvClock,crop:Boolean,label:(String)->Unit){
    var frame by remember { mutableStateOf<Frame?>(null) }
    LaunchedEffect(id){
        var retries=0
        while(isActive){
            if(retries==0)label("正在连接检测服务") else label("等待画框服务恢复…")
            val inbox=Channel<Frame>(120,kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
            var ws:WebSocket?=null
            var reason="检测连接中断"
            try{
                val s=api.detect(mapOf("deviceId" to id,"outputMode" to "metadata_only","protocolVersion" to 2)).checked() ?: error("session")
                if(s.outputMode!="metadata_only" || s.frameMetadataEnabled==false)
                    throw ApiFailure(400,"未确认元数据模式")
                val path=android.net.Uri.parse(s.wsUrl).path ?: "/ws/live/detection"
                val url=ApiConfig.BASE_URL.toHttpUrl().newBuilder().encodedPath(path)
                    .addQueryParameter("stream_id",s.streamId).addQueryParameter("detection_epoch",s.algoEpoch.toString())
                    .addQueryParameter("ticket",s.ticket).build()
                ws=sockets.newWebSocket(Request.Builder().url(url).build(),object:WebSocketListener(){
                    override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){inbox.close()}
                    override fun onClosed(webSocket:WebSocket,code:Int,reason:String){inbox.close()}
                    override fun onClosing(webSocket:WebSocket,code:Int,reason:String){ webSocket.close(1000,null);inbox.close() }
                    override fun onMessage(webSocket:WebSocket,text:String){
                        try{
                            val j=JSONObject(text)
                            if(j.optString("type")!="frame_meta" || j.optString("stream_id")!=s.streamId ||
                                j.optLong("detection_epoch")!=s.algoEpoch) return
                            val a=j.getJSONArray("detections")
                            val marks=List(a.length()){k->
                                val r=a.getJSONObject(k)
                                fun f(key:String)=r.getDouble(key).toFloat()
                                Mark(Rect(f("x1"),f("y1"),f("x2"),f("y2")),r.optBoolean("behavior_stop"))
                            }
                            val w=j.getInt("frame_width")
                            val h=j.getInt("frame_height")
                            if(w>0 && h>0) inbox.trySend(Frame(j.getLong("source_pts_ms"),w.toFloat(),h.toFloat(),marks,j.optString("publish_generation")))
                        }catch(_:org.json.JSONException){}
                    }
                })
                val frames=ArrayDeque<Frame>()
                var lastArrival=android.os.SystemClock.elapsedRealtime()
                var lastMatch=lastArrival
                var lastPosition=-1L
                var lastMove=lastArrival
                val retired=mutableSetOf<String>()
                while(isActive){
                    val now=android.os.SystemClock.elapsedRealtime()
                    // Drain the queue before painting, even if Compose skipped some frames.
                    var disconnected=false
                    while(true){
                        val result=inbox.tryReceive()
                        if(result.isClosed){disconnected=true;break}
                        val next=result.getOrNull() ?: break
                        if(next.generation in retired) continue
                        val prev=frames.lastOrNull()
                        if(prev!=null && prev.generation!=next.generation){
                            retired.add(prev.generation)
                            frames.clear()
                            frame=null
                        }
                        if(next.time<0) continue
                        frames.addLast(next)
                        if(frames.size>180) frames.removeFirst()
                        lastArrival=now
                    }
                    if(disconnected) break
                    if(now-lastArrival>10000L){reason="检测数据超时";break}
                    val position=player.currentPosition
                    if(position!=lastPosition){lastMove=now;lastPosition=position}
                    val origin=clock.origin
                    val pts=position+origin
                    val fresh=now-lastArrival<1000 && now-lastMove<1000
                    frame=if(origin<0 || !fresh) null else frames.minByOrNull{abs(it.time-pts)}
                        ?.takeIf { validOffset(it.time-pts) }
                    if(frame!=null){retries=0;lastMatch=now}
                    if(now-lastMatch>12000L){reason="检测时间未对齐";break}
                    label(frame?.let{if(it.marks.isEmpty()) "画框已开 · 暂未检测到目标" else "检测 · "+it.marks.size+" 个目标"} ?:
                        if(frames.isEmpty() || !fresh) "等待检测帧" else "等待时间同步")
                    delay(32)
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val code=(e as? ApiFailure)?.code ?: (e as? retrofit2.HttpException)?.code()
                if(code==401 || code==403){ label("检测授权失效，请重新登录");return@LaunchedEffect }
                reason=when{
                    e.message?.contains("未确认元数据")==true -> "此机位画框服务未就绪"
                    code!=null -> "检测服务异常 ($code)"
                    else -> "检测连接失败"
                }
            }
            finally{ws?.close(1000,null);inbox.cancel();frame=null}
            val seconds=listOf(2,4,8,15,30)[retries.coerceAtMost(4)]
            retries++
            label(reason+" · 自动重试中")
            delay(seconds*1000L)
        }
    }
    Canvas(Modifier.fillMaxSize()){
        val f=frame ?: return@Canvas
        val scale=if(crop) maxOf(size.width/f.w,size.height/f.h) else minOf(size.width/f.w,size.height/f.h)
        val x=(size.width-f.w*scale)/2
        val y=(size.height-f.h*scale)/2
        f.marks.forEach{
            val r=it.rect
            if(r.width>0 && r.height>0) drawRect(if(it.stop) Color.Red else Color(0xff63ffc4),
                Offset(x+r.left*scale,y+r.top*scale),Size(r.width*scale,r.height*scale),style=Stroke(1.5f.dp.toPx()))
        }
    }
}
