package ir.madar
import android.Manifest
import android.app.*
import android.appwidget.*
import android.content.*
import android.location.LocationManager
import android.location.Geocoder
import android.os.Bundle
import android.provider.CalendarContract
import android.widget.RemoteViews
import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.URL
import java.net.HttpURLConnection
import java.util.Date
import java.util.Locale
import java.time.*
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import java.security.KeyStore
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

fun dateFa(): String = SimpleDateFormat("EEEE d MMMM yyyy", ULocale("fa_IR@calendar=persian")).format(Date())
fun prefs(c:Context)=c.getSharedPreferences("madar",0)
object Vault {
 private fun key():javax.crypto.SecretKey { val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}; (ks.getKey("madar_tokens",null) as? javax.crypto.SecretKey)?.let{return it}; return KeyGenerator.getInstance("AES","AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder("madar_tokens",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())}.generateKey() }
 fun put(c:Context,n:String,v:String){val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());prefs(c).edit().putString(n,Base64.encodeToString(cipher.iv+cipher.doFinal(v.toByteArray()),Base64.NO_WRAP)).apply()}
 fun get(c:Context,n:String):String=runCatching{val b=Base64.decode(prefs(c).getString(n,"")!!,Base64.NO_WRAP);val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12)));String(cipher.doFinal(b.copyOfRange(12,b.size)))}.getOrDefault("")
}
fun fetch(url:String):String { val c=URL(url).openConnection() as HttpURLConnection; c.connectTimeout=10000;c.readTimeout=10000;return try{c.inputStream.bufferedReader().use{it.readText()}}finally{c.disconnect()} }
data class News(val title:String,val time:Long,val link:String)
fun news():List<News>{val xml=fetch("https://news.google.com/rss/search?q=%D8%A7%DB%8C%D8%B1%D8%A7%D9%86+when:1d&hl=fa&gl=IR&ceid=IR:fa");val p=Xml.newPullParser();p.setInput(xml.reader());val out=mutableListOf<News>();var inside=false;var title="";var link="";var time=0L;while(p.eventType!=XmlPullParser.END_DOCUMENT){if(p.eventType==XmlPullParser.START_TAG){when(p.name){"item"->{inside=true;title="";link="";time=0};"title"->if(inside)title=p.nextText();"link"->if(inside)link=p.nextText();"pubDate"->if(inside)time=runCatching{java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z",Locale.US).parse(p.nextText())!!.time}.getOrDefault(0)}}else if(p.eventType==XmlPullParser.END_TAG&&p.name=="item"){inside=false;out.add(News(title,time,link))};p.next()};return out.filter{n->n.title.count{it in '\u0600'..'\u06FF'} >= 5}.distinctBy{it.title}.sortedByDescending{it.time}}
class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.READ_CALENDAR)+if(android.os.Build.VERSION.SDK_INT>=33)arrayOf(Manifest.permission.POST_NOTIFICATIONS)else emptyArray(),1);setContent{MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF60E6D0),background=Color(0xFF0B1423),surface=Color(0xFF142238),onSurface=Color(0xFFEAF2FF),secondary=Color(0xFF9BB2CE))){CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl){Screen()}}}}
 @Composable fun Screen(){
 val scope=rememberCoroutineScope()
 var tab by remember{mutableStateOf(0)}
 var busy by remember{mutableStateOf(false)}
 var status by remember{mutableStateOf("")}
 var place by remember{mutableStateOf(prefs(this).getString("place","موقعیت تعیین نشده")!!)}
 var weather by remember{mutableStateOf(prefs(this).getString("weather","—")!!)}
 var air by remember{mutableStateOf(prefs(this).getString("air","—")!!)}
 var prayer by remember{mutableStateOf(prefs(this).getString("prayer","در انتظار دریافت موقعیت و اوقات شرعی")!!)}
 var market by remember{mutableStateOf("—")}
 var events by remember{mutableStateOf("—")}
 var articles by remember{mutableStateOf(emptyList<News>())}
 var hours by remember{mutableStateOf(8)}
 var waqi by remember{mutableStateOf(Vault.get(this,"waqi"))}
 var wallex by remember{mutableStateOf(Vault.get(this,"wallex"))}
 var issued by remember{mutableStateOf(prefs(this).getString("issued",LocalDate.now().toString())!!)}
 var before by remember{mutableStateOf(prefs(this).getInt("before",10).toString())}
 var lat by remember{mutableStateOf(prefs(this).getString("lat","")!!)}
 var lon by remember{mutableStateOf(prefs(this).getString("lon","")!!)}
 var clock by remember{mutableStateOf(LocalTime.now().toString().take(5))}
 LaunchedEffect(Unit){while(true){clock=LocalTime.now().toString().take(5);delay(1000)}}
 fun refresh(){scope.launch{
 busy=true;val errors=mutableListOf<String>()
 withContext(Dispatchers.IO){
 fun attempt(n:String,f:()->Unit){try{f()}catch(e:Exception){errors.add(n)}}
 attempt("موقعیت"){val lm=getSystemService(LocationManager::class.java);val loc=lm.getProviders(true).mapNotNull{runCatching{lm.getLastKnownLocation(it)}.getOrNull()}.maxByOrNull{it.time};if(loc!=null){lat=loc.latitude.toString();lon=loc.longitude.toString()};require(lat.toDoubleOrNull()!=null&&lon.toDoubleOrNull()!=null);place=runCatching{val a=Geocoder(this@MainActivity,Locale("fa")).getFromLocation(lat.toDouble(),lon.toDouble(),1)?.firstOrNull();a?.subLocality?:a?.locality?:"$lat, $lon"}.getOrDefault("$lat, $lon")}
 attempt("هوا"){require(lat.isNotBlank()&&lon.isNotBlank());val j=JSONObject(fetch("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,apparent_temperature,relative_humidity_2m&timezone=auto")).getJSONObject("current");weather="${j.getDouble("temperature_2m")}° | محسوس ${j.getDouble("apparent_temperature")}°"}
 attempt("آلودگی"){require(lat.isNotBlank()&&lon.isNotBlank());air=if(waqi.isNotBlank())runCatching{val j=JSONObject(fetch("https://api.waqi.info/feed/geo:$lat;$lon/?token=${java.net.URLEncoder.encode(waqi,"UTF-8")}"));"AQI ${j.getJSONObject("data").getInt("aqi")} • WAQI"}.getOrElse{modelAir(lat,lon)}else modelAir(lat,lon)}
 attempt("اذان"){if(lat.isBlank()||lon.isBlank()){prayer="برای محاسبه اوقات شرعی، موقعیت مکانی را فعال کنید";error("location")};val d=LocalDate.now();val j=JSONObject(fetch("https://api.aladhan.com/v1/timings/${d.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"))}?latitude=$lat&longitude=$lon&method=7")).getJSONObject("data").getJSONObject("timings");prayer=listOf("Fajr" to "صبح","Sunrise" to "طلوع","Dhuhr" to "ظهر","Sunset" to "غروب","Maghrib" to "مغرب","Midnight" to "نیمه‌شب").joinToString(" | "){(k,v)->"$v ${j.getString(k).take(5)}"};runCatching{schedule(j,before.toIntOrNull()?:10)}}
 attempt("دلار"){val j=JSONObject(fetch("https://nerkhara.com/api/v1/latest/usd.json"));market="دلار: ${j.opt("price")?:j.opt("value")?:j.toString()}"}
 attempt("والکس"){val j=JSONObject(fetch("https://api.wallex.ir/v1/markets"));val b=j.getJSONObject("result").getJSONObject("symbols").getJSONObject("BTCTMN").getJSONObject("stats");market+="\nبیت‌کوین: ${b.optString("lastPrice")} تومان"}
 attempt("تقویم"){events=readEvents()};attempt("اخبار"){articles=news()}
 }
 prefs(this@MainActivity).edit().putString("place",place).putString("lat",lat).putString("lon",lon).putString("weather",weather).putString("air",air).putString("prayer",prayer).putString("events",events).apply()
 MadarWidget.updateAll(this@MainActivity);status=if(errors.isEmpty())"به‌روز شد" else "خطا یا عدم دسترسی: ${errors.joinToString("، ")}";busy=false
 }}
 LaunchedEffect(Unit){refresh()}
 Scaffold(bottomBar={NavigationBar{listOf("خانه","اخبار","تنظیمات").forEachIndexed{i,t->NavigationBarItem(selected=tab==i,onClick={tab=i},icon={Text(listOf("◉","▤","⚙")[i])},label={Text(t)})}}}){pad->
 Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
 Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Column{Text("مدار",fontWeight=FontWeight.Bold,fontSize=26.sp);Text("نمای امروز",color=MaterialTheme.colorScheme.secondary,fontSize=12.sp)};IconButton(onClick={refresh()},enabled=!busy){if(busy) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp) else Text("↻",fontSize=28.sp,color=MaterialTheme.colorScheme.primary)}}
 if(tab==0){Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFF18354A))){Column(Modifier.padding(22.dp)){Text(clock,fontSize=54.sp,fontWeight=FontWeight.Light,color=Color(0xFF60E6D0));Text(dateFa(),fontSize=17.sp);Text(place,color=MaterialTheme.colorScheme.secondary)}};Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Box(Modifier.weight(1f)){Tile("هواشناسی",weather)};Box(Modifier.weight(1f)){Tile("کیفیت هوا",air)}};Tile("اوقات شرعی",prayer.replace(" | ","\n"));Tile("برنامه امروز",events);Tile("بازار",market);Text(status,fontSize=11.sp,color=MaterialTheme.colorScheme.secondary)}
 else if(tab==1){Row{listOf(1,8,24).forEach{h->FilterChip(selected=hours==h,onClick={hours=h},label={Text("$h ساعت")})}};articles.filter{it.time>=System.currentTimeMillis()-hours*3600000L}.take(30).forEach{a->TextButton(onClick={runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(a.link)))}}){Text(a.title)}}}
 else{OutlinedTextField(waqi,{waqi=it},label={Text("توکن WAQI")},visualTransformation=PasswordVisualTransformation());OutlinedTextField(wallex,{wallex=it},label={Text("توکن والکس")},visualTransformation=PasswordVisualTransformation());OutlinedTextField(issued,{issued=it},label={Text("تاریخ صدور میلادی YYYY-MM-DD")});Text(runCatching{"انقضا: ${LocalDate.parse(issued).plusDays(90)}"}.getOrDefault("تاریخ نامعتبر"));OutlinedTextField(lat,{lat=it},label={Text("عرض جغرافیایی")});OutlinedTextField(lon,{lon=it},label={Text("طول جغرافیایی")});OutlinedTextField(before,{before=it},label={Text("دقایق پیش از اذان")});Button(onClick={Vault.put(this@MainActivity,"waqi",waqi);Vault.put(this@MainActivity,"wallex",wallex);prefs(this@MainActivity).edit().putString("issued",issued).putInt("before",(before.toIntOrNull()?:10).coerceIn(0,60)).putString("lat",lat).putString("lon",lon).apply();refresh()}){Text("ذخیره و دریافت اطلاعات")};if(android.os.Build.VERSION.SDK_INT>=31)Button(onClick={startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))}){Text("مجوز اعلان دقیق")}}
 }}
 }
 @Composable fun Tile(t:String,v:String){Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFF142238))){Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){Text(t,fontSize=13.sp,color=Color(0xFF60E6D0),fontWeight=FontWeight.Bold);Text(v,fontSize=16.sp,lineHeight=25.sp)}}}
 fun modelAir(lat:String,lon:String):String{val j=JSONObject(fetch("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi,pm2_5" )).getJSONObject("current");return "AQI ${j.optInt("us_aqi")} • مدل Open-Meteo"}
 fun readEvents():String{val start=LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();val end=start+86400000;val uri=ContentUris.appendId(ContentUris.appendId(CalendarContract.Instances.CONTENT_URI.buildUpon(),start),end).build();return contentResolver.query(uri,arrayOf("title","begin"),null,null,"begin ASC")?.use{c->buildString{while(c.moveToNext())append(java.text.SimpleDateFormat("HH:mm",Locale.US).format(Date(c.getLong(1)))+"  "+c.getString(0)+"\n")}}?.ifBlank{"جلسه‌ای ثبت نشده"}?:"—"}
 fun schedule(j:JSONObject,before:Int){val am=getSystemService(AlarmManager::class.java);listOf("Fajr" to "صبح","Dhuhr" to "ظهر","Maghrib" to "مغرب").forEachIndexed{i,(k,v)->val t=LocalTime.parse(j.getString(k).take(5));val ms=LocalDate.now().atTime(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();listOf(0,before).distinct().forEachIndexed{n,b->val at=ms-b*60000L;if(at>System.currentTimeMillis()){val pi=PendingIntent.getBroadcast(this,i*2+n,Intent(this,PrayerAlarm::class.java).putExtra("text",if(b==0)"اذان $v" else "اللهم صل علی محمد و آل محمد"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);if(android.os.Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms())am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)}}}}
}
class PrayerAlarm:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){val m=c.getSystemService(NotificationManager::class.java);m.createNotificationChannel(NotificationChannel("prayer","اوقات شرعی",NotificationManager.IMPORTANCE_HIGH));val t=i.getStringExtra("text")?:"اذان";m.notify(t.hashCode(),Notification.Builder(c,"prayer").setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(t).build())}}
class MadarWidget:AppWidgetProvider(){override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray){ids.forEach{id->val p=prefs(c);val r=RemoteViews(c.packageName,R.layout.widget);r.setTextViewText(R.id.summary,dateFa()+"\n"+p.getString("place","")+" • "+p.getString("weather","—")+"\n"+p.getString("air","—")+"\n"+p.getString("prayer","—")+"\n"+p.getString("events","")?.lineSequence()?.firstOrNull().orEmpty());r.setOnClickPendingIntent(R.id.summary,PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE));m.updateAppWidget(id,r)}};companion object{fun updateAll(c:Context){val m=AppWidgetManager.getInstance(c);MadarWidget().onUpdate(c,m,m.getAppWidgetIds(ComponentName(c,MadarWidget::class.java)))}}}
