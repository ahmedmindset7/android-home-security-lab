package lab.homesecurity

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val Bg = Color(0xFF0B1210)
private val Card = Color(0xFF141F1B)
private val Green = Color(0xFF2ECC71)
private val Muted = Color(0xFF8FA39A)
private val Red = Color(0xFFE5534B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Green, background = Bg, surface = Card)) {
                    Surface(Modifier.fillMaxSize(), color = Bg) { LabApp() }
                }
            }
        }
    }
}

private fun has(ctx: Context, p: String) =
    ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

private fun isOnline(ctx: Context): Boolean {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

private fun freeStorage(): String {
    val s = StatFs(Environment.getDataDirectory().path)
    val gb = s.availableBytes / 1_073_741_824.0
    val total = s.totalBytes / 1_073_741_824.0
    return "%.1f / %.1f GB".format(gb, total)
}

private fun notifyShare(ctx: Context, text: String) {
    if (Build.VERSION.SDK_INT >= 33 && !has(ctx, Manifest.permission.POST_NOTIFICATIONS)) return
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(NotificationChannel("share", "مشاركة البيانات", NotificationManager.IMPORTANCE_DEFAULT))
    val n = NotificationCompat.Builder(ctx, "share")
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Android Home Security Lab")
        .setContentText(text).build()
    nm.notify(1, n)
}

@SuppressLint("MissingPermission")
private suspend fun micTest(): Int = withContext(Dispatchers.IO) {
    val rate = 16000
    val size = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
    val buf = ShortArray(size)
    var peak = 0
    try {
        rec.startRecording()
        val end = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < end) {
            val n = rec.read(buf, 0, buf.size)
            for (i in 0 until n) peak = maxOf(peak, abs(buf[i].toInt()))
        }
    } finally { rec.stop(); rec.release() }
    peak * 100 / 32767
}

@Composable
fun LabApp() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    val photos = remember { mutableStateListOf<Uri>() }
    var sharing by remember { mutableStateOf(false) }
    var online by remember { mutableStateOf(isOnline(ctx)) }
    var refreshed by remember { mutableStateOf(java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date())) }
    var camBmp by remember { mutableStateOf<Bitmap?>(null) }
    var micLevel by remember { mutableStateOf<Int?>(null) }
    var micRunning by remember { mutableStateOf(false) }
    var camState by remember { mutableStateOf("لم يُختبر") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) {
            photos.addAll(uris.filter { it !in photos })
            sharing = true
            notifyShare(ctx, "تتم مشاركة ${photos.size} صورة اخترتها داخل لوحة التحكم")
        }
    }
    val camShot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) {
        camBmp = it; camState = if (it != null) "الكاميرا تعمل ✓" else "أُلغي الاختبار"
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) camShot.launch(null) else camState = "تم رفض إذن الكاميرا"
    }
    fun runMic() = scope.launch {
        micRunning = true; micLevel = null
        micLevel = micTest(); micRunning = false
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) runMic() else micLevel = -1
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.padding(20.dp)) {
            Text("Android Home Security Lab", color = Green, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("مختبر اختبار الأمان المنزلي — كل شيء بموافقتك الصريحة", color = Muted, fontSize = 13.sp)
        }
        TabRow(tab, containerColor = Bg, contentColor = Green) {
            listOf("الجهاز", "الصور", "اختبار", "لوحة التحكم").forEachIndexed { i, t ->
                Tab(tab == i, { tab = i }, text = { Text(t, fontSize = 13.sp) })
            }
        }
        Box(Modifier.weight(1f).padding(16.dp)) {
            when (tab) {
                0 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard("نوع الجهاز", "${Build.MANUFACTURER} ${Build.MODEL}")
                    InfoCard("إصدار Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    InfoCard("المساحة المتاحة", freeStorage())
                }
                1 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("يفتح منتقي الصور الآمن من النظام: لا يصل التطبيق إلا للصور التي تختارها.", color = Muted, fontSize = 13.sp)
                    Button({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        Modifier.fillMaxWidth()) { Text("اختيار صور للمشاركة") }
                    PhotoGrid(photos)
                }
                2 -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("لا يعمل أي منهما إلا عند ضغطك الزر، ولا يُحفظ أو يُرسل شيء.", color = Muted, fontSize = 13.sp)
                    InfoCard("الكاميرا", camState)
                    camBmp?.let { Image(it.asImageBitmap(), null, Modifier.height(160.dp).clip(RoundedCornerShape(12.dp))) }
                    Button({
                        if (has(ctx, Manifest.permission.CAMERA)) camShot.launch(null)
                        else camPerm.launch(Manifest.permission.CAMERA)
                    }, Modifier.fillMaxWidth()) { Text("اختبار الكاميرا") }
                    InfoCard("الميكروفون", when {
                        micRunning -> "🔴 يسجّل الآن لمدة 3 ثوانٍ…"
                        micLevel == null -> "لم يُختبر"
                        micLevel == -1 -> "تم رفض الإذن"
                        else -> "يعمل ✓ (أعلى مستوى صوت: $micLevel%)"
                    })
                    Button({
                        if (has(ctx, Manifest.permission.RECORD_AUDIO)) runMic()
                        else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }, Modifier.fillMaxWidth(), enabled = !micRunning) { Text("اختبار الميكروفون (3 ثوانٍ)") }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (online) Green else Red))
                        Spacer(Modifier.width(8.dp))
                        Text(if (online) "متصل بالشبكة" else "غير متصل", color = Color.White)
                    }
                    InfoCard("حالة المشاركة", if (sharing) "المشاركة نشطة" else "متوقفة")
                    InfoCard("الجهاز", "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}")
                    InfoCard("المساحة", freeStorage())
                    InfoCard("آخر تحديث", refreshed)
                    Text("الصور المشاركة (${photos.size})", color = Green, fontWeight = FontWeight.Bold)
                    Box(Modifier.weight(1f)) { PhotoGrid(photos) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            online = isOnline(ctx)
                            refreshed = java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date())
                        }, Modifier.weight(1f), border = BorderStroke(1.dp, Green)) { Text("تحديث") }
                        Button({
                            photos.clear(); sharing = false
                            notifyShare(ctx, "تم إيقاف المشاركة ومسح الصور المختارة")
                        }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("إيقاف المشاركة") }
                    }
                }
            }
        }
    }
}

@Composable
fun InfoCard(title: String, value: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = Muted, fontSize = 12.sp)
            Text(value, color = Color.White, fontSize = 16.sp)
        }
    }
}

@Composable
fun PhotoGrid(photos: MutableList<Uri>) {
    if (photos.isEmpty()) { Text("لا توجد صور مشاركة.", color = Muted); return }
    LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(photos.toList()) { uri ->
            Box {
                AsyncImage(uri, null, Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                Text("✕", color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(Red, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp)
                    .clickable { photos.remove(uri) })
            }
        }
    }
}
