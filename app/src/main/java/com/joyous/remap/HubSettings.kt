package com.joyous.remap

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class HubSettings : Activity() {
    private val p get()=getSharedPreferences("hub",MODE_PRIVATE)
    private fun tr(a:String,b:String)=if(resources.configuration.locales[0].language=="es")a else b
    override fun onResume(){super.onResume();draw()}
    private fun draw(){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(32,32,32,32)}
        fun label(s:String){box.addView(TextView(this).apply{text=s;textSize=18f;setPadding(0,12,0,8)})}
        fun btn(s:String,f:()->Unit){box.addView(Button(this).apply{text=s;setOnClickListener{f()}})}
        fun toggle(k:String,s:String,d:Boolean){box.addView(Switch(this).apply{text=s;isChecked=p.getBoolean(k,d);setOnCheckedChangeListener{_,v->p.edit().putBoolean(k,v).apply()}})}
        fun slider(k:String,s:String,min:Int,max:Int,d:Int){
            val t=TextView(this);box.addView(t)
            box.addView(SeekBar(this).apply{this.max=max-min;progress=p.getInt(k,d).coerceIn(min,max)-min;t.text="$s: "+(progress+min)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(b:SeekBar,v:Int,user:Boolean){t.text="$s: "+(v+min);if(user)p.edit().putInt(k,v+min).apply()}
                    override fun onStartTrackingTouch(b:SeekBar){}
                    override fun onStopTrackingTouch(b:SeekBar){}
                })
            })
        }
        label("JOYOUS HUB / TEST")
        label(tr("Permisos opcionales. Los datos se quedan en el dispositivo.","Optional permissions. Data stays on device."))
        btn(tr("Permitir superposición","Allow overlay") + if(Settings.canDrawOverlays(this))" ✓" else ""){startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+packageName)))}
        btn(tr("Acceso a notificaciones","Notification access")+if(MediaRemote.listenerEnabled(this))" ✓" else ""){startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
        toggle("enabled",tr("Activar Hub","Enable Hub"),false)
        toggle("music",tr("Música","Music"),true)
        toggle("alerts",tr("Avisos de notificaciones (solo desbloqueado)","Notification alerts (unlocked only)"),false)
        toggle("battery",tr("Batería y carga","Battery and charging"),true)
        toggle("ringer",tr("Modo de sonido","Ringer mode"),true)
        toggle("idle",tr("Mostrar acceso compacto en reposo","Show compact idle shortcut"),false)
        slider("x",tr("Posición horizontal","Horizontal offset"),-150,150,0)
        slider("y",tr("Posición vertical","Vertical offset"),-10,100,0)
        slider("width",tr("Anchura","Width"),220,380,320)
        slider("motion",tr("Rebote","Spring"),0,100,25)
        slider("font",tr("Tamaño del texto","Text size"),12,22,15)
        btn(tr("Probar Hub durante 10 segundos","Preview Hub for 10 seconds")){p.edit().putBoolean("enabled",true).putLong("preview",android.os.SystemClock.elapsedRealtime()+10000).apply()}
        btn(tr("Restablecer","Reset")){p.edit().clear().apply();draw()}
        setContentView(ScrollView(this).apply{addView(box)})
    }
}
