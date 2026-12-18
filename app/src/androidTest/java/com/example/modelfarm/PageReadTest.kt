package com.example.modelfarm

import android.content.Intent
import android.util.Log
import android.view.*
import android.widget.*
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import com.example.modelfarm.network.AuthManager
import okhttp3.*
import org.json.*
import org.junit.Test
import org.junit.Assume.assumeTrue

/** Opt-in read checks against the Web proxy. Use only on a signed-in test device. */
class PageReadTest {
    @Test fun readPages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live")=="true")
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val token=requireNotNull(AuthManager.getInstance(c).getToken())
        val client=OkHttpClient.Builder().followRedirects(false).build()
        fun web(path:String):Any {
            val req=Request.Builder().url("http://124.71.97.178:8080/api/"+path).header("satoken",token).build()
            return client.newCall(req).execute().use {
                val json=JSONObject(it.body!!.string())
                check(json.getInt("code")==200){path}
                json.get("data")
            }
        }
        inst.uiAutomation
        val stats=web("enterprise/count") as JSONObject
        val enterprise=web("enterprise") as JSONObject
        val user=web("user") as JSONObject
        val farms=web("enterprise/farms") as JSONArray
        val farm=farms.getJSONObject(0)
        val sites=web("farm/sites?farmId="+farm.getInt("id")) as JSONArray
        for(i in 0 until sites.length()){
            val sid=sites.getJSONObject(i).getInt("id")
            val raw=web("farmSite/camera?farmSiteId=$sid") as JSONArray
            val cameras=com.example.modelfarm.network.RetrofitClient.create(c,com.example.modelfarm.network.services.FarmSiteApiService::class.java)
                .getFarmSiteCameras(sid).execute().body()!!.data!!
            check(cameras.map{it.id}==List(raw.length()){raw.getJSONObject(it).getInt("id")})
            val grid=com.example.modelfarm.monitor.resolveGrid(cameras,sid)
            Log.i("GridCheck","site=$sid count="+cameras.size+" door="+grid?.door+" points="+grid?.points?.map{it.device?.id}+" supplied="+cameras.any{it.properties?.containsKey("cameraGrid")==true})
        }
        if(InstrumentationRegistry.getArguments().getString("gridOnly")=="true")return
        val records=(web("device/page?pageNum=1&pageSize=100") as JSONObject).getJSONArray("records")
        val devices=List(records.length()){records.getJSONObject(it)}
        val sensor=devices.first{it.getInt("type")==2}
        val cam=devices.first{it.getInt("type")==1}
        val first=sites.getJSONObject(0).getInt("id")
        fun reading():Map<String,String>{
            val metrics=(web("environment-data/overview?farmSiteId=$first") as JSONObject).getJSONArray("metrics")
            return List(metrics.length()){metrics.getJSONObject(it)}.associate{
                it.getString("metricCode") to it.getString("value").removeSuffix(".0").plus(it.getString("unit"))
            }
        }
        fun averages(code:String,unit:String):Map<String,String>{
            val series=(web("environment-data/trends?farmSiteId=$first&metric=$code") as JSONObject).getJSONArray("series")
            return List(series.length()){series.getJSONObject(it)}.associate{period->
                val pts=period.getJSONArray("points")
                val xs=List(pts.length()){pts.getJSONObject(it)}.filter{
                    !it.optBoolean("imputed") && !it.optBoolean("outlier") &&
                    it.optString("qualityStatus") !in setOf("MISSING","IMPUTED","INVALID_RANGE","OUTLIER") && !it.isNull("value")
                }.map{it.getDouble("value")}
                period.getString("range") to if(xs.isEmpty())"—" else String.format(java.util.Locale.US,"%.1f",xs.average())+unit
            }
        }
        val errors=mutableListOf<String>()
        fun visit(name:String, id:Int=0, rows:Int?=null, expected:Map<Int,Any> = emptyMap(),submit:Int=0){
            val intent=Intent().setClassName(c,if(name.startsWith("."))c.packageName+name else name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("farm_id",farm.getInt("id"))
                .putExtra("farm_name",farm.getString("name")).putExtra("farm_site_id",id).putExtra("device_id",id)
            val a=inst.startActivitySync(intent)
            val video=name.contains("Live")||name.contains(".monitor")
            Thread.sleep(if(video)6500L else if(name.contains("Analysis"))4200L else 1800L)
            if(name==".DataAnalysisActivity"){
                val t=averages("temperature","℃")
                val h=averages("humidity","%")
                for((button,range) in listOf(R.id.btn_today to "today",R.id.btn_week to "sevenDays",R.id.btn_month to "month")){
                    if(range!="today"){
                        inst.runOnMainSync{a.findViewById<View>(button).performClick()}
                        Thread.sleep(3200)
                    }
                    inst.runOnMainSync{
                        val temp=a.findViewById<TextView>(R.id.tv_avg_temperature).text.toString()
                        val hum=a.findViewById<TextView>(R.id.tv_avg_humidity).text.toString()
                        Log.i("PageCheck","$range $temp $hum web="+t[range]+" "+h[range])
                        if(temp!=t[range] || hum!=h[range])errors.add(range)
                    }
                }
            }
            val info=mutableListOf<String>()
            if(video){
                val root=inst.uiAutomation.rootInActiveWindow
                for(key in listOf("播放","直播","画框","关框","机位","重试","失败","鸡舍",cam.getString("name")))
                    if(root?.findAccessibilityNodeInfosByText(key)?.isNotEmpty()==true)info.add(if(key==cam.getString("name"))"cameraMatch" else key)
            }
            inst.runOnMainSync {
                val counts=mutableListOf<Int>()
                fun walk(v:View){
                    if(v is com.google.android.exoplayer2.ui.PlayerView){
                        val p=v.player
                        info.add("playing="+p?.isPlaying+" size="+p?.videoSize?.width+" time="+p?.currentPosition)
                    }
                    if(v is RecyclerView)counts.add(v.adapter?.itemCount ?: -1)
                    if(v is TextView && v.id>0){
                        val field=runCatching{c.resources.getResourceEntryName(v.id)}.getOrDefault("")
                        if(field.matches(Regex("tv_(temperature|humidity|avg_temperature|avg_humidity|temperature_value|humidity_value|device_count|farm_count|alert_count|total_devices|online_devices|point_count|co2|air_quality_value|device_runtime|alarm_count|crop)|data_analysis_field_[1246]")))
                            info.add(field+"="+v.text.take(22))
                    }
                    if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i))
                }
                walk(a.window.decorView)
                if(video && info.none{it.startsWith("playing=true")}) errors.add(name+" playback")
                if(a.isFinishing||a.isDestroyed)errors.add(name+" closed")
                if(rows!=null && rows !in counts)errors.add(name+" rows expected "+rows)
                for((field,value) in expected){
                    if(a.findViewById<TextView>(field)?.text?.toString()!=value.toString())errors.add(name+" "+c.resources.getResourceEntryName(field))
                }
                if(submit!=0)a.findViewById<View>(submit).performClick()
                Log.i("PageCheck","$name $id rows=$counts fields="+expected.size+" "+info.joinToString()+" errors="+errors.size)
                a.finish()
            }
            Thread.sleep(250)
        }
        visit("company.CompanyListActivity",rows=1)
        visit("company.company_info",expected=mapOf(R.id.tv_company_name to enterprise.getString("name"),R.id.tv_enterprise_id to enterprise.getInt("id")))
        visit("personal.profile",expected=mapOf(R.id.tv_user_name to user.getString("username"),R.id.et_phone to user.getString("phone")))
        val home=reading()
        visit(".DashboardActivity",expected=mapOf(R.id.tv_temperature to home.getValue("temperature"), R.id.tv_humidity to home.getValue("humidity"), R.id.tv_alert_count to "未读 "+(web("notification/allNotDeleteAndNotRead") as JSONArray).length(),R.id.tv_device_count to "设备 "+stats.getInt("deviceCount"),R.id.tv_farm_count to "农场 "+farms.length()))
        visit("farm.farm_list",rows=farms.length())
        visit("farm.farm_detail",rows=sites.length())
        for(i in 0 until sites.length()){
            val site=sites.getJSONObject(i)
            val sid=site.getInt("id")
            val ds=web("farmSite/devices?farmSiteId="+sid) as JSONArray
            visit("farm.farm_point_detail",sid,ds.length(),mapOf(R.id.tv_crop to "存栏："+site.getInt("sum"),R.id.tv_online_devices to List(ds.length()){ds.getJSONObject(it)}.count{it.getInt("status")==1},R.id.tv_point_name to site.getString("name"),R.id.tv_total_devices to ds.length()))
        }
        visit(".DeviceListActivity",rows=records.length())
        visit(".DeviceManagementActivity",rows=records.length())
        visit(".DeviceDetailActivity",sensor.getInt("id"),expected=mapOf(R.id.tvTitle to sensor.getString("name")))
        visit(".OrderListActivity",rows=(web("order/list") as JSONArray).length())
        visit(".MessageNotificationActivity",rows=(web("notification/allNotDelete") as JSONArray).length())
        val env=reading()
        visit(".EnvironmentMonitoringActivity",expected=mapOf(R.id.tv_temperature_value to env.getValue("temperature"),R.id.tv_humidity_value to env.getValue("humidity"),R.id.tv_air_quality_value to env.getValue("pm25")))
        visit(".EnvironmentMonitoringEnhancedActivity",expected=mapOf(R.id.tv_temperature to env.getValue("temperature"),R.id.tv_humidity to env.getValue("humidity"),R.id.tv_co2 to env.getValue("co2")))
        visit(".DataAnalysisActivity")
        visit(".DataAnalysisEnhancedActivity",expected=mapOf(R.id.tv_total_devices to stats.getInt("deviceCount"),R.id.tv_online_devices to stats.getInt("onlineDeviceCount")))
        visit("logins.choose_company")
        visit("logins.register",submit=R.id.btnRegister)
        visit("logins.create_company",submit=R.id.btnCreate)
        visit("logins.join_company",submit=R.id.btnJoin)
        visit(".OrderCreateActivity",submit=R.id.btn_submit)
        visit(".monitor.MonitorActivity")
        visit(".LiveStreamActivity",cam.getInt("id"))
        check(errors.isEmpty()){errors.toString()}
    }
}
