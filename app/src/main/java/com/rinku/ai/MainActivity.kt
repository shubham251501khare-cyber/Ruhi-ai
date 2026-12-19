
package com.rinku.ai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private val Red = Color(0xFFFF1738)
private val Dark = Color(0xFF08080D)
private val Panel = Color(0xFF17131C)
private val White = Color.White
private val Grey = Color(0xFFAAA5B0)

object GeminiClient {
    suspend fun ask(apiKey: String, prompt: String): String =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val url = URL(
                    "https://generativelanguage.googleapis.com/v1beta/" +
                        "models/gemini-3.5-flash-lite:generateContent"
                )
                connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("x-goog-api-key", apiKey.trim())
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.doOutput = true

                val body = JSONObject()
                    .put(
                        "contents",
                        org.json.JSONArray().put(
                            JSONObject().put(
                                "parts",
                                org.json.JSONArray().put(
                                    JSONObject().put("text", prompt)
                                )
                            )
                        )
                    )

                connection.outputStream.use { it.write(body.toString().toByteArray()) }

                val code = connection.responseCode
                val stream = if (code in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
                val response = stream?.bufferedReader()?.use { it.readText() } ?: ""

                if (code !in 200..299) {
                    val error = try {
                        JSONObject(response).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) {
                        null
                    }
                    "Gemini error ($code): ${error ?: "Request failed"}"
                } else {
                    val candidates = JSONObject(response).optJSONArray("candidates")
                    val text = candidates
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        ?.trim()

                    if (!text.isNullOrBlank()) text else "Gemini returned an empty reply"
                }
            } catch (error: Exception) {
                "Connection error: ${error.message ?: "Could not reach Gemini"}"
            } finally {
                connection?.disconnect()
            }
        }
}

class MainActivity : ComponentActivity() {
    private var speechRecognizer: SpeechRecognizer? = null
    private var micPermissionAction: (() -> Unit)? = null
    private var onSpeechStatus: ((String) -> Unit)? = null
    private var pendingTorchAction: (() -> Unit)? = null
    private var pendingTorchResult: ((String, Boolean) -> Unit)? = null
    private var textToSpeech: TextToSpeech? = null
    private var textToSpeechInitialized = false
    private var textToSpeechReady = false
    private var pendingSpeech: Pair<String, () -> Unit>? = null
    private val speechCallbacks = mutableMapOf<String, () -> Unit>()

    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                micPermissionAction?.invoke()
            } else {
                onSpeechStatus?.invoke("Microphone permission denied")
            }
            micPermissionAction = null
        }

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingTorchAction
            val callback = pendingTorchResult
            pendingTorchAction = null
            pendingTorchResult = null
            if (granted) {
                action?.invoke()
            } else {
                callback?.invoke("Camera permission is needed for flashlight control", true)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(12, 8, 14)
        window.navigationBarColor = android.graphics.Color.rgb(12, 8, 14)
        textToSpeech = TextToSpeech(this) { result ->
            textToSpeechInitialized = true
            if (result == TextToSpeech.SUCCESS) {
                textToSpeechReady = true
                val hindi = Locale("hi", "IN")
                val hindiResult = textToSpeech?.setLanguage(hindi)
                if (hindiResult == TextToSpeech.LANG_MISSING_DATA ||
                    hindiResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech?.setLanguage(Locale.getDefault())
                }
                textToSpeech?.setSpeechRate(0.95f)
                pendingSpeech?.let { (text, onDone) ->
                    pendingSpeech = null
                    speakReady(text, onDone)
                }
            } else {
                runOnUiThread {
                    onSpeechStatus?.invoke("Text-to-speech is not available on this device")
                    pendingSpeech?.second?.invoke()
                    pendingSpeech = null
                }
            }
        }
        setContent {
            MaterialTheme {
                RinkuApp(activity = this)
            }
        }
    }

    fun startListening(onResult: (String) -> Unit, onStatus: (String) -> Unit) {
        onSpeechStatus = onStatus

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            micPermissionAction = { startListening(onResult, onStatus) }
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            onStatus("Speech recognition is not available on this device")
            return
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStatus("Listening...")
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                        SpeechRecognizer.ERROR_CLIENT -> "Microphone client error"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone permission is required"
                        SpeechRecognizer.ERROR_NETWORK ->
                            "Network unavailable for voice recognition"
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Voice recognition timed out"
                        SpeechRecognizer.ERROR_NO_MATCH -> "I could not understand that"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                            "Voice recognizer is busy"
                        SpeechRecognizer.ERROR_SERVER -> "Voice recognition server error"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
                        else -> "Voice recognition failed"
                    }
                    onStatus(message)
                }

                override fun onResults(results: Bundle) {
                    val text = results
                        .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        onResult(text)
                    } else {
                        onStatus("I could not understand that")
                    }
                }

                override fun onPartialResults(partialResults: Bundle) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            startListening(intent)
        }
    }

    fun speak(text: String, onDone: () -> Unit) {
        if (textToSpeechReady) {
            speakReady(text, onDone)
        } else if (textToSpeechInitialized) {
            onSpeechStatus?.invoke("Text-to-speech is not available on this device")
            onDone()
        } else {
            pendingSpeech = text to onDone
        }
    }

    fun executeVoiceCommand(
        command: String,
        onResult: (String, Boolean) -> Unit
    ): Boolean {
        val original = command.trim()
        val normalized = original.lowercase(Locale.ROOT)
        val torchOn = normalized.containsAny(
            "flashlight on", "torch on", "turn on flashlight", "turn on torch",
            "light on", "flashlight chalu", "torch chalu", "torch jalao", "torch चालू",
            "टॉर्च चालू", "फ्लैशलाइट चालू", "टॉर्च जलाओ"
        )
        val torchOff = normalized.containsAny(
            "flashlight off", "torch off", "turn off flashlight", "turn off torch",
            "light off", "flashlight band", "torch band", "torch bujhao", "torch बंद",
            "टॉर्च बंद", "फ्लैशलाइट बंद"
        )
        if (torchOn || torchOff) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
            ) {
                setFlashlight(torchOn, onResult)
            } else {
                pendingTorchAction = { setFlashlight(torchOn, onResult) }
                pendingTorchResult = onResult
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
            return true
        }

        val volumeDirection = when {
            normalized.containsAny(
                "volume up", "increase volume", "turn up volume", "awaz badhao",
                "volume badhao", "आवाज़ बढ़ाओ", "वॉल्यूम बढ़ाओ"
            ) -> AudioManager.ADJUST_RAISE
            normalized.containsAny(
                "volume down", "decrease volume", "turn down volume", "awaz kam",
                "volume kam", "आवाज़ कम", "वॉल्यूम कम"
            ) -> AudioManager.ADJUST_LOWER
            else -> null
        }
        if (volumeDirection != null) {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                volumeDirection,
                AudioManager.FLAG_SHOW_UI
            )
            onResult(
                if (volumeDirection == AudioManager.ADJUST_RAISE) {
                    "Media volume increased"
                } else {
                    "Media volume decreased"
                },
                true
            )
            return true
        }

        val systemSettingsIntent = when {
            normalized.containsAny("wifi settings", "wifi kholo", "वाई फाई खोलो", "वाई-फाई खोलो") ->
                Intent(Settings.ACTION_WIFI_SETTINGS)
            normalized.containsAny("bluetooth settings", "bluetooth kholo", "ब्लूटूथ खोलो") ->
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            normalized.containsAny("open settings", "settings kholo", "सेटिंग्स खोलो") ->
                Intent(Settings.ACTION_SETTINGS)
            else -> null
        }
        if (systemSettingsIntent != null) {
            openExternalScreen(systemSettingsIntent, "Opening Settings", onResult)
            return true
        }

        val callNumber = Regex(
            "^(?:call|dial)\\s+([+\\d][\\d\\s().-]*)$|^([+\\d][\\d\\s().-]*)\\s+ko call karo$"
        ).find(normalized)
        if (callNumber != null) {
            val number = (callNumber.groups[1]?.value ?: callNumber.groups[2]?.value)
                ?.toPhoneNumber()
            if (number.isNullOrBlank()) {
                onResult("Say call followed by the phone number", true)
            } else {
                val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                openExternalScreen(intent, "Opening the dialer for $number", onResult)
            }
            return true
        }

        val sms = Regex(
            "^(?:text|sms|message)(?:\\s+to)?\\s+([+\\d][\\d\\s().-]*?)\\s+(?:saying|message)\\s+(.+)$|" +
                "^sms\\s+([+\\d][\\d\\s().-]*?)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(original)
        if (sms != null) {
            val number = (sms.groups[1]?.value ?: sms.groups[3]?.value)?.toPhoneNumber()
            val message = sms.groups[2]?.value ?: sms.groups[4]?.value
            if (number.isNullOrBlank() || message.isNullOrBlank()) {
                onResult("Say SMS, the phone number, then the message", true)
            } else {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
                    .putExtra("sms_body", message)
                openExternalScreen(intent, "Opening a text to $number for you to review", onResult)
            }
            return true
        }

        val appName = Regex("^(?:open|launch|start)\\s+(.+)$")
            .find(normalized)?.groupValues?.get(1)
            ?: Regex("^(.+?)\\s+(?:khol[o]?|kholo|khol do|खोलो|खोलें)$")
                .find(normalized)?.groupValues?.get(1)
        if (appName != null) {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = packageManager.queryIntentActivities(launcherIntent, 0)
            val exactMatch = apps.firstOrNull {
                it.loadLabel(packageManager).toString().equals(appName, ignoreCase = true)
            }
            val partialMatches = apps.filter {
                val label = it.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
                label.contains(appName) || appName.contains(label)
            }
            val match = exactMatch ?: partialMatches.singleOrNull()

            if (match == null) {
                onResult("I could not find the app $appName", true)
            } else {
                val intent = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
                if (intent == null) {
                    onResult("Could not open ${match.loadLabel(packageManager)}", true)
                } else {
                    openExternalScreen(
                        intent,
                        "Opening ${match.loadLabel(packageManager)}",
                        onResult
                    )
                }
            }
            return true
        }

        return false
    }

    private fun setFlashlight(enabled: Boolean, onResult: (String, Boolean) -> Unit) {
        val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = try {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: CameraAccessException) {
            onResult("Could not access the flashlight on this device", true)
            return
        }
        if (cameraId == null) {
            onResult("This device does not have a flashlight", true)
            return
        }

        try {
            cameraManager.setTorchMode(cameraId, enabled)
            onResult(if (enabled) "Flashlight turned on" else "Flashlight turned off", true)
        } catch (_: CameraAccessException) {
            onResult("Could not change flashlight state", true)
        } catch (_: IllegalArgumentException) {
            onResult("Could not change flashlight state", true)
        } catch (_: SecurityException) {
            onResult("Could not change flashlight state", true)
        }
    }

    private fun openExternalScreen(
        intent: Intent,
        message: String,
        onResult: (String, Boolean) -> Unit
    ) {
        try {
            stopListening()
            startActivity(intent)
            onResult(message, false)
        } catch (_: ActivityNotFoundException) {
            onResult("No app is available to handle that command", true)
        }
    }

    private fun speakReady(text: String, onDone: () -> Unit) {
        val utteranceId = System.currentTimeMillis().toString()
        speechCallbacks[utteranceId] = onDone
        textToSpeech?.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}

                override fun onDone(id: String?) {
                    finishSpeaking(id)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    finishSpeaking(id)
                }
            }
        )
        val result = textToSpeech?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            utteranceId
        )
        if (result == TextToSpeech.ERROR) {
            finishSpeaking(utteranceId)
            onSpeechStatus?.invoke("Could not play the spoken reply")
        }
    }

    private fun finishSpeaking(utteranceId: String?) {
        if (utteranceId == null) return
        runOnUiThread {
            speechCallbacks.remove(utteranceId)?.invoke()
        }
    }

    fun stopListening() {
        onSpeechStatus = null
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        textToSpeech?.stop()
        speechCallbacks.clear()
        pendingSpeech = null
    }

    override fun onDestroy() {
        stopListening()
        textToSpeech?.shutdown()
        super.onDestroy()
    }
}

private fun String.containsAny(vararg phrases: String): Boolean =
    phrases.any { contains(it) }

private fun String.toPhoneNumber(): String =
    filter { it.isDigit() || it == '+' }
        .mapNotNull { char ->
            val digit = Character.digit(char, 10)
            when {
                digit >= 0 -> ('0'.code + digit).toChar()
                char == '+' -> char
                else -> null
            }
        }
        .joinToString("")

@Composable
fun RinkuApp(activity: MainActivity) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences =
        remember { context.getSharedPreferences("rinku_ai", Context.MODE_PRIVATE) }
    var tab by remember { mutableStateOf("Home") }
    var settings by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var apiKey by remember {
        mutableStateOf(preferences.getString("gemini_api_key", "") ?: "")
    }
    var status by remember { mutableStateOf("Hello! Main Rinku hoon ❤️") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    lateinit var beginListening: () -> Unit

    fun askGemini(prompt: String, speakReply: Boolean = false) {
        if (apiKey.isBlank()) {
            status = "Settings mein Gemini API key add karein"
            settings = true
            activity.stopListening()
            listening = false
            return
        }

        status = "Rinku soch rahi hai..."
        scope.launch {
            val reply = GeminiClient.ask(apiKey, prompt)
            status = reply
            if (speakReply && listening) {
                activity.speak(reply) {
                    if (listening) beginListening()
                }
            }
        }
    }

    beginListening = {
        activity.startListening(
            onResult = { text ->
                val handled = activity.executeVoiceCommand(text) { message, resumeListening ->
                    status = message
                    if (resumeListening) {
                        activity.speak(message) {
                            if (listening) beginListening()
                        }
                    } else {
                        listening = false
                    }
                }
                if (!handled) {
                    status = "You: $text"
                    askGemini(text, speakReply = true)
                }
            },
            onStatus = { message ->
                status = message
                if (message == "No speech detected" ||
                    message == "I could not understand that"
                ) {
                    scope.launch {
                        delay(500)
                        if (listening) beginListening()
                    }
                } else if (message != "Listening...") {
                    listening = false
                }
            }
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Dark)
    ) {
        Column(Modifier.fillMaxSize()) {

            // TOP HEADER
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(size = 42)
                        Spacer(Modifier.width(10.dp))
                        Text("Rinku ", color = White, fontSize = 25.sp,
                            fontWeight = FontWeight.Bold)
                        Text("AI", color = Red, fontSize = 25.sp,
                            fontWeight = FontWeight.Bold)
                    }
                    Text("YOUR PERSONAL AI", color = Grey, fontSize = 9.sp)
                }

                TextButton(onClick = { settings = true }) {
                    Text("⚙", color = White, fontSize = 26.sp)
                }
            }

            // MAIN CONTENT
            Box(
                Modifier.weight(1f).fillMaxWidth()
            ) {
                when (tab) {
                    "Home" -> HomeScreen(
                        listening = listening,
                        status = status,
                        onMic = {
                            if (listening) {
                                activity.stopListening()
                                listening = false
                                status = "Voice mode stopped"
                            } else {
                                listening = true
                                beginListening()
                            }
                        }
                    )

                    "Apps" -> AppsScreen {
                        status = "$it selected"
                    }

                    "Chat" -> ChatScreen(
                        apiKey = apiKey,
                        onMissingKey = {
                            settings = true
                        }
                    )

                    "Tools" -> ToolsScreen {
                        status = "$it selected"
                    }

                    else -> MoreScreen {
                        settings = true
                    }
                }
            }

            // BOTTOM NAVIGATION
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF120E16))
                    .padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    "Home" to "⌂",
                    "Apps" to "▦",
                    "Chat" to "✉",
                    "Tools" to "⚒",
                    "More" to "•••"
                ).forEach { item ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable { tab = item.first }
                            .padding(horizontal = 7.dp)
                    ) {
                        Text(
                            item.second,
                            color = if (tab == item.first) Red else Grey,
                            fontSize = 23.sp
                        )
                        Text(
                            item.first,
                            color = if (tab == item.first) Red else Grey,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        if (settings) {
            Dialog(onDismissRequest = { settings = false }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Panel, RoundedCornerShape(22.dp))
                        .border(1.dp, Red, RoundedCornerShape(22.dp))
                        .padding(20.dp)
                ) {
                    Text("⚙ Rinku AI Settings",
                        color = White, fontSize = 21.sp,
                        fontWeight = FontWeight.Bold)

                    Spacer(Modifier.height(18.dp))
                    Text("Gemini API Key", color = Grey)

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        placeholder = {
                            Text("Enter your API key")
                        },
                        singleLine = true
                    )

                    Spacer(Modifier.height(12.dp))
                    Text("Voice: Female Natural (Coming soon)",
                        color = White)
                    Text("Wake word: Rinku (Coming soon)",
                        color = White)
                    Text("Theme: Red Neon",
                        color = White)

                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = {
                            preferences.edit()
                                .putString("gemini_api_key", apiKey.trim())
                                .apply()
                            status = if (apiKey.trim().isBlank()) {
                                "Gemini API key required"
                            } else {
                                "Gemini API key saved"
                            }
                            settings = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Red
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("SAVE SETTINGS")
                    }
                }
            }
        }
    }
}

@Composable
fun Logo(size: Int) {
    Box(
        Modifier
            .size(size.dp)
            .border(2.dp, Red, CircleShape)
            .background(Color(0xFF200C15), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text("R", color = White, fontSize = (size / 1.7).sp,
            fontWeight = FontWeight.Black)
    }
}

@Composable
fun HomeScreen(
    listening: Boolean,
    status: String,
    onMic: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            tween(1300),
            RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(Color.Green, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text("SYSTEM ONLINE", color = Color.Green, fontSize = 11.sp)
        }

        Spacer(Modifier.height(20.dp))

        Text("Hello, I'm Rinku AI",
            color = White, fontSize = 24.sp,
            fontWeight = FontWeight.Bold)

        Text("Your smart personal assistant",
            color = Grey, fontSize = 13.sp)
        Text(
            "Try: “YouTube kholo”, “torch on”, “volume badhao”",
            color = Grey, fontSize = 11.sp
        )

        Spacer(Modifier.height(30.dp))

        Box(
            Modifier.size((190 * pulse).dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(180.dp)
                    .border(2.dp, Red.copy(alpha = 0.5f), CircleShape)
                    .background(Color(0xFF220813), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(135.dp)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    Color(0xFFFF747F),
                                    Red,
                                    Color(0xFF520014)
                                )
                            ),
                            CircleShape
                        )
                        .border(3.dp, Color(0xFFFFA0A0), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("R", color = White, fontSize = 75.sp,
                        fontWeight = FontWeight.Black)
                }
            }
        }

        Spacer(Modifier.height(25.dp))

        Text(status, color = White, fontSize = 15.sp)

        Spacer(Modifier.height(25.dp))

        Button(
            onClick = onMic,
            modifier = Modifier.size(85.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = Red
            )
        ) {
            Text(if (listening) "■" else "🎙",
                fontSize = 30.sp)
        }

        Spacer(Modifier.height(10.dp))
        Text(
            if (listening) "VOICE MODE ON • TAP TO STOP" else "TAP TO SPEAK",
            color = Grey, fontSize = 11.sp
        )

        Spacer(Modifier.height(28.dp))

        FeatureCard("🤖", "Gemini AI",
            "Connect your AI assistant")
        FeatureCard("🎙", "Voice Assistant",
            "Natural voice experience")
        FeatureCard("🔴", "Rinku Orb",
            "Your animated AI interface")
    }
}

@Composable
fun FeatureCard(icon: String, title: String, subtitle: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .background(Panel, RoundedCornerShape(15.dp))
            .border(1.dp, Color(0xFF44202D),
                RoundedCornerShape(15.dp))
            .padding(15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 25.sp)
        Spacer(Modifier.width(15.dp))
        Column {
            Text(title, color = White, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Grey, fontSize = 11.sp)
        }
    }
}

@Composable
fun AppsScreen(onSelect: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("My Apps", color = White, fontSize = 25.sp,
            fontWeight = FontWeight.Bold)
        Text("Quick access to your apps", color = Grey)
        Spacer(Modifier.height(20.dp))

        val apps = listOf(
            "▶" to "YouTube",
            "G" to "Google",
            "📷" to "Camera",
            "☎" to "Phone",
            "✉" to "Messages",
            "🌐" to "Browser"
        )

        apps.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { app ->
                    Box(
                        Modifier
                            .weight(1f)
                            .padding(6.dp)
                            .background(Panel, RoundedCornerShape(18.dp))
                            .border(1.dp, Red.copy(alpha = 0.5f),
                                RoundedCornerShape(18.dp))
                            .clickable { onSelect(app.second) }
                            .padding(vertical = 27.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(app.first, color = Red, fontSize = 30.sp)
                            Text(app.second, color = White)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun ChatScreen(apiKey: String, onMissingKey: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var messages by remember {
        mutableStateOf(listOf("Rinku: Hello! Main Rinku AI hoon."))
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Rinku Chat", color = White, fontSize = 25.sp,
            fontWeight = FontWeight.Bold)

        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            messages.forEach {
                Text(
                    it,
                    color = White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp)
                        .background(Panel, RoundedCornerShape(15.dp))
                        .padding(14.dp)
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type a message...") },
                singleLine = true
            )
            Spacer(Modifier.width(7.dp))
            Button(
                onClick = {
                    if (input.isNotBlank()) {
                        val prompt = input.trim()
                        messages = messages + "You: $prompt"
                        input = ""
                        if (apiKey.isBlank()) {
                            messages = messages + "Rinku: Settings mein Gemini API key add karein."
                            onMissingKey()
                        } else {
                            messages = messages + "Rinku: Thinking..."
                            scope.launch {
                                val reply = GeminiClient.ask(apiKey, prompt)
                                messages = messages.dropLast(1) +
                                    "Rinku: $reply"
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Red
                )
            ) {
                Text("➤")
            }
        }
    }
}

@Composable
fun ToolsScreen(onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("AI Tools", color = White, fontSize = 25.sp,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(15.dp))
        listOf(
            "💻 Coding Assistant",
            "🔍 Smart Search",
            "📝 Writing Assistant",
            "🌐 Language Translator",
            "⏰ Reminders"
        ).forEach {
            FeatureCard("✦", it, "Tap to explore")
            Spacer(Modifier.height(5.dp))
        }
    }
}

@Composable
fun MoreScreen(onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("More", color = White, fontSize = 26.sp,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        FeatureCard("⚙", "Settings", "Configure Rinku AI")
        FeatureCard("🤖", "Gemini AI", "AI connection")
        FeatureCard("🎙", "Voice Settings", "Voice preferences")
        FeatureCard("ℹ", "About Rinku", "Version 1.0")
        Spacer(Modifier.height(15.dp))
        Button(
            onClick = onSettings,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Red
            )
        ) {
            Text("OPEN SETTINGS")
        }
    }
}
