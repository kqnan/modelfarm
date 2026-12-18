package com.example.modelfarm.monitor

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.modelfarm.network.services.FarmSiteApiService
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.modelfarm.network.AuthManager
import com.example.modelfarm.network.RetrofitClient
import com.example.modelfarm.network.models.Device
import com.example.modelfarm.network.services.DeviceApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import retrofit2.await

/** Both device lists share the monitoring screen's session and FLV player. */
abstract class CameraActivity : AppCompatActivity() {
    private var revision by mutableIntStateOf(0)
    protected fun loadStreamUrl() { revision++ }
    protected abstract fun editSecret(camera: Device)

    private fun loginAgain() {
        AuthManager.getInstance(this).logout()
        startActivity(Intent(this, logins.login::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val siteApi = RetrofitClient.create(applicationContext, FarmSiteApiService::class.java)
        val devices = RetrofitClient.create(applicationContext, DeviceApiService::class.java)
        val api = RetrofitClient.create(applicationContext, MonitorApi::class.java)
        setContent {
            var id by rememberSaveable { mutableIntStateOf(intent.getIntExtra("device_id",-1)) }
            var peers by remember { mutableStateOf(emptyList<Device>()) }
            var siteName by remember { mutableStateOf("当前鸡舍") }
            val options=remember { getSharedPreferences("monitor_options",0) }
            var smart by remember { mutableStateOf(options.getBoolean("draw_boxes",true)) }
            var pad by rememberSaveable { mutableIntStateOf(0) }
            var camera by remember { mutableStateOf<Device?>(null) }
            var message by remember { mutableStateOf("") }
            var stopped by remember { mutableStateOf(false) }
            var active by remember { mutableStateOf(false) }
            val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val (full,setFull) = videoFullscreen(landscape)
            LaunchedEffect(Unit) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    active = true
                    try { awaitCancellation() } finally { active = false }
                }
            }
            val online=networkAvailable()
            LaunchedEffect(revision,id,online) {
                if(!online){
                    if(camera?.id!=id)camera=null
                    message="网络已断开，联网后自动恢复"
                    return@LaunchedEffect
                }
                camera = null
                message = "正在读取摄像头…"
                try {
                    camera = devices.getDevice(id).await().checked()?.takeIf { it.id == id }
                    if(camera==null) setFull(false)
                    if (camera == null) message = "未找到所选摄像头"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    setFull(false)
                    if ((e is ApiFailure && e.code == 401) || (e is retrofit2.HttpException && e.code() == 401)) loginAgain()
                    else message = "无法读取设备，请检查网络后重试"
                }
            }
            val siteId=camera?.siteId
            LaunchedEffect(siteId) {
                if(siteId==null || peers.firstOrNull()?.siteId==siteId) return@LaunchedEffect
                peers=emptyList()
                try {
                    peers=siteApi.getFarmSiteCameras(siteId).await().checked().orEmpty()
                    siteName=siteApi.getFarmSite(siteId).await().checked()?.name ?: "当前鸡舍"
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { siteName="当前鸡舍" }
            }
            BackHandler(full || pad!=0) { if(pad!=0) pad=0 else setFull(false) }
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xff08685c))) {
                Box(Modifier.fillMaxSize()){
                Column(Modifier.fillMaxSize().background(if (full) Color.Black else Color(0xfff3f7f6))
                    .then(if(full) Modifier else Modifier.systemBarsPadding()).padding(if (full || landscape) 0.dp else 14.dp)) {
                    val item = camera
                    if (!full) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(onClick = { finish() }) { Text("‹  返回设备") }
                        if (item != null && !item.url.isNullOrBlank())
                            TextButton(onClick = { editSecret(item) }) { Text("更新密钥") }
                        TextButton(onClick = { stopped = !stopped }) { Text(if(stopped) "开始播放" else "停止播放") }
                    }
                    when {
                        stopped -> Text("已停止播放", Modifier.padding(16.dp))
                        item == null -> {
                            Text(message, Modifier.padding(16.dp))
                            TextButton(onClick = { loadStreamUrl() }) { Text("重新加载") }
                        }
                        active -> key(item.id,revision){ LivePane(api, item, full,
                            { setFull(!full) },
                            { loadStreamUrl() }, ::loginAgain,smart,{smart=it;options.edit().putBoolean("draw_boxes",it).apply()},if(peers.isEmpty()) null else ({pad=1})) }
                    }
                }
                if(siteId!=null && !stopped && peers.any{it.id==id})
                    FloatingPad(pad,{pad=it},peers,id,siteId,siteName){id=it}
                }
            }
        }
    }
}
