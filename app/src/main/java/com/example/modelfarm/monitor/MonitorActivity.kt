package com.example.modelfarm.monitor

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.modelfarm.network.*
import com.example.modelfarm.network.models.*
import com.example.modelfarm.network.services.FarmApiService
import kotlinx.coroutines.*
import retrofit2.await

private val ink=Color(0xff15363b)
private val teal=Color(0xff08685c)

private val shape=RoundedCornerShape(14.dp)
private val warn=Color(0xffa43e10)

class MonitorActivity:ComponentActivity(){
    private val farm by lazy { RetrofitClient.create(applicationContext,FarmApiService::class.java) }
    private val api by lazy { RetrofitClient.create(applicationContext,MonitorApi::class.java) }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).isAppearanceLightStatusBars=true
        setContent { MaterialTheme(colorScheme=lightColorScheme(primary=teal,onSurface=ink)) {
            Surface(color=Color(0xfff3f7f6),modifier=Modifier.fillMaxSize()) { Monitor() }
        } }
    }

    @Composable private fun Monitor(){
        var farms by remember { mutableStateOf(listOf<Farm>()) }
        var sites by remember { mutableStateOf(listOf<FarmSite>()) }
        var cameras by remember { mutableStateOf(listOf<Device>()) }

        var farmId by rememberSaveable { mutableIntStateOf(-1) }
        var siteId by rememberSaveable { mutableIntStateOf(-1) }
        var selected by rememberSaveable { mutableIntStateOf(-1) }
        var reload by remember { mutableIntStateOf(0) }
        var attempt by remember { mutableIntStateOf(0) }
        val config=androidx.compose.ui.platform.LocalConfiguration.current
        val wide=config.screenWidthDp>=840 && config.screenHeightDp>=520
        val horizontal=config.screenWidthDp>config.screenHeightDp && !wide
        val (expanded,setExpanded)=videoFullscreen(horizontal)
        val online=networkAvailable()
        var disconnected by remember { mutableStateOf(!online) }
        LaunchedEffect(online){
            if(online && disconnected){farms=emptyList();reload++}
            disconnected=!online
        }
        var status by remember { mutableStateOf("正在加载农场…") }
        var env by remember { mutableStateOf("") }
        var expired by remember { mutableStateOf(false) }
        var active by remember { mutableStateOf(false) }
        fun describe(e:Exception):String {
            if(e is CancellationException) throw e
            if(e is ApiFailure && e.code==401 || e is retrofit2.HttpException && e.code()==401) {
                expired=true
                return "登录已过期"
            }
            return (e as? ApiFailure)?.message ?: "加载失败，请检查网络后刷新"
        }
        LaunchedEffect(Unit){
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
                active=true
                try { awaitCancellation() } finally { active=false }
            }
        }
        LaunchedEffect(reload){
            if(!online){status="网络已断开，联网后自动恢复";return@LaunchedEffect}
            try {
                farms=farm.getEnterpriseFarms().await().checked().orEmpty()
                if(farms.none{it.id==farmId}) farmId=farms.firstOrNull()?.id ?: -1
                if(farms.isEmpty()) status="当前企业没有农场"
            } catch(e:Exception){ status=describe(e) }
        }
        LaunchedEffect(farmId,farms,reload){
            sites=emptyList()
            if(farms.none{it.id==farmId}) return@LaunchedEffect
            status="正在加载鸡舍…"
            try {
                sites=farm.getFarmSites(farmId).await().checked().orEmpty()
                if(sites.none{it.id==siteId}) siteId=sites.firstOrNull()?.id ?: -1
                if(sites.isEmpty()) status="该农场没有养殖点"
            } catch(e:Exception){status=describe(e)}
        }
        val site=sites.find{it.id==siteId && it.farmId==farmId}
        var metrics by remember(siteId) { mutableStateOf(listOf<Metric>()) }
        LaunchedEffect(site,reload){
            cameras=emptyList()
            if(site==null) return@LaunchedEffect
            status="正在加载机位…"
            try {
                cameras=RetrofitClient.create(applicationContext,com.example.modelfarm.network.services.FarmSiteApiService::class.java).getFarmSiteCameras(site.id).await().checked().orEmpty()
                if(cameras.none{it.id==selected}) selected=(cameras.firstOrNull{it.status==1} ?: cameras.firstOrNull())?.id ?: -1
                status=if(cameras.isEmpty()) "该鸡舍暂无摄像头" else ""
            } catch(e:Exception){status=describe(e)}
        }
        LaunchedEffect(site,active,reload,online){
            metrics=emptyList()
            if(site==null || !active || !online) return@LaunchedEffect
            env="正在读取传感器…"
            while(isActive){
                try {
                    metrics=api.overview(site.id).checked()?.metrics.orEmpty().filter{it.configured}
                    env=if(metrics.isEmpty()) "尚未配置传感器" else ""
                } catch(e:Exception){ env=describe(e); metrics=emptyList() }
                delay(30000)
            }
        }
        if(expired){
            LaunchedEffect(Unit){
                AuthManager.getInstance(this@MonitorActivity).logout()
                startActivity(Intent(this@MonitorActivity,logins.login::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
            return
        }
        val camera=cameras.find{it.id==selected && it.siteId==siteId}
        val full=expanded && camera!=null
        val options=remember { getSharedPreferences("monitor_options",0) }
        var smart by remember { mutableStateOf(options.getBoolean("draw_boxes",true)) }
        var pad by rememberSaveable { mutableIntStateOf(-1) }
        BackHandler(full || pad>=0){
            when {
                pad>0 -> pad=0
                full -> {setExpanded(false); pad=-1}
                else -> pad=-1
            }
        }
        var jumpToVideo by remember {mutableIntStateOf(0)}
        val environment:@Composable ColumnScope.()->Unit={
                if(site!=null){
                    Text("环境监测  ·  "+site.name,fontWeight=FontWeight.Bold,color=ink)
                    if(!online) Text("网络已断开，联网后重新读取",color=warn) else if(env.isNotEmpty()) Text(env,color=warn)
                    val today=java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.CHINA).apply {
                        timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")
                    }.format(java.util.Date())
                    if(metrics.any{ (it.collectedAt?.take(10) ?: today) < today })
                        Text("含往日读数，请核对采集时间",color=warn,fontSize=13.sp)
                    metrics.chunked(2).forEach{pair->
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            pair.forEach { m ->
                                val abnormal=m.status!="NORMAL"
                                Column(Modifier.weight(1f).background(Color.White,shape).padding(12.dp)){
                                    Text(m.metricName ?: m.metricCode.orEmpty(),color=ink,fontSize=14.sp)
                                    val flag=if(m.value==null && m.status!="INVALID_RANGE") "暂无数据" else when(m.status){"WARNING"->"预警";"INVALID_RANGE"->"超出量程";"NORMAL"->"";else->"待核实"}
                                    val value=if(m.status=="INVALID_RANGE"||m.value==null) "—" else m.value.toString().removeSuffix(".0")+" "+m.unit.orEmpty()
                                    Text(value,color=if(abnormal) warn else teal,fontSize=20.sp,fontWeight=FontWeight.Bold)
                                    if(flag.isNotEmpty()) Text(flag,color=warn,fontSize=12.sp)
                                    Text(m.collectedAt?.replace('T',' ')?.take(19) ?: "暂无采集时间",fontSize=11.sp,color=Color.DarkGray)
                                }
                            }
                            if(pair.size==1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
        }
        var showEnvironment by rememberSaveable {mutableStateOf(false)}
        val details:@Composable ColumnScope.()->Unit={
                if(cameras.isNotEmpty()){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text("摄像头  ·  "+cameras.size+" 路",Modifier.weight(1f),fontWeight=FontWeight.Bold,color=ink)
                        if(!wide) Text("查看环境 ›",Modifier.clickable{showEnvironment=true}.padding(horizontal=6.dp,vertical=3.dp),color=teal,fontSize=14.sp)
                    }
                    CameraGrid(cameras,selected){selected=it; if(!wide) jumpToVideo++}
                    Column(Modifier.fillMaxWidth().background(Color(0xff0c2b40),shape)){
                        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("机位示意图",Modifier.weight(1f),color=Color.White,fontWeight=FontWeight.Bold)
                            Text(if(pad<0)"浮窗查看" else "嵌入页面",Modifier.clickable{pad=if(pad<0)1 else -1}.padding(10.dp),color=Color(0xff84e2eb))
                        }
                        if(pad<0){
                            val gridRows=(cameras.size+2)/3
                            val diagramWidth=if(wide) ((config.screenHeightDp-182-50*gridRows).coerceAtLeast(250)*400f/330f).dp else Dp.Unspecified
                            Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max=diagramWidth)){
                                PadDiagram(cameras,selected,siteId,site?.name.orEmpty()){selected=it;if(!wide)jumpToVideo++}
                            }
                        }
                    }
                }
                if(!wide) environment()
                Spacer(Modifier.height(18.dp))
            }

        Box(Modifier.fillMaxSize()){
        Row(Modifier.fillMaxSize()){
        val scroll=rememberScrollState()
        LaunchedEffect(jumpToVideo){if(jumpToVideo>0) scroll.animateScrollTo(0)}
        Column(Modifier.weight(0.6f).fillMaxHeight().background(if(full)Color.Black else Color(0xfff3f7f6)).then(if(full) Modifier.background(Color.Black)
            else Modifier.systemBarsPadding().verticalScroll(scroll).padding(horizontal=16.dp)),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(!full){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("‹  企业",Modifier.clickable { finish() }.padding(vertical=14.dp),color=teal)
                    Text("鸡舍监控",Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontWeight=FontWeight.Bold,fontSize=19.sp)
                    Text("刷新",Modifier.clickable { farms=emptyList();reload++ }.padding(10.dp),color=teal)
                }
                if(!wide || farms.size>1)Choice(farms.map{it.id to it.name},farmId){farmId=it}
                val names=sites.map{it.name}
                val prefix=names.reduceOrNull { a,b -> a.commonPrefixWith(b) }.orEmpty().substringBeforeLast("-","")
                val place=if(wide && farms.size==1) listOf(farms.first().name,prefix).filter{it.isNotBlank()}.joinToString(" · ") else prefix
                if(place.isNotBlank()) Text(place,color=ink,fontSize=14.sp,maxLines=1)
                Choice(sites.map{it.id to if(prefix.isBlank()) it.name else it.name.removePrefix(prefix+"-")+" 号舍"},siteId){siteId=it}
            }
            if(camera!=null && active){
                val available=(config.screenHeightDp-if(farms.size>1) 330 else 274).coerceAtLeast(210)
                val videoWidth=if(wide && !full) (available*16f/9f).dp else Dp.Unspecified
                Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max=videoWidth)){
                key(camera.id,attempt){
                    LivePane(api,camera,full,{setExpanded(!full); if(full && pad==0) pad=-1},{if(unavailable(camera.status)!=null)reload++ else attempt++},{expired=true},smart,{smart=it;options.edit().putBoolean("draw_boxes",it).apply()},{pad=1})
                }
                }
            } else if(!online) Text("网络已断开，联网后自动恢复",color=warn)
            else if(status.isNotBlank()) Text(status,color=ink)
            if(!full){
                if(wide) environment() else details()
            }
        }
        if(wide && !full){
            Column(Modifier.weight(0.4f).fillMaxHeight().systemBarsPadding().verticalScroll(rememberScrollState())
                .padding(end=16.dp,top=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=details)
        }
        }
        if(showEnvironment && site!=null){
            androidx.compose.ui.window.Dialog(onDismissRequest={showEnvironment=false},
                properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
                Surface(Modifier.systemBarsPadding().padding(12.dp).widthIn(max=540.dp).fillMaxWidth(),
                    color=Color(0xfff3f7f6),shape=shape){
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        environment()
                        TextButton(onClick={showEnvironment=false},modifier=Modifier.align(Alignment.End)){Text("返回直播")}
                    }
                }
            }
        }
        if(camera!=null && site!=null && (full || pad>=0))
            FloatingPad(pad.coerceAtLeast(0),{pad=it},cameras,selected,siteId,site.name){selected=it}
        }
    }
}

@Composable private fun Choice(items:List<Pair<Int,String>>,selected:Int,pick:(Int)->Unit){
    if(items.isEmpty()) return
    val state=rememberScrollState()
    val locations=remember(items){mutableMapOf<Int,Pair<Int,Int>>()}
    LaunchedEffect(selected,state.maxValue){
        kotlinx.coroutines.delay(50)
        locations[selected]?.let{(x,width)->
            if(x<state.value || x+width>state.value+state.viewportSize)
                state.animateScrollTo((x-(state.viewportSize-width)/2).coerceIn(0,state.maxValue))
        }
    }
    Row(Modifier.horizontalScroll(state),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        items.forEach{(id,name)->
            val on=selected==id
            Text(name,Modifier.onGloballyPositioned{locations[id]=it.positionInParent().x.toInt() to it.size.width}.clip(shape).background(if(on)teal else Color.White).clickable{pick(id)}
                .padding(horizontal=14.dp,vertical=10.dp),color=if(on)Color.White else ink,fontSize=14.sp)
        }
    }
}


@Composable private fun CameraGrid(cameras:List<Device>,selected:Int,pick:(Int)->Unit){
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val count=if(maxWidth>=345.dp)3 else 2
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            cameras.chunked(count).forEach{row->
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    row.forEach{device->
                        val on=device.id==selected
                        val suffix=when(device.status){2->" · 离线";3->" · 故障";else->""}
                        Box(Modifier.weight(1f).heightIn(min=44.dp).clip(shape)
                            .background(if(on) teal else Color.White)
                            .clickable{pick(device.id)}.padding(4.dp),contentAlignment=Alignment.Center){
                            Text(device.name+suffix,color=if(on) Color.White else if(suffix.isEmpty()) ink else warn,fontSize=13.sp)
                        }
                    }
                    repeat(count-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
}
