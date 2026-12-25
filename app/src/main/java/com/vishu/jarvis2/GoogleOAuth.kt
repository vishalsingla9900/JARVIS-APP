package com.vishu.jarvis2
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

object GoogleOAuth {
 private const val BASE="https://jarvis-auth-api.vishal1604422.workers.dev"
 private const val PREFS="j"
 private const val DEVICE_KEY="google_device_id"
 private const val CONNECTED_KEY="google_connected_email"
 private const val SESSION_KEY="jarvis_auth_token"
 private fun deviceId(c:Context):String { val p=c.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE);val old=p.getString(DEVICE_KEY,null);if(!old.isNullOrBlank())return old;val id=UUID.randomUUID().toString();p.edit().putString(DEVICE_KEY,id).apply();return id }
 fun connectorDeviceId(c:Context)=deviceId(c)
 fun sessionToken(c:Context):String {
  val prefs=c.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
  val stored=prefs.getString(SESSION_KEY,"").orEmpty()
  if(stored.isBlank()) return ""
  val clear=runCatching{ApiKeyVault.reveal(stored)}.getOrDefault("")
  if(clear.isNotBlank()&&clear==stored) runCatching{prefs.edit().putString(SESSION_KEY,ApiKeyVault.protect(clear)).apply()}
  return clear
 }
 fun hasSession(c:Context)=sessionToken(c).isNotBlank()
 fun start(c:Context){val u=Uri.parse("$BASE/oauth/google/start").buildUpon().appendQueryParameter("device_id",deviceId(c)).build();c.startActivity(Intent(Intent.ACTION_VIEW,u))}
 fun complete(c:Context,code:String,callback:(Boolean,String?)->Unit){Thread{var ok=false;var email:String?=null;try{val h=(URL("$BASE/auth/google/complete").openConnection() as HttpURLConnection).apply{requestMethod="POST";connectTimeout=15000;readTimeout=15000;doOutput=true;setRequestProperty("Content-Type","application/json")};h.outputStream.use{it.write(JSONObject().put("code",code).toString().toByteArray(Charsets.UTF_8))};val body=(if(h.responseCode in 200..299)h.inputStream else h.errorStream).bufferedReader().use{it.readText()};h.disconnect();val d=JSONObject(body);if(d.optBoolean("success")&&d.optString("token").isNotBlank()){email=d.optJSONObject("user")?.optString("email");c.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(SESSION_KEY,ApiKeyVault.protect(d.optString("token"))).putString(CONNECTED_KEY,email.orEmpty()).apply();ok=true}}catch(_:Exception){};(c as? android.app.Activity)?.runOnUiThread{callback(ok,email)}}.start()}
 fun connectedEmail(c:Context)=c.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(CONNECTED_KEY,"").orEmpty()
 fun refresh(c:Context,callback:(Boolean,String?)->Unit){val app=c.applicationContext;val id=deviceId(app);Thread{var connected=false;var email:String?=null;try{val h=(URL("$BASE/google/status?device_id=$id").openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=10000;readTimeout=10000;setRequestProperty("Authorization","Bearer "+sessionToken(app))};val body=(if(h.responseCode in 200..299)h.inputStream else h.errorStream).bufferedReader().use{it.readText()};h.disconnect();val d=JSONObject(body);connected=d.optBoolean("connected",false);email=d.optString("email").takeIf{it.isNotBlank()&&it!="null"}}catch(_:Exception){};app.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(CONNECTED_KEY,if(connected)email.orEmpty() else "").apply();(c as? android.app.Activity)?.runOnUiThread{callback(connected,email)}}.start()}
}