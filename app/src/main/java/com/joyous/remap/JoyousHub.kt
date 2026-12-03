package com.joyous.remap

import android.app.KeyguardManager
import android.app.Notification
import android.app.RemoteInput
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.*
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.*
import android.view.animation.OvershootInterpolator
import android.widget.*

internal class JoyousHub(private val c:MediaListener){
    private val h=Handler(Looper.getMainLooper())
    private val wm=c.getSystemService(WindowManager::class.java)
    private val p=c.getSharedPreferences("hub",Context.MODE_PRIVATE)
    private val pm=c.getSystemService(PowerManager::class.java)
    private val kg=c.getSystemService(KeyguardManager::class.java)
    private val bm=c.getSystemService(BatteryManager::class.java)
    private var root:LinearLayout?=null
    private var closed=false
    private var wide=false
    private var reply=false
    private var alert:StatusBarNotification?=null
    private var event=""
    private var expiry=0L
    private var signature=""
    private var batteryText=""
    private var charging:Boolean?=null
    private var timerEnd=0L
    private var timerPaused=0L
    private fun now()=SystemClock.elapsedRealtime()
    private fun dp(v:Int)=(v*c.resources.displayMetrics.density+0.5f).toInt()
    private fun tr(a:String,b:String)=if(c.resources.configuration.locales[0].language=="es")a else b
    private fun on(k:String,d:Boolean=true)=p.getBoolean(k,d)
    private val tick=object:Runnable{override fun run(){if(closed)return;safe();h.postDelayed(this,1000)}}
    private fun safe(){try{render()}catch(_:Exception){hide()}}
    private val rx=object:BroadcastReceiver(){override fun onReceive(ctx:Context?,i:Intent?){
        val intent=i?:return
        when(intent.action){
            Intent.ACTION_SCREEN_OFF->{alert=null;event="";wide=false;reply=false;hide()}
            Intent.ACTION_BATTERY_CHANGED->{
                val status=intent.getIntExtra(BatteryManager.EXTRA_STATUS,-1)
                val plugged=status==BatteryManager.BATTERY_STATUS_CHARGING||status==BatteryManager.BATTERY_STATUS_FULL
                val level=intent.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)
                val scale=intent.getIntExtra(BatteryManager.EXTRA_SCALE,100).coerceAtLeast(1)
                val temp=intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10.0
                val ua=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                val mv=intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE,0)
                val watts=if(ua>0&&mv>0)ua.toDouble()*mv/1e9 else 0.0
                batteryText=(if(level>=0)"${level*100/scale}%" else "—")+" · "+String.format(java.util.Locale.US,"%.1f °C",temp)+(if(plugged&&watts>0)" · "+String.format(java.util.Locale.US,"%.1f W",watts)+tr(" est."," est.") else "")
                if(charging!=null&&charging!=plugged&&on("battery"))notice(if(plugged)tr("CARGANDO","CHARGING")+" · "+batteryText else tr("DESCONECTADO","UNPLUGGED"))
                charging=plugged
            }
            AudioManager.RINGER_MODE_CHANGED_ACTION->if(on("ringer")&&!isInitialStickyBroadcast){
                notice(when(intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE,-1)){AudioManager.RINGER_MODE_SILENT->tr("SILENCIO","SILENT");AudioManager.RINGER_MODE_VIBRATE->tr("VIBRACIÓN","VIBRATE");else->tr("SONIDO","RING")})
            }
        }
    }}
    fun start(){c.registerReceiver(rx,IntentFilter().apply{addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_BATTERY_CHANGED);addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)},Context.RECEIVER_NOT_EXPORTED);h.post(tick)}
    fun close(){closed=true;h.removeCallbacksAndMessages(null);try{c.unregisterReceiver(rx)}catch(_:Exception){};hide();alert=null}
    private fun notice(s:String){if(on("enabled",false)&&pm.isInteractive&&!kg.isKeyguardLocked){event=s;expiry=now()+5000;signature="";safe()}}
    fun posted(s:StatusBarNotification){h.post{
        val n=s.notification
        if(!on("enabled",false)||!on("alerts",false)||kg.isKeyguardLocked||!pm.isInteractive||s.packageName==c.packageName||s.isOngoing||n.flags and Notification.FLAG_GROUP_SUMMARY!=0||n.category==Notification.CATEGORY_TRANSPORT||n.visibility==Notification.VISIBILITY_SECRET)return@post
        if(reply)return@post
        if(n.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank()&&n.extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank())return@post
        alert=s;wide=false;expiry=now()+6000;signature="";safe()
    }}
    fun removed(key:String){h.post{if(alert?.key==key){alert=null;wide=false;reply=false;signature="";safe()}}}
    private fun hide(){root?.let{try{wm.removeViewImmediate(it)}catch(_:Exception){}};root=null;signature=""}
    private fun txt(s:String)=TextView(c).apply{text=s;textSize=p.getInt("font",15).toFloat();setTextColor(Color.WHITE);maxLines=4}
    private fun btn(s:String,f:()->Unit)=Button(c).apply{text=s;isAllCaps=false;setOnClickListener{f()}}
    private fun change(f:()->Unit){f();signature="";safe()}
    private fun render(){
        if(timerEnd>0&&now()>=timerEnd){timerEnd=0;event=tr("TEMPORIZADOR TERMINADO","TIMER FINISHED");expiry=now()+10000}
        if(closed||!on("enabled",false)||!Settings.canDrawOverlays(c)||!pm.isInteractive||kg.isKeyguardLocked){alert=null;wide=false;reply=false;hide();return}
        if(!on("alerts",false)){alert=null;reply=false}
        if(now()>expiry&&!reply){if(alert!=null)wide=false;alert=null;event=""}
        val ctl=if(on("music"))MediaRemote.target(c) else null
        val md=ctl?.metadata;val st=ctl?.playbackState
        val title=md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val playing=st?.state==PlaybackState.STATE_PLAYING
        val a=alert
        val remaining=if(timerEnd>0)(timerEnd-now()).coerceAtLeast(0) else timerPaused
        val timer=if(remaining>0)String.format(java.util.Locale.US,"%02d:%02d",(remaining+999)/60000,((remaining+999)/1000)%60) else ""
        val mode=when{a!=null->"alert";event.isNotEmpty()->"event";wide->"hub";timer.isNotEmpty()->"timer";playing&&title.isNotEmpty()->"music";charging==true&&on("battery")->"battery";on("idle",false)||p.getLong("preview",0)>now()->"idle";else->"none"}
        if(mode=="none"){hide();return}
        val sig=listOf(mode,wide,reply,a?.key,event,title,playing,p.all.toString(),c.resources.configuration.orientation).joinToString("|")
        if(sig==signature&&root!=null){
            root?.findViewWithTag<TextView>("timer")?.text=timer.ifBlank{tr("Temporizador","Timer")}
            root?.findViewWithTag<TextView>("battery")?.text=batteryText
            val seek=root?.findViewWithTag<SeekBar>("seek")
            val duration=md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?:0L
            if(seek!=null&&!seek.isPressed&&duration>0&&st!=null)seek.progress=(position(st)*1000/duration).coerceIn(0,1000).toInt()
            return
        }
        hide();signature=sig
        val col=LinearLayout(c).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(12),dp(if(wide)24 else 8),dp(12),dp(8));background=GradientDrawable().apply{setColor(Color.BLACK);cornerRadius=dp(24).toFloat();setStroke(dp(1),0xff333333.toInt())}}
        fun expand(){change{wide=!wide;reply=false;if(a!=null)expiry=now()+30000}}
        if(!wide){
            val summary=when(mode){"alert"->a?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?:tr("Aviso","Alert");"event"->event;"timer"->timer;"music"->"♪  "+title;"battery"->batteryText;else->"•••"}
            col.addView(txt(summary).apply{maxLines=1;if(mode=="timer")tag="timer";if(mode=="battery")tag="battery"})
            col.setOnClickListener{expand()}
        }else if(a!=null){
            val n=a.notification
            col.addView(txt(n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()))
            col.addView(txt(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?:n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()))
            val action=n.actions?.firstOrNull{it.remoteInputs?.any{ri->ri.allowFreeFormInput}==true}
            if(action!=null){
                if(!reply)col.addView(btn(tr("Responder","Reply")){change{reply=true}})
                else{
                    val input=EditText(c).apply{hint=tr("Respuesta","Reply");setTextColor(Color.WHITE)}
                    col.addView(input)
                    col.addView(btn(tr("Enviar","Send")){
                        val ri=action.remoteInputs?.firstOrNull{it.allowFreeFormInput}
                        if(ri!=null&&input.text.isNotBlank()&&!kg.isKeyguardLocked)try{
                            val fill=Intent();RemoteInput.addResultsToIntent(arrayOf(ri),fill,Bundle().apply{putCharSequence(ri.resultKey,input.text.toString())});action.actionIntent.send(c,0,fill);change{alert=null;reply=false;wide=false}
                        }catch(_:Exception){Toast.makeText(c,tr("No se pudo enviar","Could not send"),Toast.LENGTH_SHORT).show()}
                    })
                    col.addView(btn(tr("Cancelar","Cancel")){change{reply=false}})
                }
            }
            col.addView(btn(tr("Cerrar","Close")){change{alert=null;reply=false;wide=false}})
        }else{
            col.addView(txt("J O Y O U S  ·  H U B").apply{setTextColor(0xffe34c4c.toInt());setOnClickListener{expand()}})
            if(title.isNotEmpty()){
                val row=LinearLayout(c).apply{gravity=Gravity.CENTER_VERTICAL}
                val art=md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?:md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                if(art!=null)row.addView(ImageView(c).apply{setImageBitmap(art);scaleType=ImageView.ScaleType.CENTER_CROP},LinearLayout.LayoutParams(dp(54),dp(54)))
                row.addView(txt(title+"\n"+md?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()),LinearLayout.LayoutParams(0,-2,1f));col.addView(row)
                val dur=md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?:0L
                col.addView(SeekBar(c).apply{tag="seek";max=1000;isEnabled=dur>0&&((st?.actions?:0L) and PlaybackState.ACTION_SEEK_TO)!=0L
                    setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{override fun onProgressChanged(b:SeekBar,v:Int,u:Boolean){};override fun onStartTrackingTouch(b:SeekBar){};override fun onStopTrackingTouch(b:SeekBar){ctl?.transportControls?.seekTo(dur*b.progress/1000)}})})
                val buttons=LinearLayout(c).apply{gravity=Gravity.CENTER}
                buttons.addView(btn("⏮"){MediaRemote.send(c,MediaAct.PREV)});buttons.addView(btn(if(playing)"Ⅱ" else "▶"){MediaRemote.send(c,MediaAct.PLAY_PAUSE)});buttons.addView(btn("⏭"){MediaRemote.send(c,MediaAct.NEXT)});col.addView(buttons)
            }
            if(on("battery"))col.addView(txt(batteryText).apply{tag="battery"})
            col.addView(txt(timer.ifBlank{tr("Temporizador","Timer")}).apply{tag="timer"})
            val times=LinearLayout(c)
            for(min in listOf(1,5,15))times.addView(btn("$min min"){change{timerEnd=now()+min*60000L;timerPaused=0}})
            col.addView(times)
            if(remaining>0){col.addView(btn(if(timerEnd>0)tr("Pausar","Pause") else tr("Continuar","Resume")){change{if(timerEnd>0){timerPaused=(timerEnd-now()).coerceAtLeast(0);timerEnd=0}else{timerEnd=now()+timerPaused;timerPaused=0}}});col.addView(btn(tr("Cancelar temporizador","Cancel timer")){change{timerEnd=0;timerPaused=0}})}
            col.addView(btn(tr("Ajustes","Settings")){try{c.startActivity(Intent(c,HubSettings::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));change{wide=false}}catch(_:Exception){}})
            col.addView(btn(tr("Cerrar","Close")){change{wide=false;event=""}})
        }
        val metrics=wm.currentWindowMetrics
        val cut=metrics.windowInsets.displayCutout?.boundingRects?.filter{it.top<dp(100)}?.minByOrNull{it.top}
        val width=if(wide)dp(p.getInt("width",320)) else if(mode=="idle")maxOf(dp(48),(cut?.width()?:0)+dp(8)) else dp(200)
        val flags=WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or (if(reply)0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val lp=WindowManager.LayoutParams(width.coerceAtMost(metrics.bounds.width()-dp(12)),-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT)
        lp.gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;lp.x=(cut?.centerX()?.minus(metrics.bounds.centerX())?:0)+dp(p.getInt("x",0));lp.y=((cut?.top?:0)+dp(p.getInt("y",0))).coerceAtLeast(0)
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        try{wm.addView(col,lp);root=col;col.scaleX=.9f;col.scaleY=.9f;col.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(OvershootInterpolator(p.getInt("motion",25)/50f)).start()}catch(_:Exception){signature=""}
    }
    private fun position(s:PlaybackState)=(s.position+if(s.state==PlaybackState.STATE_PLAYING)((now()-s.lastPositionUpdateTime)*s.playbackSpeed).toLong() else 0L).coerceAtLeast(0L)
}
