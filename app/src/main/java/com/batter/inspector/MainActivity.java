package com.batter.inspector;
import android.app.*; import android.app.usage.*; import android.os.*; import android.content.*; import android.content.res.ColorStateList; import android.provider.Settings; import android.widget.*; import android.view.*; import android.graphics.*; import android.graphics.drawable.GradientDrawable; import java.util.*;

public class MainActivity extends Activity {
 static final int BG=0xff0e1621, CARD=0xff182433, TXT=0xffffffff, DIM=0xff8fa3b8, GREEN=0xff3ddc97, AMBER=0xffffb74d, RED=0xffff6b6b, BLUE=0xff4aa3ff;
 LinearLayout root, details, appList; TextView coolState, coolTips; String topPkg; TextView pct, state, eta, drain, monitor, graphNote, appNote; ProgressBar bar; View graph;
 Handler h=new Handler(); BatteryManager bm; SharedPreferences p;

 int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
 GradientDrawable round(int color,int r){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(r));return g;}
 TextView text(ViewGroup parent,int sp,int color,boolean bold){TextView t=new TextView(this);t.setTextSize(sp);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);parent.addView(t);return t;}
 LinearLayout card(String title){LinearLayout c=new LinearLayout(this);c.setOrientation(1);c.setPadding(dp(18),dp(16),dp(18),dp(16));c.setBackground(round(CARD,20));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(14);root.addView(c,lp);if(title!=null){TextView t=text(c,13,DIM,true);t.setText(title.toUpperCase(Locale.US));t.setLetterSpacing(0.08f);t.setPadding(0,0,0,dp(8));}return c;}
 void button(ViewGroup parent,String s,int color,final Runnable r){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(color==CARD?TXT:0xff0e1621);b.setTextSize(15);b.setBackground(round(color==CARD?0xff263548:color,14));b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){r.run();}});boolean hor=((LinearLayout)parent).getOrientation()==0;LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(hor?0:-1,dp(48),hor?1:0);lp.setMargins(dp(4),dp(4),dp(4),dp(4));parent.addView(b,lp);}
 void addRow(LinearLayout parent,String label,String value,int color){LinearLayout r=new LinearLayout(this);r.setPadding(0,dp(7),0,dp(7));TextView a=text(r,15,DIM,false);a.setText(label);TextView b=text(r,15,color,true);b.setText(value);b.setGravity(Gravity.END);b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));a.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));parent.addView(r);}
 void addApp(String name,long min,long max){LinearLayout r=new LinearLayout(this);r.setOrientation(1);r.setPadding(0,dp(6),0,dp(6));LinearLayout top=new LinearLayout(this);TextView a=text(top,15,TXT,false);a.setText(name);a.setSingleLine(true);a.setEllipsize(android.text.TextUtils.TruncateAt.END);a.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));TextView b=text(top,14,DIM,false);b.setText(dur(min));r.addView(top);ProgressBar pb=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);pb.setMax((int)max);pb.setProgress((int)min);pb.setProgressTintList(ColorStateList.valueOf(BLUE));pb.setProgressBackgroundTintList(ColorStateList.valueOf(0xff263548));r.addView(pb,new LinearLayout.LayoutParams(-1,dp(6)));appList.addView(r);}
 String dur(long min){return min>=60?(min/60)+" h "+(min%60)+" min":min+" min";}
 String hrs(double hrs){return hrs<1?(int)(hrs*60)+" min":String.format(Locale.US,"%.1f h",hrs);}
 String[] rows(){return getSharedPreferences("monitor",0).getString("history","").split(";");}

 public void onCreate(Bundle b){
  super.onCreate(b);bm=getSystemService(BatteryManager.class);p=getSharedPreferences("battery",0);
  ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setFitsSystemWindows(true);sc.setBackgroundColor(BG);
  root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(16),dp(12),dp(16),dp(28));sc.addView(root);setContentView(sc);

  TextView title=text(root,26,TXT,true);title.setText("Battery Inspector");title.setPadding(dp(4),dp(8),0,0);
  TextView sub=text(root,14,DIM,false);sub.setText("Live battery health, drain and usage");sub.setPadding(dp(4),0,0,0);

  LinearLayout hero=card(null);
  pct=text(hero,56,GREEN,true);state=text(hero,16,DIM,false);
  bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(100);bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xff263548));
  LinearLayout.LayoutParams bl=new LinearLayout.LayoutParams(-1,dp(10));bl.topMargin=dp(10);bl.bottomMargin=dp(14);hero.addView(bar,bl);
  TextView l1=text(hero,12,DIM,true);l1.setText("TIME LEFT");eta=text(hero,20,TXT,true);
  TextView l2=text(hero,12,DIM,true);l2.setText("DRAIN RATE");l2.setPadding(0,dp(10),0,0);drain=text(hero,20,TXT,true);

  LinearLayout cool=card("Cool down");
  coolState=text(cool,20,TXT,true);coolTips=text(cool,14,DIM,false);coolTips.setPadding(0,dp(6),0,dp(8));
  LinearLayout c1=new LinearLayout(this);cool.addView(c1);
  button(c1,"Close top app",GREEN,new Runnable(){public void run(){if(topPkg==null){open(Settings.ACTION_APPLICATION_SETTINGS);return;}try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+topPkg)));}catch(Exception e){open(Settings.ACTION_APPLICATION_SETTINGS);}}});
  button(c1,"Battery saver",CARD,new Runnable(){public void run(){open(Settings.ACTION_BATTERY_SAVER_SETTINGS);}});
  LinearLayout c2=new LinearLayout(this);cool.addView(c2);
  button(c2,"Lower brightness",CARD,new Runnable(){public void run(){open(Settings.ACTION_DISPLAY_SETTINGS);}});
  button(c2,"Stop monitoring",CARD,new Runnable(){public void run(){stopService(new Intent(MainActivity.this,MonitorService.class));getSharedPreferences("monitor",0).edit().putBoolean("running",false).apply();refresh();}});

  LinearLayout live=card("Live monitoring");
  monitor=text(live,14,DIM,false);monitor.setPadding(0,0,0,dp(8));
  LinearLayout acts=new LinearLayout(this);live.addView(acts);
  button(acts,"Start",GREEN,new Runnable(){public void run(){if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},1);try{startForegroundService(new Intent(MainActivity.this,MonitorService.class));monitor.setText("Starting…");Toast.makeText(MainActivity.this,"Live monitoring started",Toast.LENGTH_SHORT).show();}catch(Exception e){Toast.makeText(MainActivity.this,"Could not start: "+e,Toast.LENGTH_LONG).show();}h.postDelayed(new Runnable(){public void run(){refresh();}},1500);}});
  button(acts,"Stop",CARD,new Runnable(){public void run(){stopService(new Intent(MainActivity.this,MonitorService.class));getSharedPreferences("monitor",0).edit().putBoolean("running",false).apply();refresh();}});

  LinearLayout dc=card("Details");details=new LinearLayout(this);details.setOrientation(1);dc.addView(details);

  LinearLayout gc=card("Battery history");
  graph=new View(this){protected void onDraw(Canvas c){super.onDraw(c);drawGraph(c,getWidth(),getHeight());}};
  gc.addView(graph,new LinearLayout.LayoutParams(-1,dp(180)));graphNote=text(gc,12,DIM,false);graphNote.setPadding(0,dp(8),0,0);

  LinearLayout ac=card("Most used apps · last 24 hours");appList=new LinearLayout(this);appList.setOrientation(1);ac.addView(appList);appNote=text(ac,12,DIM,false);appNote.setPadding(0,dp(8),0,dp(4));
  button(ac,"Grant usage access",CARD,new Runnable(){public void run(){open(Settings.ACTION_USAGE_ACCESS_SETTINGS);}});

  LinearLayout tc=card("Tools");LinearLayout t2=new LinearLayout(this);tc.addView(t2);
  button(t2,"Android battery usage",CARD,new Runnable(){public void run(){open(Intent.ACTION_POWER_USAGE_SUMMARY);}});
  button(t2,"Reset measurement",CARD,new Runnable(){public void run(){p.edit().clear().apply();refresh();}});
 }

 void drawGraph(Canvas c,int w,int hgt){
  Paint grid=new Paint(Paint.ANTI_ALIAS_FLAG);grid.setColor(0xff263548);grid.setStrokeWidth(dp(1));
  Paint lab=new Paint(Paint.ANTI_ALIAS_FLAG);lab.setColor(DIM);lab.setTextSize(dp(11));
  int left=dp(32),bottom=dp(4);float gh=hgt-bottom-dp(8);
  for(int v=0;v<=100;v+=50){float y=dp(4)+gh*(100-v)/100f;c.drawLine(left,y,w,y,grid);c.drawText(v+"%",0,y+dp(4),lab);}
  String[] rows=rows();long[] t=new long[rows.length];int[] l=new int[rows.length];int n=0;
  for(String r:rows){try{String[] a=r.split(",");t[n]=Long.parseLong(a[0]);l[n]=Integer.parseInt(a[1]);n++;}catch(Exception ignored){}}
  if(n<2){lab.setTextSize(dp(13));c.drawText("Start live monitoring to record history",left+dp(8),hgt/2f,lab);return;}
  Paint line=new Paint(Paint.ANTI_ALIAS_FLAG);line.setColor(GREEN);line.setStrokeWidth(dp(2));line.setStyle(Paint.Style.STROKE);line.setStrokeJoin(Paint.Join.ROUND);
  Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);fill.setColor(GREEN);fill.setAlpha(45);
  Path path=new Path(),area=new Path();long span=Math.max(1,t[n-1]-t[0]);float x0=left,x1=w;
  for(int j=0;j<n;j++){float x=left+(w-left)*(t[j]-t[0])/(float)span,y=dp(4)+gh*(100-l[j])/100f;if(j==0){path.moveTo(x,y);area.moveTo(x,dp(4)+gh);area.lineTo(x,y);}else{path.lineTo(x,y);area.lineTo(x,y);}x1=x;}
  area.lineTo(x1,dp(4)+gh);area.close();c.drawPath(area,fill);c.drawPath(path,line);
 }

 void open(String action){try{startActivity(new Intent(action));}catch(Exception e){startActivity(new Intent(Settings.ACTION_SETTINGS));}}
 Runnable tick=new Runnable(){public void run(){refresh();h.postDelayed(this,15000);}};
 protected void onResume(){super.onResume();h.removeCallbacks(tick);tick.run();}
 protected void onPause(){h.removeCallbacks(tick);super.onPause();}

 void refresh(){
  Intent i=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(i==null)return;
  int level=i.getIntExtra("level",0)*100/Math.max(1,i.getIntExtra("scale",100));boolean plugged=i.getIntExtra("plugged",0)!=0;
  long now=System.currentTimeMillis();int start=p.getInt("level",level);long time=p.getLong("time",now);
  if(!p.contains("time")||plugged||level>start||now<time){start=level;time=now;p.edit().putInt("level",level).putLong("time",now).apply();}
  double hours=(now-time)/3600000.0;double rate=hours>0.25?(start-level)/hours:0;
  int current=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);int charge=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
  String etaText=rate>0?hrs(level/rate)+" (from observed drain)":(!plugged&&current<0&&current!=Integer.MIN_VALUE&&charge>0?hrs(charge/(double)-current)+" (instant estimate)":"Collecting data…");
  long ct=Build.VERSION.SDK_INT>=28?bm.computeChargeTimeRemaining():-1;

  int color=level<=15?RED:level<=40?AMBER:GREEN;
  pct.setText(level+"%");pct.setTextColor(color);bar.setProgress(level);bar.setProgressTintList(ColorStateList.valueOf(color));
  state.setText(plugged?"⚡ Charging":"On battery");
  eta.setText(plugged?(ct>0?hrs(ct/60000/60.0)+" until full":"Charging"):etaText);
  drain.setText(rate>0?String.format(Locale.US,"%.1f %% per hour",rate):"Collecting data…");
  String last=getSharedPreferences("monitor",0).getString("summary","");
  boolean on=getSharedPreferences("monitor",0).getBoolean("running",false);monitor.setTextColor(on?GREEN:DIM);monitor.setText(on?"● Running"+(last.isEmpty()?"":" · "+last):"○ Stopped. Start to record history and get high-drain alerts.");

  float temp=i.getIntExtra("temperature",0)/10f;int health=i.getIntExtra("health",0);
  String hs=health==2?"Good":health==3?"Overheating":health==4?"Dead":health==5?"Over voltage":health==7?"Cold":"Unknown";
  String tech=i.getStringExtra("technology");
  String[] rows=rows();double[] duration=new double[2],loss=new double[2];
  for(int j=1;j<rows.length;j++){try{String[] a=rows[j-1].split(","),b=rows[j].split(",");double dt=(Long.parseLong(b[0])-Long.parseLong(a[0]))/3600000.0;int k=Integer.parseInt(a[2]);if(dt>0&&dt<0.30&&a[2].equals(b[2])&&a[3].equals("0")&&b[3].equals("0")){duration[k]+=dt;loss[k]+=Math.max(0,Integer.parseInt(a[1])-Integer.parseInt(b[1]));}}catch(Exception ignored){}}
  int samples=rows[0].isEmpty()?0:rows.length;
  details.removeAllViews();
  addRow(details,"Temperature",String.format(Locale.US,"%.1f °C",temp),temp>=42?RED:temp>=38?AMBER:TXT);
  addRow(details,"Voltage",i.getIntExtra("voltage",0)+" mV",TXT);
  addRow(details,"Current",current==Integer.MIN_VALUE?"Unavailable":current/1000+" mA",TXT);
  addRow(details,"Health status",hs+" (Android status, not capacity)",health==2?GREEN:AMBER);
  if(tech!=null)addRow(details,"Chemistry",tech,TXT);
  addRow(details,"Charge time left",ct>0?dur(ct/60000):"Unavailable",TXT);
  addRow(details,"Screen-off drain",duration[0]>=0.25?String.format(Locale.US,"%.1f %%/h",loss[0]/duration[0]):"Collecting data",TXT);
  addRow(details,"Screen-on drain",duration[1]>=0.25?String.format(Locale.US,"%.1f %%/h",loss[1]/duration[1]):"Collecting data",TXT);
  addRow(details,"History samples",String.valueOf(samples),TXT);
  graphNote.setText(samples>1?samples+" samples · newest on the right":"No samples yet");

  UsageStatsManager u=getSystemService(UsageStatsManager.class);
  ArrayList<UsageStats> list=new ArrayList<>(u.queryAndAggregateUsageStats(now-86400000,now).values());
  Collections.sort(list,new Comparator<UsageStats>(){public int compare(UsageStats a,UsageStats b){return Long.compare(b.getTotalTimeInForeground(),a.getTotalTimeInForeground());}});
  appList.removeAllViews();int n=0;long max=list.isEmpty()?1:Math.max(1,list.get(0).getTotalTimeInForeground()/60000);
  for(UsageStats x:list){if(x.getTotalTimeInForeground()<60000||n++>=8)break;String name=x.getPackageName();try{name=getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(name,0)).toString();}catch(Exception ignored){}addApp(name,x.getTotalTimeInForeground()/60000,max);}
  appNote.setText(n==0?"Grant usage access to see which apps you use most.":"Screen time, not measured battery consumption.");
  topPkg=null;for(UsageStats x:list){if(!x.getPackageName().equals(getPackageName())&&x.getTotalTimeInForeground()>=60000){topPkg=x.getPackageName();break;}}
  int th=Build.VERSION.SDK_INT>=29?getSystemService(PowerManager.class).getCurrentThermalStatus():0;
  boolean hot=temp>=42||th>=3,warm=temp>=38||th>=2;
  coolState.setText(hot?"🔥 Hot — cool it down now":warm?"🌡 Warm":"❄ Temperature normal");coolState.setTextColor(hot?RED:warm?AMBER:GREEN);
  coolTips.setText(hot||warm?"• Close or force-stop your heaviest app\n• Unplug the charger and remove the case\n• Lower brightness, turn on battery saver\n• Move out of sun; avoid gaming or video until it cools\nAn app can't actively cool hardware; these cut the heat sources.":"No action needed. Open this card again if the phone gets hot.");
  graph.invalidate();
 }
}
