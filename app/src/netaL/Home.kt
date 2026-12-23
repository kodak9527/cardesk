package com.cardesk.netal

import android.app.Activity
import android.content.*
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.*
import com.cardesk.launcher.core.Wallpapers
import com.cardesk.launcher.ui.widget.WallpaperRenderer
import java.util.concurrent.*

private object Signals {
    fun snapshot(fields:org.json.JSONArray): Pair<String,String> {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null,"car_service") ?: error("offline")
        fun service(name:String, token:Any?) = Class.forName("$name\$Stub")
            .getMethod("asInterface",IBinder::class.java).invoke(null,token)
        val car = service("android.car.ICar",binder)
        val props = service("android.car.hardware.property.ICarProperty",
            Class.forName("android.car.ICar").getMethod("getCarService",String::class.java).invoke(car,"property"))
        val get = Class.forName("android.car.hardware.property.ICarProperty")
            .getMethod("getProperty",Integer.TYPE,Integer.TYPE)
        fun read(id:Int, area:Int=0): Number? = runCatching {
            val v = get.invoke(props,id,area) ?: return null
            if (v.javaClass.getMethod("getStatus").invoke(v) != 0) return null
            (v.javaClass.getMethod("getValue").invoke(v) as Number).takeIf { it.toDouble().isFinite() }
        }.getOrNull()
        val lines = mutableListOf<String>()
        var gear = "挡位未知"
        var count = 0
        for (i in 0 until fields.length()) {
            val field = fields.getJSONObject(i)
            val areas = field.getJSONArray("areas")
            val values = field.getJSONObject("values")
            val readings = (0 until areas.length()).map { j ->
                val value = read(field.getInt("id"), areas.getInt(j)) ?: return@map "—"
                count++
                val key = value.toString()
                if (values.length() == 0) key else values.optString(key, "未知 ($key)")
            }
            if (field.getString("name") == "HZ_GEAR_STATUS") {
                val g = readings.single()
                if (g in listOf("P","R","N","D","S")) gear = "$g 挡"
            }
            val name = field.getString("label")
            val suffix = if (values.length() == 0) "原值" else ""
            lines.add("$name$suffix    "+readings.joinToString("   "))
        }
        if (count == 0) return "车况不可用" to "未收到有效属性，请检查车辆服务和读取权限"
        return gear to lines.joinToString("\n")
    }
}

class Home : Activity() {
    private val fields by lazy { assets.open("signals.json").bufferedReader().use { org.json.JSONArray(it.readText()) } }
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var task: ScheduledFuture<*>? = null
    private var generation = 0
    private val prefs by lazy { getPreferences(0) }
    private var wall = 2
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var raw: TextView
    private lateinit var panel: ScrollView
    private var page = 0
    private val scale get() = minOf(resources.displayMetrics.widthPixels/1100f,resources.displayMetrics.heightPixels/580f)
    private fun px(v:Int) = (v*scale).toInt()
    private fun label(s:String,size:Int) = TextView(this).apply {
        text=s
        setTextSize(0,size*scale)
        setTextColor(-1)
        gravity=Gravity.CENTER
        setPadding(px(8),px(6),px(8),px(6))
    }
    private fun tile(s:String,action:()->Unit) = label(s,21).apply {
        background=GradientDrawable().apply { cornerRadius=px(18).toFloat(); setColor(0xbb142539.toInt()) }
        setOnClickListener { action() }
        isFocusable=true
    }
    private fun LinearLayout.slot(v:View,h:Int) {
        addView(v,LinearLayout.LayoutParams(0,px(h),1f).apply { setMargins(px(5),px(5),px(5),px(5)) })
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        wall=prefs.getInt("wall",2)
        root=object:LinearLayout(this) {
            override fun onDraw(c:Canvas) {
                WallpaperRenderer.draw(c,Wallpapers.spec(wall),width.toFloat(),height.toFloat(),true)
                c.drawColor(0x55061629)
            }
        }.apply {
            setWillNotDraw(false)
            orientation=LinearLayout.VERTICAL
            fitsSystemWindows=true
            setPadding(px(24),px(12),px(24),px(12))
        }
        setContentView(root)
        status=label("读取中",21)
        raw=label("",20).apply { setLineSpacing(px(10).toFloat(),1f) }
        root.addView(LinearLayout(this).apply {
            slot(label("NETA   /   哪吒 L",24),60)
            slot(TextClock(this@Home).apply {
                format12Hour="MM月dd日  EEE    HH:mm"
                format24Hour=format12Hour
                gravity=Gravity.CENTER
                setTextSize(0,24*scale)
                setTextColor(-1)
            },60)
            slot(status,60)
        })
        panel=ScrollView(this)
        root.addView(panel,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(LinearLayout(this).apply {
            slot(tile("首页"){ show(0) },68)
            slot(tile("全部应用"){ show(1) },68)
            slot(tile("车辆状态"){ show(2) },68)
            slot(tile("切换壁纸"){
                wall=Wallpapers.next(wall)
                prefs.edit().putInt("wall",wall).apply()
                root.invalidate()
            },68)
            slot(tile("系统设置"){ launch(Intent(android.provider.Settings.ACTION_SETTINGS)) },68)
        })
        show(0)
    }
    private fun launch(i:Intent) {
        runCatching { startActivity(i) }.onFailure { Toast.makeText(this,"应用不可用",0).show() }
    }
    private fun show(index:Int) {
        page=index
        panel.removeAllViews()
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        panel.addView(list)
        panel.scrollTo(0,0)
        if(index==2) {
            (raw.parent as? ViewGroup)?.removeView(raw)
            list.setBackgroundColor(0xcc102133.toInt())
            list.addView(label("只读 · 原值单位待核对    /    车门顺序   左前   右前   左后   右后    /    — 无数据",18))
            list.addView(raw)
            return
        }
        if(index==0) {
            list.addView(TextClock(this).apply {
                format12Hour="HH:mm"
                format24Hour=format12Hour
                setTextSize(0,104*scale)
                gravity=Gravity.CENTER
                setTextColor(-1)
            })
            list.addView(label("常用应用   ·   在全部应用中长按可增删",17))
        }
        val query=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps=packageManager.queryIntentActivities(query,0).filter { it.activityInfo.packageName!=packageName }
            .sortedBy { it.loadLabel(packageManager).toString() }
        val pins=prefs.getStringSet("pins",emptySet()).orEmpty()
        fun key(a:android.content.pm.ResolveInfo)=ComponentName(a.activityInfo.packageName,a.activityInfo.name)
        val selected=if(index==0) apps.sortedByDescending { key(it).flattenToString() in pins }.take(5) else apps
        selected.chunked(5).forEach { group ->
            list.addView(LinearLayout(this).apply {
                group.forEach { a ->
                    val component=key(a)
                    val id=component.flattenToString()
                    val button=tile((if(id in pins) "★ " else "")+a.loadLabel(packageManager)){
                        launch(Intent.makeMainActivity(component))
                    }
                    val icon=a.loadIcon(packageManager)
                    icon.setBounds(0,0,px(54),px(54))
                    button.setCompoundDrawables(null,icon,null,null)
                    button.compoundDrawablePadding=px(8)
                    button.maxLines=1
                    button.ellipsize=android.text.TextUtils.TruncateAt.END
                    button.setOnLongClickListener {
                        val next=pins.toMutableSet()
                        if(!next.remove(id)) {
                            if(next.size>=5) {
                                Toast.makeText(this@Home,"最多收藏 5 个应用",0).show()
                                return@setOnLongClickListener true
                            }
                            next.add(id)
                        }
                        prefs.edit().putStringSet("pins",next).apply()
                        show(index)
                        true
                    }
                    slot(button,122)
                }
                repeat(5-group.size){ slot(View(this@Home),122) }
            })
        }
    }
    override fun onResume() {
        super.onResume()
        show(page)
        val token=++generation
        status.text="读取中"
        raw.text="正在连接车机"
        task=worker.scheduleWithFixedDelay({
            val result=runCatching { Signals.snapshot(fields) }.getOrElse { "车况不可用" to "未连接车辆服务或缺少读取权限" }
            runOnUiThread {
                if(token==generation) {
                    status.text=result.first
                    raw.text=result.second
                }
            }
        },0,3,TimeUnit.SECONDS)
    }
    override fun onPause() {
        generation++
        task?.cancel(true)
        super.onPause()
    }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent); show(0) }
    override fun onBackPressed() { if(page!=0) show(0) else moveTaskToBack(true) }
}

