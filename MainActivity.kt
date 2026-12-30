package com.samendra.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class ChatLine(val text: String, val user: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SamendraApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SamendraApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("samendra_memory", 0) }
    val lines = remember {
        mutableStateListOf<ChatLine>().apply {
            val saved = prefs.getString("history", null)
            if (!saved.isNullOrBlank()) {
                runCatching {
                    val arr = org.json.JSONArray(saved)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(ChatLine(o.getString("text"), o.getBoolean("user")))
                    }
                }
            }
        }
    }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var responseId by remember { mutableStateOf(prefs.getString("response_id", null)) }
    var tab by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }

    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("bn", "IN")
            }
        }
        tts = engine
        onDispose { engine.stop(); engine.shutdown() }
    }

    fun persist() {
        val arr = org.json.JSONArray()
        lines.takeLast(100).forEach {
            arr.put(JSONObject().put("text", it.text).put("user", it.user))
        }
        prefs.edit().putString("history", arr.toString())
            .putString("response_id", responseId).apply()
    }

    suspend fun sendChat(message: String, web: Boolean = true) {
        busy = true
        try {
            val payload = JSONObject().apply {
                put("message", message)
                put("use_web", web)
                responseId?.let { put("previous_response_id", it) }
            }
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url(BuildConfig.BACKEND_URL + "chat")
                .addHeader("X-App-Token", BuildConfig.APP_API_TOKEN)
                .post(body).build()
            val obj = withContext(Dispatchers.IO) {
                http.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) error("Server error ${response.code}: ${response.body?.string()}")
                    JSONObject(response.body!!.string())
                }
            }
            val answer = obj.getString("reply")
            responseId = obj.getString("response_id")
            lines.add(ChatLine(answer, false))
            persist()
            tts?.language = if (answer.any { it in '\u0980'..'\u09FF' }) Locale("bn", "IN") else Locale.US
            tts?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "samendra-reply")
        } catch (e: Exception) {
            lines.add(ChatLine("সমস্যা: ${e.message}", false))
        } finally {
            busy = false
        }
    }

    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busy = true
                lines.add(ChatLine("ডকুমেন্ট বিশ্লেষণ করা হচ্ছে…", false))
                try {
                    val fileName = "selected_document"
                    val temp = File(context.cacheDir, fileName)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)!!.use { input ->
                            temp.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    val requestBody = temp.asRequestBody("application/octet-stream".toMediaType())
                    val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("question", "এই ডকুমেন্টটি বিশ্লেষণ করো। মূল তথ্য, তারিখ, নাম, পরিমাণ, সিদ্ধান্ত ও করণীয় উল্লেখ করো।")
                        .addFormDataPart("file", fileName, requestBody).build()
                    val req = Request.Builder().url(BuildConfig.BACKEND_URL + "analyze")
                        .addHeader("X-App-Token", BuildConfig.APP_API_TOKEN)
                        .post(multipart).build()
                    val obj = withContext(Dispatchers.IO) {
                        http.newCall(req).execute().use {
                            if (!it.isSuccessful) error("Server error ${it.code}: ${it.body?.string()}")
                            JSONObject(it.body!!.string())
                        }
                    }
                    lines.add(ChatLine(obj.getString("reply"), false))
                    persist()
                } catch (e: Exception) {
                    lines.add(ChatLine("ডকুমেন্ট বিশ্লেষণ ব্যর্থ: ${e.message}", false))
                } finally { busy = false }
            }
        }
    }

    val speechPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSpeech(context) { input = it }
    }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("Samendra AI Agent") })
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
                TabRow(selectedTabIndex = tab) {
                    listOf("চ্যাট", "জমি মাপ", "ডকুমেন্ট").forEachIndexed { i, title ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                    }
                }
                when (tab) {
                    0 -> {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(lines) { line ->
                                Surface(
                                    color = if (line.user) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        (if (line.user) "আপনি: " else "Samendra AI: ") + line.text,
                                        Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = input, onValueChange = { input = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("প্রশ্ন লিখুন…") }
                            )
                            IconButton(onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                                    == PackageManager.PERMISSION_GRANTED) {
                                    startSpeech(context) { input = it }
                                } else speechPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }) { Text("🎙") }
                            Button(enabled = !busy && input.isNotBlank(), onClick = {
                                val q = input.trim()
                                input = ""
                                lines.add(ChatLine(q, true)); persist()
                                scope.launch { sendChat(q) }
                            }) { Text(if (busy) "…" else "পাঠান") }
                        }
                        TextButton(onClick = {
                            lines.clear(); responseId = null
                            prefs.edit().remove("history").remove("response_id").apply()
                        }) { Text("Memory / Chat পরিষ্কার করুন") }
                    }
                    1 -> LandCalculator()
                    else -> {
                        Text("PDF, Word, Excel, PowerPoint, TXT বা CSV নির্বাচন করুন।", Modifier.padding(12.dp))
                        Button(onClick = {
                            docPicker.launch(arrayOf(
                                "application/pdf",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                "text/plain", "text/csv"
                            ))
                        }) { Text("ডকুমেন্ট নির্বাচন ও বিশ্লেষণ") }
                    }
                }
            }
        }
    }
}

fun startSpeech(context: android.content.Context, onText: (String) -> Unit) {
    if (!SpeechRecognizer.isRecognitionAvailable(context)) return
    val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-IN")
        putExtra(RecognizerIntent.EXTRA_PROMPT, "বলুন…")
    }
    recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) onText(text)
            recognizer.destroy()
        }
        override fun onError(error: Int) { recognizer.destroy() }
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    })
    recognizer.startListening(intent)
}

@Composable
fun LandCalculator() {
    var a by remember { mutableStateOf("10") }
    var b by remember { mutableStateOf("12") }
    var c by remember { mutableStateOf("14") }
    var unit by remember { mutableStateOf("ft") }
    val factor = if (unit == "ft") 1.0 else 3.280839895
    val result = remember(a, b, c, unit) {
        val x = a.toDoubleOrNull()?.times(factor)
        val y = b.toDoubleOrNull()?.times(factor)
        val z = c.toDoubleOrNull()?.times(factor)
        if (x == null || y == null || z == null || x + y <= z || x + z <= y || y + z <= x) null
        else {
            val s = (x + y + z) / 2.0
            val areaSqFt = kotlin.math.sqrt(s * (s-x) * (s-y) * (s-z))
            areaSqFt
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Heron's Formula", style = MaterialTheme.typography.titleLarge)
        Text("ত্রিভুজের তিন বাহু দিন")
        OutlinedTextField(a, { a = it }, label = { Text("বাহু A") })
        OutlinedTextField(b, { b = it }, label = { Text("বাহু B") })
        OutlinedTextField(c, { c = it }, label = { Text("বাহু C") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = unit == "ft", onClick = { unit = "ft" }, label = { Text("Feet") })
            FilterChip(selected = unit == "m", onClick = { unit = "m" }, label = { Text("Meter") })
        }
        if (result != null) {
            Text("Area: %.3f sq ft".format(result))
            Text("Decimal: %.5f".format(result / 435.6))
            Text("Satak: %.5f".format(result / 435.6))
            Text("Acre: %.6f".format(result / 43560.0))
            Text("Kani (Tripura conventional 1 kani = 17,280 sq ft): %.5f".format(result / 17280.0))
        } else Text("বাহুগুলি সঠিক ত্রিভুজ গঠন করছে না।")
        Text("দ্রষ্টব্য: Kani-এর স্থানীয়/রেকর্ডভিত্তিক মান যাচাই করুন। এখানে 17,280 sq ft ধরা হয়েছে।",
            style = MaterialTheme.typography.bodySmall)
    }
}
