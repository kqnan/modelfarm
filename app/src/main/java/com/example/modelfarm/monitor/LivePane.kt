package com.example.modelfarm.monitor

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.example.modelfarm.network.models.Device
import com.google.android.exoplayer2.*
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.*
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.concurrent.TimeUnit

@Composable internal fun networkAvailable():Boolean {
    val context=LocalContext.current
    val manager=remember(context){context.getSystemService(android.net.ConnectivityManager::class.java)}
    var online by remember(manager){mutableStateOf(manager.activeNetwork!=null)}
    DisposableEffect(manager){
        val callback=object:android.net.ConnectivityManager.NetworkCallback(){
            override fun onAvailable(network:android.net.Network){online=true}
            override fun onLost(network:android.net.Network){online=manager.activeNetwork!=null}
        }
        manager.registerDefaultNetworkCallback(callback)
        online=manager.activeNetwork!=null
        onDispose{manager.unregisterNetworkCallback(callback)}
    }
    return online
}

internal fun unavailable(status:Int):String?=when(status){
    2 -> "摄像头离线，请检查设备或切换机位"
    3 -> "摄像头故障，请切换机位"
    else -> null
}

internal fun candidates(camera:Device):List<String> = listOfNotNull(camera.pushName,camera.url).mapNotNull { raw->
    val rtmp=raw.startsWith("rtmp://",true)
    val url=(if(rtmp) "http://"+raw.substringAfter("://") else raw).toHttpUrlOrNull() ?: return@mapNotNull null
    if(url.username.isNotEmpty() || url.password.isNotEmpty()) return@mapNotNull null
    url.newBuilder().apply{
        if(rtmp) port(8080)
        if(!url.encodedPath.endsWith(".flv",true)) encodedPath(url.encodedPath+".flv")
    }.build().toString()
}.distinct()

private suspend fun direct(session:Session):String? = withContext(Dispatchers.IO){
    val url=session.lanUrl?.toHttpUrlOrNull() ?: return@withContext null
    if(url.host!="192.168.110.132" || url.username.isNotEmpty() || url.password.isNotEmpty()) return@withContext null
    val agent=session.lanProbeAgentId ?: return@withContext url.toString()
    val health=url.resolve("../health.json") ?: return@withContext null
    val client=OkHttpClient.Builder().callTimeout(500,TimeUnit.MILLISECONDS).followRedirects(false).build()
    try{
        client.newCall(Request.Builder().url(health).build()).execute().use{
            val body=JSONObject(it.body?.string().orEmpty())
            if(it.isSuccessful && body.optString("service")=="edge" && body.optString("agentId")==agent) url.toString() else null
        }
    }catch(e:Exception){null}
}

// Retry short transport failures without discarding the active player or session.
private suspend fun maintain(action:suspend ()->Unit) {
    for (attempt in 0..2) {
        try {
            action()
            return
        } catch (e:CancellationException) { throw e }
        catch (e:Exception) {
            if (attempt==2 || (e as? ApiFailure)?.code in listOf(401,403)) throw e
            delay(if(attempt==0) 700L else 1600L)
        }
    }
}

@Composable
fun LivePane(api:MonitorApi, camera:Device,full:Boolean,toggle:()->Unit,retry:()->Unit,expired:()->Unit,ai:Boolean,setAi:(Boolean)->Unit,showPad:(()->Unit)?=null){
    val context=LocalContext.current
    val online=networkAvailable()
    val player=remember { ExoPlayer.Builder(context).build() }
    var clock by remember { mutableStateOf(FlvClock()) }
    var recovery by remember { mutableIntStateOf(0) }
    var label by remember { mutableStateOf("正在开启摄像头…") }
    var playing by remember { mutableStateOf(false) }
    var aiText by remember(ai,playing,clock) { mutableStateOf("") }
    val failures=remember { kotlinx.coroutines.channels.Channel<Unit>(1) }
    DisposableEffect(player){
        player.addListener(object:Player.Listener{
            override fun onRenderedFirstFrame(){ playing=true }
            override fun onPlayerError(error:PlaybackException){ failures.trySend(Unit) }
            override fun onPlaybackStateChanged(state:Int){ if(state==Player.STATE_ENDED) failures.trySend(Unit) }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(camera.id,recovery,online){
        if(!online || unavailable(camera.status)!=null){
            playing=false
            player.stop()
            label=if(!online)"网络已断开，联网后自动恢复" else unavailable(camera.status).orEmpty()
            return@LaunchedEffect
        }
        delay(180) // Avoid opening sessions for intermediate taps.

        var receivedVideo=false
        var retrySession=false
        var session:Session?=null
        try {
            // Finish an in-flight open even when switching so the new session can be closed.
            label="正在开启摄像头…"
            withContext(NonCancellable){session=api.open(mapOf("deviceId" to camera.id)).checked()}
            ensureActive()
            val s=session ?: error("open")
            val body=mapOf("sessionId" to s.sessionId)
            coroutineScope {
                launch{
                    while(isActive){
                        delay(30000)
                        maintain { api.heartbeat(body).checked() }
                    }
                }
                val lan=direct(s)
                val cloud=candidates(camera)
                var leased=false
                var started=false
                // Retry the preferred FLV endpoint before trying a slower fallback.
                val routes=listOfNotNull(lan)+cloud.take(1)+cloud
                for((index,url) in routes.withIndex()){
                    ensureActive()
                    if(url!=lan && s.relayEnabled && !leased){
                        label="正在申请公网中转…"
                        maintain { check(api.relay(body).checked()!=false) }
                        leased=true
                        launch{
                            while(isActive){
                                delay(8000)
                                maintain { check(api.relay(body).checked()!=false) }
                            }
                        }
                        delay(600)
                    }
                    val route=if(url==lan)"局域网" else "公网"
                    label=route+"连接中…"
                    playing=false
                    player.stop()
                    failures.tryReceive()
                    if(index>0) delay(650)
                    val attemptClock=FlvClock()
                    clock=attemptClock
                    val factory=DefaultHttpDataSource.Factory().setConnectTimeoutMs(4500)
                        .setReadTimeoutMs(7000).setTransferListener(attemptClock)
                    player.setMediaSource(ProgressiveMediaSource.Factory(DataSource.Factory { TimedSource(factory.createDataSource(),attemptClock) }).createMediaSource(MediaItem.fromUri(url)))
                    player.prepare()
                    player.play()
                    withTimeoutOrNull(if(url==lan) 3500L else 10000L){
                        while(!playing && failures.tryReceive().isFailure) delay(100)
                    }
                    if(playing){
                        receivedVideo=true
                        started=true
                        label=route+"直播"
                        var last=player.currentPosition
                        var idle=0
                        while(isActive && failures.tryReceive().isFailure){
                            delay(1000)
                            val now=player.currentPosition
                            idle=if(now==last) idle+1 else 0
                            last=now
                            if(idle>=3) label="正在缓冲…" else label=route+"直播"
                            if(idle>=7) break
                        }
                        playing=false
                        label="视频中断，正在重连…"
                    }
                }
                throw ApiFailure(-1,if(started)"播放中断，请重试" else "暂时没有视频，请重试")
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){
            val code=(e as? ApiFailure)?.code ?: (e as? retrofit2.HttpException)?.code()
            if(code==401) expired()
            retrySession=code !in listOf(401,403,404) && (receivedVideo || recovery<3)
            label=(e as? ApiFailure)?.message ?: "连接失败，请重试"
            playing=false
            player.stop()
        } finally {
            val id=session?.sessionId
            if(!id.isNullOrEmpty()) withContext(NonCancellable){
                withTimeoutOrNull(6500){
                    repeat(2){
                        try{api.close(mapOf("sessionId" to id)).checked();return@withTimeoutOrNull}
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){delay(500)}
                    }
                }
            }
        }
        if(retrySession){
            label="连接中断，正在恢复…"
            delay(if(receivedVideo) 1000L else 1200L*(1 shl recovery.coerceAtMost(3)))
            recovery++
        }
    }
    // Preserve the camera's full field of view in portrait, and remember each mode independently.
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var portraitFill by remember { mutableStateOf(false) }
    var landscapeFill by remember { mutableStateOf(true) }
    val fill = if (landscape) landscapeFill else portraitFill
    val crop=full && fill
    var controls by remember(full){mutableStateOf(true)}
    LaunchedEffect(full,playing,controls,fill,ai){
        if(full && playing && controls){ delay(4000);controls=false }
    }
    val showControls=!full || controls || !playing
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(if(full)0.dp else 15.dp)).background(Color(0xff102b30))){
        val actions:@Composable ()->Unit={
            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth().background(if(full) Color(0x99000000) else Color.Transparent).then(if(full)Modifier.displayCutoutPadding() else Modifier).padding(start=12.dp)){
                Text(camera.name,Modifier.weight(1f),maxLines=1,color=Color.White,fontSize=13.sp)
                if(full) TextButton(onClick={if(landscape) landscapeFill=!fill else portraitFill=!fill}){Text(if(fill)"看全画面" else "铺满屏幕",color=Color.White)}
                TextButton(onClick={setAi(!ai)}){Text(if(ai)"关闭画框" else "开启画框",color=Color(0xff8de7c5))}
                TextButton(onClick=retry){Text("重试",color=Color.White)}
                TextButton(onClick=toggle){Text(if(full)"退出" else "全屏",color=Color.White)}
            }
        }
        Box(if(full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f/9f)){
            AndroidView(factory={ PlayerView(it).apply{
                useController=false
                keepScreenOn=false
                this.player=player
                layoutParams=ViewGroup.LayoutParams(-1,-1)
            } },update={
                it.keepScreenOn=playing
                it.resizeMode=if(crop) com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            },modifier=Modifier.fillMaxSize())
            if(full) Box(Modifier.fillMaxSize().clickable{controls=!controls}) else if(showPad!=null) Box(Modifier.fillMaxSize().clickable(onClickLabel="打开机位图"){showPad()})
            if(!playing) Box(Modifier.fillMaxSize().background(Color(0xe60c2b40)),contentAlignment=Alignment.Center){
                Text(label,Modifier.padding(12.dp),color=Color.White)
            }
            if(ai && playing) key(clock){ DetectionLayer(api,camera.id,player,clock,crop){aiText=it} }
            if(playing && showControls) Text(if(ai && aiText.isNotEmpty() && !label.contains("缓冲")) aiText else label,Modifier.align(Alignment.TopStart).background(Color(0x99000000)).padding(6.dp),color=Color.White,fontSize=12.sp)
            if(full && showControls) Box(Modifier.align(Alignment.BottomCenter)){actions()}
        }
        if(!full) actions()
    }
}
