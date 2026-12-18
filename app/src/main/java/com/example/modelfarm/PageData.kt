package com.example.modelfarm

import android.content.Intent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.*
import androidx.recyclerview.widget.*
import com.example.modelfarm.network.*
import com.example.modelfarm.network.models.*
import com.example.modelfarm.network.services.*
import com.example.modelfarm.monitor.*
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.*
import retrofit2.await
import retrofit2.http.*
import java.util.Locale

data class Trend(val series:List<Period>?)
data class Period(val range:String,val points:List<Point>?)
data class Point(val time:String?,val value:Double?,val outlier:Boolean,val imputed:Boolean,val qualityStatus:String?)
data class Summary(val content:String?,val dataEndTime:String?,val generatedAt:String?) {
    fun display(latest:String?):String {
        val end=dataEndTime?.take(10)?.takeIf{it.isNotBlank()}
        if(content.isNullOrBlank())return "暂无分析结果"
        if(end==null)return "未提供分析截止日期，以下内容仅供参考\n$content"
        if(latest!=null && end<latest)
            return "分析已过期（截至 $end），最新采样为 $latest。请以趋势数据为准。"
        return "截至 $end\n$content"
    }
}
interface History {
    @GET("environment-data/trends")
    suspend fun series(@Query("farmSiteId") site:Int,@Query("metric") metric:String):ApiResponse<Trend>
    @GET("environment-data/analysis")
    suspend fun analysis(@Query("farmSiteId") site:Int,@Query("metric") metric:String,@Query("range") range:String):ApiResponse<Summary>
}

private typealias Page=AppCompatActivity
private inline fun <reified T> Page.api()=RetrofitClient.create(applicationContext,T::class.java)
private fun Page.text(id:Int,s:Any?) { findViewById<TextView>(id)?.text=s?.toString()?.takeIf{it.isNotBlank()} ?: "—" }
private fun Page.jump(to:Class<*>)=startActivity(Intent(this,to))
private suspend fun <T> optional(block:suspend ()->T):T?=try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}
private suspend fun Page.sites(id:Int)=api<FarmApiService>().getFarmSites(id).await().checked().orEmpty()
private suspend fun Page.firstSite()=api<FarmApiService>().getEnterpriseFarms().await().checked()?.firstOrNull()?.let{sites(it.id).firstOrNull()}
private suspend fun Page.metrics(id:Int)=api<MonitorApi>().overview(id).checked()?.metrics.orEmpty().filter{it.configured}.associateBy{it.metricCode}
private fun Metric?.display()=when{
    this==null -> "未配置"
    status=="INVALID_RANGE" -> "超出量程"
    value==null -> "—"
    else -> value.toString().removeSuffix(".0")+unit.orEmpty()
}
private fun Metric?.state()=when(this?.status){"NORMAL"->"正常";"WARNING"->"预警";"INVALID_RANGE"->"超出量程";else->"—"}
private fun Page.periodic(load:suspend ()->Unit) {
    lifecycleScope.launch {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive){
                try {load()}catch(e:CancellationException){throw e}catch(_:Exception){
                    Toast.makeText(this@periodic,"读取失败，请检查网络或重新登录",Toast.LENGTH_SHORT).show()
                }
                delay(30000)
            }
        }
    }
}
fun interface Rows { fun show(items:List<farm.farm_list.Farm>) }

fun interface DeviceRows { fun show(items:List<Device>?) }

object PageData {
    @JvmStatic fun devices(a:Page, rows:DeviceRows):Job=a.lifecycleScope.launch {
        val result=optional {
            val api=a.api<DeviceApiService>()
            val items=linkedMapOf<Int,Device>()
            var number=1
            do {
                val page=requireNotNull(api.getDeviceList(number,100).await().checked())
                val before=items.size
                page.records.forEach{items[it.id]=it}
                if(items.size>=page.total)break
                check(items.size>before && number<page.pages)
                number++
            } while(true)
            items.values.toList()
        }
        rows.show(result)
    }

    @JvmStatic fun dashboard(a:Page)=with(a){
        listOf(R.id.tv_farm_count to farm.farm_list::class.java,R.id.tv_device_count to DeviceListActivity::class.java,
            R.id.tv_alert_count to MessageNotificationActivity::class.java,R.id.tv_temperature to EnvironmentMonitoringActivity::class.java,
            R.id.tv_humidity to EnvironmentMonitoringEnhancedActivity::class.java,R.id.tv_welcome to DataAnalysisActivity::class.java
        ).forEach{(id,target)->findViewById<View>(id).setOnClickListener{jump(target)}}
        periodic {
            val stats=optional{api<EnterpriseApiService>().getEnterpriseStats().await().checked()}
            val unread=optional{api<NotificationApiService>().getUnreadNotifications().await().checked()?.size}
            text(R.id.tv_farm_count,"农场 "+(stats?.farmCount ?: "—"))
            text(R.id.tv_device_count,"设备 "+(stats?.deviceCount ?: "—"))
            text(R.id.tv_alert_count,"未读 "+(unread ?: "—"))
            val site=optional{firstSite()}
            val m=site?.let{optional{metrics(it.id)}}
            text(R.id.tv_welcome,(site?.name ?: "未获取养殖点")+" · 数据分析 ›")
            text(R.id.tv_temperature,if(m==null)"—" else m["temperature"].display())
            text(R.id.tv_humidity,if(m==null)"—" else m["humidity"].display())
        }
    }
    @JvmStatic fun farms(a:Page,farms:List<EnterpriseFarm>,names:Map<Int,String>,rows:Rows){
        a.lifecycleScope.launch {
            rows.show(farms.map { f->
                val sites=optional{a.sites(f.id)}
                val first=sites?.firstOrNull()
                val m=first?.let{optional{a.metrics(it.id)}}
                farm.farm_list.Farm(f.id,f.name,f.address ?: "—","面积未提供",
                    "负责人："+(names[f.supervisorId] ?: "—")+" · "+(first?.name ?: if(sites==null)"读取失败" else "无养殖点"),
                    "养殖点 "+(sites?.size ?: "—"),if(m==null)"—" else if(m.values.any{it.status=="WARNING"})"预警" else if(m.isNotEmpty() && m.values.all{it.status=="NORMAL"})"正常" else "—",
                    if(m==null)"—" else m["temperature"].display(),if(m==null)"—" else m["humidity"].display())
            })
        }
    }
    @JvmStatic fun farmDevices(a:Page,sites:List<FarmSite>){
        a.lifecycleScope.launch {
            val total=optional{sites.flatMap{a.api<FarmSiteApiService>().getFarmSiteDevices(it.id).await().checked() ?: error("missing device list")}.distinctBy{it.id}.size}
            a.text(R.id.tv_device_count,total)
        }
    }
    private fun action(a:Page,button:View?,done:()->Unit,call:suspend ()->ApiResponse<*>){
        button?.isEnabled=false
        a.lifecycleScope.launch {
            try{
                val reply=call()
                Toast.makeText(a,reply.message,Toast.LENGTH_SHORT).show()
                if(reply.code==200)done()
            }catch(e:CancellationException){throw e}catch(_:Exception){Toast.makeText(a,"请求失败，请稍后重试",Toast.LENGTH_SHORT).show()}
            finally{button?.isEnabled=true}
        }
    }
    private fun login(a:Page){
        AuthManager.getInstance(a).logout()
        a.startActivity(Intent(a,logins.login::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    @JvmStatic fun create(a:Page,b:View,n:String,addr:String,p:String,t:String)=action(a,b,{login(a)}){
        a.api<EnterpriseApiService>().createEnterprise(CreateEnterpriseRequest(n,addr,p,t)).await()}
    @JvmStatic fun join(a:Page,b:View,code:String)=action(a,b,{login(a)}){a.api<UserApiService>().joinEnterprise(JoinEnterpriseRequest(code)).await()}
    @JvmStatic fun markRead(a:Page,b:View,done:Runnable)=action(a,b,{done.run()}){a.api<NotificationApiService>().markAllAsRead().await()}
    @JvmStatic fun deleteConfirmed(a:Page,id:Int){if(id>0)action(a,null,{a.finish()}){a.api<DeviceApiService>().deleteDevice(id).await()}}

    @JvmStatic fun report(a:Page)=with(a){
        val toolbar=findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener{finish()}
        val analysis=a is DataAnalysisActivity || a is DataAnalysisEnhancedActivity
        if(a is DataAnalysisActivity)toolbar.setOnClickListener{jump(DataAnalysisEnhancedActivity::class.java)}
        var range="today"
        var pending:Job?=null
        fun refresh(){
            pending?.cancel()
            if(a is DataAnalysisActivity){
                text(R.id.data_analysis_field_4,"读取中…")
                text(R.id.data_analysis_field_6,"读取中…")
            }
            pending=lifecycleScope.launch {
                val site=optional{firstSite()}
                toolbar.subtitle=(site?.name ?: "未获取养殖点")+if(a is DataAnalysisActivity)" · 更多统计 ›" else ""
                if(site==null)return@launch
                val response=optional{metrics(site.id)}
                val m=response.orEmpty()
                fun Metric?.reading()=if(response==null)"读取失败" else display()
                val alerts=optional{api<NotificationApiService>().getAllNotifications().await().checked()?.filter{it.type==2}}
                val t=m["temperature"];val h=m["humidity"]
                text(R.id.tv_temperature_value,t.reading());text(R.id.tv_temperature_status,t.state())
                text(R.id.tv_humidity_value,h.reading());text(R.id.tv_humidity_status,h.state())
                text(R.id.tv_temperature,t.reading());text(R.id.tv_humidity,h.reading())
                text(R.id.tv_co2,m["co2"].reading());text(R.id.tv_light,m["light"].reading())
                text(R.id.tv_soil_humidity,m["soilHumidity"].reading());text(R.id.tv_wind_speed,m["windSpeed"].reading())
                text(R.id.tv_light_value,m["light"].reading());text(R.id.tv_light_status,m["light"].state())
                text(R.id.tv_air_quality_value,m["pm25"].reading());text(R.id.tv_air_quality_status,"PM2.5 "+m["pm25"].state())
                val ids=listOf(R.id.environment_monitoring_field_2,R.id.environment_monitoring_field_3,R.id.environment_monitoring_field_4,
                    R.id.environment_monitoring_field_5,R.id.environment_monitoring_field_6,R.id.environment_monitoring_field_7)
                ids.forEachIndexed{i,id->val n=alerts?.getOrNull(i/3)
                    text(id,if(n==null) if(i==0 && alerts!=null)"暂无预警通知" else "" else listOf(n.title,n.content,n.createdAt)[i%3])}
                findViewById<RecyclerView>(R.id.rv_alerts)?.apply{
                    layoutManager=LinearLayoutManager(a)
                    adapter=AlertAdapter(alerts.orEmpty().map{EnvironmentMonitoringEnhancedActivity.Alert(it.title,it.content,it.createdAt,it.getTypeText())})
                }
                if(analysis){
                    val stats=optional{api<EnterpriseApiService>().getEnterpriseStats().await().checked()}
                    text(R.id.tv_total_farms,stats?.farmCount);text(R.id.tv_total_devices,stats?.deviceCount);text(R.id.tv_online_devices,stats?.onlineDeviceCount)
                    text(R.id.tv_device_runtime,stats?.takeIf{it.deviceCount>0}?.let{fmt(100.0*it.onlineDeviceCount/it.deviceCount)+"%"})
                    text(R.id.tv_alarm_count,alerts?.size);text(R.id.tv_energy_consumption,"未提供")
                    if(alerts?.isEmpty()==true)listOf(R.id.tv_high_alerts,R.id.tv_medium_alerts,R.id.tv_low_alerts).forEach{text(it,0)}
                    findViewById<RecyclerView>(R.id.rv_device_analysis)?.apply{
                        val devices=optional{api<FarmSiteApiService>().getFarmSiteDevices(site.id).await().checked()}
                        layoutManager=LinearLayoutManager(a)
                        adapter=DeviceAdapter(devices.orEmpty(),object:DeviceAdapter.OnDeviceClickListener{
                            override fun onDeviceClick(d:Device){startActivity(Intent(a,if(d.type==1)LiveStreamActivity::class.java else DeviceDetailActivity::class.java).putExtra("device_id",d.id))}
                            override fun onDeviceDelete(d:Device){}
                        })
                    }
                }
                val history=api<History>()
                suspend fun points(code:String)=optional{history.series(site.id,code).checked()?.series?.find{it.range==range}?.points?.filter{!it.outlier && !it.imputed && it.qualityStatus !in setOf("MISSING","IMPUTED","INVALID_RANGE","OUTLIER")}}.orEmpty()
                val temp=async{points("temperature")};val hum=async{points("humidity")}
                val temperatures=temp.await()
                val humidities=hum.await()
                val x=temperatures.mapNotNull{it.value}
                val y=humidities.mapNotNull{it.value}
                fun desc(v:List<Double>,unit:String)=if(v.isEmpty())"暂无有效采样" else "最低 "+fmt(v.min())+unit+" · 最高 "+fmt(v.max())+unit+" · "+v.size+" 个采样点"
                val tx=desc(x,"℃");val hy=desc(y,"%")
                text(R.id.tv_avg_temperature,if(x.isEmpty())"—" else fmt(x.average())+"℃")
                text(R.id.tv_avg_humidity,if(y.isEmpty())"—" else fmt(y.average())+"%")
                text(R.id.data_analysis_field_1,tx);text(R.id.data_analysis_field_2,hy)
                listOf(R.id.data_analysis_enhanced_field_1,R.id.environment_monitoring_field_1,R.id.environment_monitoring_enhanced_field_1).forEach{
                    text(it,"气温  $tx\n湿度  $hy")}
                if(a is DataAnalysisActivity){
                    text(R.id.data_analysis_field_3,"气温分析");text(R.id.data_analysis_field_5,"湿度分析")
                    for((id,code) in listOf(R.id.data_analysis_field_4 to "temperature",R.id.data_analysis_field_6 to "humidity")){
                        val samples=if(code=="temperature")temperatures else humidities
                        val latest=samples.filter{it.value!=null}.mapNotNull{it.time?.take(10)}.maxOrNull()
                        text(id,if(latest==null)"暂无有效采样" else optional{history.analysis(site.id,code,range).checked()?.display(latest)} ?: "暂无分析结果")
                    }
                }
            }
        }
        val ranges=listOf(R.id.btn_today to "today",R.id.btn_week to "sevenDays",R.id.btn_month to "month")
        ranges.forEach{(id,v)->findViewById<View>(id)?.setOnClickListener{
            range=v
            ranges.forEach{(key,k)->findViewById<View>(key)?.alpha=if(k==range)1f else .65f}
            refresh()
        }}
        refresh()
    }
    private fun fmt(v:Double)=String.format(Locale.US,"%.1f",v)
}
