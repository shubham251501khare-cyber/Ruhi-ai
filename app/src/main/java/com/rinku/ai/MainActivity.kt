
package com.rinku.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.os.Bundle
import android.provider.MediaStore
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Locale

fun enqueueRinkuAction(context: Context, action: String, extra: String = "") {
    val data = Data.Builder()
        .putString("action", action)
        .putString("extra", extra)
        .build()
    val request = OneTimeWorkRequestBuilder<RinkuWorker>()
        .setInputData(data)
        .build()
    WorkManager.getInstance(context).enqueue(request)
}

private val Red = Color(0xFFFF1738)
private val Dark = Color(0xFF08080D)
private val Panel = Color(0xFF17131C)
private val White = Color.White
private val Grey = Color(0xFFAAA5B0)

class MainActivity : ComponentActivity() {
    private var onSpeechResult: ((String?) -> Unit)? = null
    private var onPermissionDenied: (() -> Unit)? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startSpeechRecognition()
            else onPermissionDenied?.invoke()
        }

    private val speechRecognition =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val text = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            onSpeechResult?.invoke(text)
        }

    fun requestSpeechRecognition(
        onResult: (String?) -> Unit,
        onDenied: () -> Unit
    ) {
        onSpeechResult = onResult
        onPermissionDenied = onDenied

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startSpeechRecognition()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startSpeechRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Rinku ko bolo")
        }

        if (intent.resolveActivity(packageManager) == null) {
            onSpeechResult?.invoke(null)
        } else {
            speechRecognition.launch(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        window.statusBarColor = android.graphics.Color.rgb(12, 8, 14)
        window.navigationBarColor = android.graphics.Color.rgb(12, 8, 14)
        setContent {
            MaterialTheme {
                RinkuApp()
            }
        }
    }
}

@Composable
fun RinkuApp() {
    val context = LocalContext.current
    val activity = context as? MainActivity
    var tab by remember { mutableStateOf("Home") }
    var settings by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Hello! Main Rinku hoon ❤️") }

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
                            listening = true
                            status = "Sun raha hoon..."
                            activity?.requestSpeechRecognition(
                                onResult = { spoken ->
                                    listening = false
                                    if (spoken.isNullOrBlank()) {
                                        status = "Voice command nahi mili"
                                    } else {
                                        status = handleVoiceCommand(context, spoken)
                                    }
                                },
                                onDenied = {
                                    listening = false
                                    status = "Microphone permission zaroori hai"
                                }
                            )
                        }
                    )

                    "Apps" -> AppsScreen { app ->
                        status = launchApp(context, app)
                    }

                    "Chat" -> ChatScreen(
                        onMessage = { message ->
                            val reply = handleVoiceCommand(context, message)
                            "Rinku: $reply"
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
                        onClick = { settings = false },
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
            if (listening) "TAP TO STOP" else "TAP TO SPEAK",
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

fun launchApp(context: Context, appName: String): String {
    val (packageName, intent) = when (appName) {
        "YouTube" -> "com.google.android.youtube" to
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
        "Google" -> "com.google.android.googlequicksearchbox" to
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
        "WhatsApp" -> "com.whatsapp" to
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        "Camera" -> null to Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        "Phone" -> null to Intent(Intent.ACTION_DIAL)
        "Messages" -> "com.google.android.apps.messaging" to
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        "Browser" -> null to Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
        else -> null to Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    }

    if (packageName != null) {
        intent.setPackage(packageName)
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    return try {
        context.startActivity(intent)
        "$appName opened"
    } catch (_: Exception) {
        val launcher = context.packageManager.getLaunchIntentForPackage(packageName.orEmpty())
        if (launcher != null) {
            launcher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launcher)
            "$appName opened"
        } else {
            "$appName app installed nahi mila"
        }
    }
}

fun handleVoiceCommand(context: Context, spoken: String): String {
    val command = spoken.lowercase(Locale.getDefault())

    if (command.contains("whatsapp")) {
        val message = when {
            command.contains("hello") -> "Hello"
            command.contains("good morning") -> "Good morning"
            command.contains("good night") -> "Good night"
            else -> spoken.trim()
        }
        enqueueRinkuAction(context, "open_whatsapp", message)
        return "Background WhatsApp action queued"
    }

    val appName = when {
        command.contains("youtube") -> "YouTube"
        command.contains("google") -> "Google"
        command.contains("camera") -> "Camera"
        command.contains("phone") || command.contains("dial") -> "Phone"
        command.contains("message") || command.contains("sms") -> "Messages"
        command.contains("browser") || command.contains("open internet") -> "Browser"
        else -> null
    }

    if (appName != null) {
        enqueueRinkuAction(context, "open_app", appName)
        return "Background action queued: $appName"
    }

    if (command.contains("hello") || command.contains("namaste")) {
        return "Namaste! Main Rinku hoon. Aap kya karwana chahte hain?"
    }

    return "Samajh gaya: \"$spoken\""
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
            "W" to "WhatsApp",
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
fun ChatScreen(onMessage: (String) -> String) {
    var input by remember { mutableStateOf("") }
    var messages by remember {
        mutableStateOf(listOf("Rinku: Hello! Main Rinku AI hoon."))
    }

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
                        val sent = input
                        val response = onMessage(sent)
                        messages = messages + "You: $sent" + response
                        input = ""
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
