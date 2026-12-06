package com.batter.inspector;
import android.app.*;import android.content.*;import android.os.*;import java.util.*;
public class MonitorService extends Service {
 String lastSummary=""; SharedPreferences p; boolean registered;
 // Event-driven (battery/screen broadcasts) instead of a timer: handler timers freeze in deep sleep and skew history.
 BroadcastReceiver rx=new BroadcastReceiver(){public void onReceive(Context c,Intent i){sample();}};
 public IBinder onBind(Intent i){return null;}
 public void onCreate(){super.onCreate();p=getSharedPreferences("monitor",0);NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("monitor","Battery monitoring",NotificationManager.IMPORTANCE_LOW));nm.createNotificationChannel(new NotificationChannel("alerts","Battery drain alerts",NotificationManager.IMPORTANCE_DEFAULT));}
 Notification notification(String s){PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);return new Notification.Builder(this,"monitor").setSmallIcon(android.R.drawable.ic_lock_idle_charging).setContentTitle("Battery Inspector • Live").setContentText(s).setStyle(new Notification.BigTextStyle().bigText(s)).setContentIntent(open).setOngoing(true).build();}
 public int onStartCommand(Intent i,int f,int id){
  startForeground(1,notification("Collecting battery data"));p.edit().putBoolean("running",true).apply();
  if(!registered){IntentFilter fl=new IntentFilter(Intent.ACTION_BATTERY_CHANGED);fl.addAction(Intent.ACTION_SCREEN_ON);fl.addAction(Intent.ACTION_SCREEN_OFF);registerReceiver(rx,fl);registered=true;}
  sample();return START_STICKY;}
 void sample(){
  Intent i=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(i==null)return;
  int l=i.getIntExtra("level",0)*100/Math.max(1,i.getIntExtra("scale",100));boolean plugged=i.getIntExtra("plugged",0)!=0;boolean screen=getSystemService(PowerManager.class).isInteractive();long now=System.currentTimeMillis();
  long t=p.getLong("start",now);int initial=p.getInt("initial",l);if(!p.contains("start")||plugged||l>initial||now<t){t=now;initial=l;}
  double hours=(now-t)/3600000.0;double rate=hours>=0.25?(initial-l)/hours:0;
  String summary=l+"% | "+(plugged?"Charging":rate>0?String.format(Locale.US,"%.1f%%/h | %.1f h left",rate,l/rate):"Learning drain")+" | "+i.getIntExtra("temperature",0)/10.0+" °C";
  // Record a history row only when level/screen/plugged changed or 15 min passed (broadcasts fire far more often).
  String history=p.getString("history","");String[] rows=history.isEmpty()?new String[0]:history.split(";");boolean add=true;
  if(rows.length>0){try{String[] a=rows[rows.length-1].split(",");add=Integer.parseInt(a[1])!=l||!a[2].equals(screen?"1":"0")||!a[3].equals(plugged?"1":"0")||now-Long.parseLong(a[0])>=900000||now<Long.parseLong(a[0]);}catch(Exception e){}}
  if(add){history=history+now+","+l+","+(screen?1:0)+","+(plugged?1:0)+";";rows=history.split(";");if(rows.length>500)history=String.join(";",Arrays.copyOfRange(rows,rows.length-500,rows.length))+";";}
  p.edit().putLong("start",t).putInt("initial",initial).putString("history",history).putString("summary",summary).putLong("sampled",now).apply();
  NotificationManager nm=getSystemService(NotificationManager.class);if(!summary.equals(lastSummary)){nm.notify(1,notification(summary));lastSummary=summary;}
  if(!plugged&&hours>=0.5&&rate>=15&&now-p.getLong("alert",0)>3600000){nm.notify(2,new Notification.Builder(this,"alerts").setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle("High battery drain").setContentText(String.format(Locale.US,"Observed drain %.1f%% per hour",rate)).build());p.edit().putLong("alert",now).apply();}
 }
 public void onDestroy(){if(registered)unregisterReceiver(rx);registered=false;p.edit().putBoolean("running",false).apply();super.onDestroy();}
}
