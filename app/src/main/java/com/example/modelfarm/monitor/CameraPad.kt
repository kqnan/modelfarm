package com.example.modelfarm.monitor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.example.modelfarm.network.models.Device
import kotlin.math.roundToInt

internal data class Pin(val x:Float,val y:Float,val ceiling:Boolean,val edge:Int)

internal data class GridPoint(val pin:Pin,val number:String,val device:Device?)
internal data class HouseGrid(val door:String,val points:List<GridPoint>)

// The layout can be attached to any one camera. Never infer a match from the display name.
internal fun resolveGrid(devices:List<Device>,site:Int):HouseGrid? {
    val grid=devices.firstNotNullOfOrNull{it.properties?.get("cameraGrid") as? Map<*,*>} ?: return null
    if((grid["siteId"] as? Number)?.toDouble()!=site.toDouble())return null
    val door=grid["door"] as? String ?: return null
    if(door !in setOf("left","right","top","bottom"))return null
    val prefix=grid["prefix"] as? String ?: return null
    val rows=grid["rows"] as? List<*> ?: return null
    val h=rows.size
    val w=(rows.firstOrNull() as? List<*>)?.size ?: return null
    if(w !in 3..32 || h !in 3..32)return null
    val streams=devices.filter{it.siteId==site && !it.streamId.isNullOrEmpty()}.groupBy{it.streamId}
    val seen=mutableSetOf<String>()
    val points=mutableListOf<GridPoint>()
    for((y,row) in rows.withIndex()){
        if(row !is List<*> || row.size!=w)return null
        for((x,value) in row.withIndex()){
            if(value==".")continue
            if(value !is String || !value.matches(Regex("[1-9][0-9]{0,2}")) || value.toInt()>254 || !seen.add(value))return null
            val device=streams[prefix+value]?.singleOrNull()
            val tx=x.toFloat()/(w-1)
            val ty=y.toFloat()/(h-1)
            val pin=when{
                y==0 -> Pin(100+200*tx,65f,false,0)
                y==h-1 -> Pin(100+200*tx,235f,false,2)
                x==0 -> Pin(70f,95+110*ty,false,3)
                x==w-1 -> Pin(330f,95+110*ty,false,1)
                else -> Pin(88+224*tx,102+96*ty,true,0)
            }
            points+=GridPoint(pin,device?.let{(devices.indexOf(it)+1).toString()} ?: value,device)
        }
    }
    return HouseGrid(door,points).takeIf{points.any{it.device!=null}}
}

internal fun layoutPins(devices:List<Device>,site:Int):List<Pin>{
    fun Device.num(key:String)=properties?.get(key)?.toString()?.toFloatOrNull()?.takeIf{it.isFinite()}
    fun overhead(c:Device)=site==2 || site==22 || c.properties?.get("mapMount")=="ceiling"
    val (tops,walls)=devices.partition(::overhead)
    fun edge(c:Device)=c.num("mapEdge")?.toInt()?.takeIf{it in 0..3} ?: (walls.indexOf(c) % 4)
    return devices.map { c ->
        val ceiling=overhead(c)
        val side=if(ceiling) 0 else edge(c)
        val peers=if(ceiling) tops else walls.filter{edge(it)==side}
        val index=peers.indexOf(c)
        val t=(index+1f)/(peers.size+1)
        val x=when{
            ceiling && peers.size>2 -> 95f+210f*index/(peers.size-1)
            side==1 -> 330f
            side==3 -> 70f
            else -> 70f+260*t
        }
        val y=when{ceiling->150f;side==0->65f;side==2->235f;else->65f+170*t}
        Pin((c.num("mapX")?:x).coerceIn(30f,370f),(c.num("mapY")?:y).coerceIn(30f,270f),ceiling,side)
    }
}

private val cyan=Color(0xff84e2eb)
private val amber=Color(0xffffce72)
private val panel=Color(0xff0c2b40)
private val rim=RoundedCornerShape(17.dp)

@Composable internal fun PadDiagram(devices:List<Device>,selected:Int,site:Int,name:String,pick:(Int)->Unit){
    val grid=remember(devices,site){resolveGrid(devices,site)}
    val points=remember(devices,site){grid?.points ?: layoutPins(devices,site).mapIndexed{i,p->GridPoint(p,(i+1).toString(),devices[i])}}
    val pins=points.map{it.pin}
    val door=grid?.door ?: "left"
    val doorCenter=when(door){
        "top"->Offset(200f,65f)
        "bottom"->Offset(200f,235f)
        "right"->Offset(330f,150f)
        else->Offset(70f,150f)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(400f/330f)){
        Canvas(Modifier.fillMaxSize()){
            val u=size.width/400
            scale(u,u,Offset.Zero){
                drawRoundRect(Color(0xff143d52),Offset(70f,65f),Size(260f,170f),CornerRadius(24f))
                drawRoundRect(cyan.copy(alpha=.7f),Offset(70f,65f),Size(260f,170f),CornerRadius(24f),Stroke(2f))
                if(pins.all{it.ceiling}) drawLine(cyan.copy(alpha=.45f),Offset(90f,150f),Offset(310f,150f),2f,
                    pathEffect=PathEffect.dashPathEffect(floatArrayOf(5f,5f)))
                translate(doorCenter.x-70f,doorCenter.y-150f){
                rotate(when(door){"top"->90f;"right"->180f;"bottom"->270f;else->0f},Offset(70f,150f)){
                drawLine(panel,Offset(70f,130f),Offset(70f,170f),6f)
                drawLine(cyan,Offset(70f,130f),Offset(42f,130f),2f)
                drawArc(cyan,90f,90f,false,Offset(42f,102f),Size(56f,56f),style=Stroke(2f))
                }}
                pins.forEachIndexed{i,p->
                    val on=points[i].device?.id==selected
                    val center=Offset(p.x,p.y)
                    val color=if(on) amber else if(points[i].device==null) Color.Gray else cyan
                    if(on) drawCircle(amber.copy(alpha=.24f),25f,center)
                    if(p.ceiling) drawCircle(color,15f,center)
                    else rotate(p.edge*90f,center){
                        drawArc(color,0f,180f,true,center-Offset(18f,18f),Size(36f,36f))
                        drawLine(color,center-Offset(18f,0f),center+Offset(18f,0f),3f,StrokeCap.Round)
                    }
                    val lens=if(p.ceiling)center else center+listOf(Offset(0f,7f),Offset(-7f,0f),Offset(0f,-7f),Offset(7f,0f))[p.edge]
                    drawCircle(panel,5f,lens)
                    drawCircle(Color.White,2f,lens)
                }
            }
        }
        val unit=maxWidth/400
        val hit=minOf(46.dp,unit*51)
        val font=with(LocalDensity.current){(unit*18).toSp()}
        val doorLabel=when(door){"top"->Offset(223f,23f);"bottom"->Offset(223f,250f);"right"->Offset(345f,166f);else->Offset(39f,166f)}
        Text("门",Modifier.offset(unit*doorLabel.x,unit*doorLabel.y),color=cyan,fontSize=font)
        pins.forEachIndexed{i,p->
            val d=points[i].device ?: return@forEachIndexed
            val on=d.id==selected
            Box(Modifier.offset(unit*p.x-hit/2,unit*p.y-hit/2).size(hit)
                .semantics{contentDescription=d.name;this.selected=on}
                .clickable{pick(d.id)})
            val y=if(p.ceiling)p.y-34 else if(p.y<150) p.y-24 else p.y+30
            Box(Modifier.offset(unit*(p.x-22),unit*(y-15)).size(unit*44,unit*30).clickable { pick(d.id) },contentAlignment=Alignment.Center){
                Text(points[i].number,color=if(on)amber else Color.White,fontSize=font,fontWeight=FontWeight.Bold)
            }
        }
        Text((if(grid!=null && points.none{it.device?.id==selected})"当前机位未定位" else name)+"  ·  "+devices.find{it.id==selected}?.name.orEmpty(),
            Modifier.align(Alignment.BottomCenter).padding(bottom=unit*12),color=amber,fontSize=font,maxLines=1)
    }
}

@Composable internal fun FloatingPad(mode:Int,change:(Int)->Unit,devices:List<Device>,selected:Int,
                                    site:Int,name:String,pick:(Int)->Unit){
    val prefs=LocalContext.current.getSharedPreferences("camera-pad",0)
    var right by rememberSaveable{mutableStateOf(prefs.getBoolean("right",true))}
    var fraction by rememberSaveable{mutableFloatStateOf(prefs.getFloat("y",0.78f))}
    var dx by remember{mutableFloatStateOf(0f)}
    var dragging by remember{mutableStateOf(false)}
    var velocity by remember{mutableStateOf(Offset.Zero)}
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(start=6.dp,end=6.dp,top=16.dp,bottom=58.dp)){
        if(maxHeight<92.dp || maxWidth<96.dp) return@BoxWithConstraints
        val w=when(mode){0->96.dp;1->minOf(267.dp,maxWidth);else->minOf(476.dp,maxWidth)}
            .coerceAtMost((maxHeight-44.dp)*400f/330f)
        val h=44.dp+if(mode==0)0.dp else w*330f/400f
        val xmax=with(LocalDensity.current){(maxWidth-w).toPx().coerceAtLeast(0f)}
        val ymax=with(LocalDensity.current){(maxHeight-h).toPx().coerceAtLeast(0f)}
        val base=if(right)xmax else 0f
        val x by animateFloatAsState((base+dx).coerceIn(0f,xmax),if(dragging)snap() else spring(.84f,410f),label="dock")
        val y by animateFloatAsState(fraction*ymax,if(dragging)snap() else spring(.9f,360f),label="glide")
        val handle=Modifier.pointerInput(mode,xmax,ymax,right){
            detectDragGestures(onDragStart={dragging=true;velocity=Offset.Zero},onDragEnd={
                right=base+dx+velocity.x*.12f>=xmax/2
                if(ymax>0) fraction=(fraction+velocity.y*.08f/ymax).coerceIn(0f,1f)
                dragging=false;dx=0f
                prefs.edit().putBoolean("right",right).putFloat("y",fraction).apply()
            },onDragCancel={dragging=false;dx=0f}){event,delta->
                event.consume()
                val elapsed=(event.uptimeMillis-event.previousUptimeMillis).coerceAtLeast(4)
                velocity=velocity*.6f+delta*(400f/elapsed)
                dx=(dx+delta.x).coerceIn(-base,xmax-base)
                if(ymax>0) fraction=(fraction+delta.y/ymax).coerceIn(0f,1f)
            }
        }
        Column(Modifier.offset{IntOffset(x.coerceIn(0f,xmax).roundToInt(),y.coerceIn(0f,ymax).roundToInt())}
            .width(w).clip(rim).background(panel).border(1.dp,cyan,rim)
            .clickable(interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},indication=null){}){
            Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.weight(1f).fillMaxHeight().then(handle).clickable{if(mode==0)change(1)},contentAlignment=Alignment.Center){
                    Text(if(mode==0)"◎ 机位图" else "⠿ 机位示意图",color=Color.White,fontSize=14.sp,fontWeight=FontWeight.Bold)
                }
                if(mode!=0){
                    Text(if(mode==1)"展开" else "还原",Modifier.clickable{change(if(mode==1)2 else 1)}.padding(10.dp),color=cyan,fontSize=14.sp)
                    Text("收起",Modifier.clickable{change(0)}.padding(10.dp),color=cyan,fontSize=14.sp)
                }
            }
            if(mode!=0) PadDiagram(devices,selected,site,name,pick)
        }
    }
}
