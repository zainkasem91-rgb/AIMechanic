package com.ai.mechanic

import android.Manifest
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val apiKey = "AQ.Ab8RN6IZ8Y7EF6qL8iskmelPnoOVMHnpOa317t3NIXKgK-Bw1A"
    private var selectedFileUri: Uri? = null
    private var selectedMimeType: String = "image/jpeg"

    private lateinit var chatHistory: TextView
    private lateinit var etMessage: EditText
    private lateinit var fileStatus: TextView
    private lateinit var scrollView: ScrollView

    private val pickMedia = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            selectedFileUri = uri
            selectedMimeType = contentResolver.getType(uri) ?: "image/jpeg"
            fileStatus.text = "📎 تم إرفاق ملف بنجاح وجاهز للإرسال"
            fileStatus.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        chatHistory = findViewById(R.id.chatHistory)
        etMessage = findViewById(R.id.etMessage)
        fileStatus = findViewById(R.id.fileStatus)
        scrollView = findViewById(R.id.scrollView)

        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)

        findViewById<Button>(R.id.btnAttach).setOnClickListener {
            pickMedia.launch("*/*")
        }

        findViewById<Button>(R.id.btnSend).setOnClickListener {
            val text = etMessage.text.toString().trim()
            if (text.isEmpty() && selectedFileUri == null) return@setOnClickListener

            appendChat("👤 أنت:\n$text\n\n⏳ جاري التشخيص...\n\n")
            etMessage.setText("")
            val currentUri = selectedFileUri
            selectedFileUri = null
            fileStatus.visibility = View.GONE

            sendToGemini(text, currentUri)
        }
    }

    private fun appendChat(msg: String) {
        runOnUiThread {
            chatHistory.append(msg)
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun sendToGemini(userText: String, fileUri: Uri?) {
        thread {
            try {
                val parts = JSONArray()
                val prompt = "أنت ميكانيكي سيارات خبير. شخص العطل بدقة باللغة العربية، واسأل أسئلة توضيحية إذا لزم الأمر، وقدم حلولاً مؤقتة للوصول لأقرب ميكانيكي بأمان.\nوصف المستخدم: $userText"
                parts.put(JSONObject().put("text", prompt))

                if (fileUri != null) {
                    val bytes = contentResolver.openInputStream(fileUri)?.readBytes()
                    if (bytes != null) {
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        val inlineData = JSONObject().put("mime_type", selectedMimeType).put("data", b64)
                        parts.put(JSONObject().put("inline_data", inlineData))
                    }
                }

                val payload = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                val url = URL("https://googleapis.com")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.outputStream.write(payload.toString().toByteArray())

                val responseText = if (conn.responseCode == 200) {
                    conn.inputStream.bufferedReader().readText()
                } else {
                    conn.errorStream.bufferedReader().readText()
                }

                val jsonRes = JSONObject(responseText)
                if (jsonRes.has("candidates")) {
                    val reply = jsonRes.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                    val mechanics = fetchNearbyMechanics()
                    appendChat("🔧 الميكانيكي الذكي:\n$reply\n$mechanics\n------------------------\n\n")
                } else {
                    appendChat("⚠️ خطأ من الخادم: $responseText\n\n")
                }
            } catch (e: Exception) {
                appendChat("⚠️ تعذر الاتصال: تأكد من الإنترنت أو تشغيل VPN على الجوال.\n\n")
            }
        }
    }

    private fun fetchNearbyMechanics(): String {
        try {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return ""
            val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: return ""
            val query = "[out:json];(node[\"craft\"=\"car_repair\"](around:5000,${loc.latitude},${loc.longitude});node[\"shop\"=\"car_repair\"](around:5000,${loc.latitude},${loc.longitude}););out;"
            val url = URL("https://overpass-api.de")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.outputStream.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray())
            val res = JSONObject(conn.inputStream.bufferedReader().readText())
            val elements = res.getJSONArray("elements")
            if (elements.length() == 0) return ""
            val sb = StringBuilder("\n📍 أقرب ورشات الصيانة إليك:\n")
            for (i in 0 until minOf(4, elements.length())) {
                val tags = elements.getJSONObject(i).optJSONObject("tags")
                val name = tags?.optString("name", "ورشة صيانة سيارات") ?: "ورشة صيانة سيارات"
                val phone = tags?.optString("phone", "غير متوفر") ?: "غير متوفر"
                sb.append("• $name (هاتف: $phone)\n")
            }
            return sb.toString()
        } catch (_: Exception) { return "" }
    }
}
