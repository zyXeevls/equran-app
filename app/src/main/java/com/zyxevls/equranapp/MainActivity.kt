package com.zyxevls.equranapp

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import com.zyxevls.equranapp.ui.theme.EquranAppTheme

// --- Models ---
data class SurahResponse(val code: Int, val message: String, val data: List<Surah>)

data class Surah(
    val nomor: Int,
    val nama: String,
    val namaLatin: String,
    val arti: String,
    val jumlahAyat: Int
)

data class DetailSurahResponse(val code: Int, val message: String, val data: DetailSurah)

data class DetailSurah(
    val nomor: Int,
    val namaLatin: String,
    val nama: String,
    val arti: String,
    val audioFull: Map<String, String>,
    val ayat: List<Ayat>
)

data class Ayat(
    val nomorAyat: Int,
    val teksArab: String,
    val teksLatin: String,
    val teksIndonesia: String,
    val audio: Map<String, String>
)

// --- API Service ---
interface SurahApiService {
    @GET("surat")
    suspend fun getSurahs(): SurahResponse

    @GET("surat/{nomor}")
    suspend fun getDetailSurah(@Path("nomor") nomor: Int): DetailSurahResponse

    companion object {
        private var apiService: SurahApiService? = null
        fun getInstance(): SurahApiService {
            if (apiService == null) {
                apiService = Retrofit.Builder()
                    .baseUrl("https://equran.id/api/v2/")
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(SurahApiService::class.java)
            }
            return apiService!!
        }
    }
}

// --- ViewModel ---
class SurahViewModel : ViewModel() {
    var surahList by mutableStateOf<List<Surah>>(emptyList())
    var isLoading by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var selectedSurah by mutableStateOf<DetailSurah?>(null)
    var isDetailLoading by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var surahSearchQuery by mutableStateOf("")
    var selectedQariKey by mutableStateOf("05")

    // Last Read State
    var lastReadSurahNomor by mutableIntStateOf(0)
    var lastReadSurahName by mutableStateOf("")
    var lastReadAyatNomor by mutableIntStateOf(0)
    
    // UI state for scrolling to last read
    var scrollToAyatTrigger by mutableStateOf<Int?>(null)

    val filteredSurahList: List<Surah>
        get() = surahList.filter {
            it.namaLatin.contains(surahSearchQuery, ignoreCase = true) ||
            it.arti.contains(surahSearchQuery, ignoreCase = true)
        }

    val filteredAyat: List<Ayat>
        get() = selectedSurah?.ayat?.filter {
            it.nomorAyat.toString().contains(searchQuery) || 
            it.teksIndonesia.contains(searchQuery, ignoreCase = true)
        } ?: emptyList()

    private var mediaPlayer: MediaPlayer? = null
    var currentlyPlayingAyat by mutableStateOf<Int?>(null)
    var isAutoPlaying by mutableStateOf(false)

    fun getSurahList() {
        viewModelScope.launch {
            isLoading = true
            errorMessage = null
            try {
                val response = SurahApiService.getInstance().getSurahs()
                if (response.code == 200) {
                    surahList = response.data
                } else {
                    errorMessage = "Error: ${response.message}"
                }
            } catch (_: Exception) {
                errorMessage = "Gagal memuat data. Periksa koneksi internet Anda."
            } finally {
                isLoading = false
            }
        }
    }

    fun getDetailSurah(nomor: Int, targetAyat: Int = 0) {
        viewModelScope.launch {
            isDetailLoading = true
            selectedSurah = null
            errorMessage = null
            stopAudio()
            try {
                val response = SurahApiService.getInstance().getDetailSurah(nomor)
                if (response.code == 200) {
                    selectedSurah = response.data
                    if (targetAyat > 0) {
                        scrollToAyatTrigger = targetAyat
                    }
                } else {
                    errorMessage = "Error: ${response.message}"
                }
            } catch (_: Exception) {
                errorMessage = "Gagal memuat detail surah."
            } finally {
                isDetailLoading = false
            }
        }
    }

    fun saveLastRead(nomor: Int, nama: String, ayat: Int, context: Context) {
        lastReadSurahNomor = nomor
        lastReadSurahName = nama
        lastReadAyatNomor = ayat
        persistLastRead(context)
        Toast.makeText(context, "Tanda baca disimpan: $nama ayat $ayat", Toast.LENGTH_SHORT).show()
    }

    fun playAudio(url: String?, ayatNomor: Int, onComplete: (() -> Unit)? = null) {
        if (url == null) {
            onComplete?.invoke()
            return
        }
        
        if (currentlyPlayingAyat == ayatNomor && !isAutoPlaying) {
            stopAudio()
            return
        }

        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(url)
                prepareAsync()
                setOnPreparedListener { 
                    start()
                    currentlyPlayingAyat = ayatNomor
                }
                setOnCompletionListener { 
                    currentlyPlayingAyat = null
                    if (onComplete != null) {
                        onComplete.invoke()
                    } else {
                        stopAudio()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    stopAudio()
                    false
                }
            }
        } catch (_: Exception) {
            stopAudio()
        }
    }

    fun playFullSurah() {
        if (isAutoPlaying) {
            stopAudio()
            return
        }
        val ayatList = selectedSurah?.ayat ?: return
        if (ayatList.isEmpty()) return
        
        isAutoPlaying = true
        playAyatSequentially(0, ayatList)
    }

    private fun playAyatSequentially(index: Int, ayatList: List<Ayat>) {
        if (!isAutoPlaying || index >= ayatList.size) {
            stopAudio()
            return
        }

        val ayat = ayatList[index]
        playAudio(ayat.audio[selectedQariKey], ayat.nomorAyat) {
            playAyatSequentially(index + 1, ayatList)
        }
    }

    fun stopAudio() {
        isAutoPlaying = false
        currentlyPlayingAyat = null
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    fun copyToClipboard(context: Context, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("Ayat", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, "Ayat disalin", Toast.LENGTH_SHORT).show()
    }

    fun persistLastRead(context: Context) {
        val prefs = context.getSharedPreferences("quran_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putInt("last_surah_no", lastReadSurahNomor)
            putString("last_surah_name", lastReadSurahName)
            putInt("last_ayat_no", lastReadAyatNomor)
            apply()
        }
    }

    fun loadLastRead(context: Context) {
        val prefs = context.getSharedPreferences("quran_prefs", Context.MODE_PRIVATE)
        lastReadSurahNomor = prefs.getInt("last_surah_no", 0)
        lastReadSurahName = prefs.getString("last_surah_name", "") ?: ""
        lastReadAyatNomor = prefs.getInt("last_ayat_no", 0)
    }

    override fun onCleared() {
        super.onCleared()
        stopAudio()
    }
}

// --- UI Components ---
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EquranAppTheme {
                MainScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: SurahViewModel = viewModel()) {
    var currentScreen by remember { mutableStateOf("home") }
    val context = LocalContext.current
    val smoothGreenGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF004D40), Color(0xFF00695C), Color(0xFF2E7D32))
    )

    LaunchedEffect(Unit) {
        viewModel.loadLastRead(context)
        if (viewModel.surahList.isEmpty()) {
            viewModel.getSurahList()
        }
    }

    if (currentScreen == "home") {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            "E-Quran Digital",
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent
                    ),
                    modifier = Modifier.background(smoothGreenGradient)
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(Color(0xFFF1F8E9))
            ) {
                // Search Bar Home
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(4.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    OutlinedTextField(
                        value = viewModel.surahSearchQuery,
                        onValueChange = { viewModel.surahSearchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        placeholder = { Text("Cari surah...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF2E7D32)) },
                        trailingIcon = {
                            if (viewModel.surahSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.surahSearchQuery = "" }) {
                                    Icon(Icons.Default.Close, null, tint = Color(0xFF2E7D32))
                                }
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        singleLine = true
                    )
                }

                if (viewModel.isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color(0xFF2E7D32))
                    }
                } else if (viewModel.errorMessage != null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(text = viewModel.errorMessage!!, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
                            Button(onClick = { viewModel.getSurahList() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))) {
                                Text("Coba Lagi")
                            }
                        }
                    }
                } else {
                    SuratList(
                        surahs = viewModel.filteredSurahList,
                        lastReadSurah = viewModel.lastReadSurahName,
                        lastReadAyat = viewModel.lastReadAyatNomor,
                        onHeaderClick = {
                            if (viewModel.lastReadSurahNomor > 0) {
                                viewModel.getDetailSurah(viewModel.lastReadSurahNomor, viewModel.lastReadAyatNomor)
                                currentScreen = "detail"
                            }
                        },
                        onSurahClick = { surah ->
                            viewModel.getDetailSurah(surah.nomor)
                            currentScreen = "detail"
                        }
                    )
                }
            }
        }
    } else {
        DetailSurahScreen(viewModel) { 
            viewModel.stopAudio()
            currentScreen = "home" 
        }
    }
}

@Composable
fun HeaderSection(lastReadSurah: String, lastReadAyat: Int, onClick: () -> Unit) {
    val gradient = Brush.linearGradient(
        colors = listOf(Color(0xFF00796B), Color(0xFF388E3C), Color(0xFF689F38))
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(28.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
        ) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                modifier = Modifier
                    .size(180.dp)
                    .align(Alignment.BottomEnd)
                    .offset(x = 50.dp, y = 50.dp)
                    .rotate(-15f),
                tint = Color.White.copy(alpha = 0.12f)
            )

            Column(modifier = Modifier.padding(32.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Al-Qur'anul Karim",
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelLarge,
                        letterSpacing = 1.sp
                    )
                }
                Spacer(modifier = Modifier.height(28.dp))
                Text(
                    text = lastReadSurah.ifEmpty { "Lanjutkan Membaca" },
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (lastReadAyat > 0) "Terakhir: Ayat ke-$lastReadAyat" else "Bacalah dengan asma Tuhanmu",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
fun SuratList(
    surahs: List<Surah>, 
    lastReadSurah: String, 
    lastReadAyat: Int, 
    onHeaderClick: () -> Unit, 
    onSurahClick: (Surah) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item { HeaderSection(lastReadSurah, lastReadAyat, onHeaderClick) }
        item {
            Text(
                text = "Daftar Surah",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFF1B5E20),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
            )
        }
        items(surahs) { surah ->
            SuratItem(surah) { onSurahClick(surah) }
        }
    }
}

@Composable
fun SuratItem(surah: Surah, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(54.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize().rotate(45f),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF43A047).copy(alpha = 0.12f)
                ) {}
                Text(
                    text = surah.nomor.toString(),
                    color = Color(0xFF2E7D32),
                    fontWeight = FontWeight.Black,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Spacer(modifier = Modifier.width(20.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = surah.namaLatin,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF2D3436)
                )
                Text(
                    text = "${surah.arti} • ${surah.jumlahAyat} Ayat",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF636E72)
                )
            }

            Text(
                text = surah.nama,
                style = MaterialTheme.typography.headlineSmall,
                color = Color(0xFF2E7D32),
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailSurahScreen(viewModel: SurahViewModel, onBack: () -> Unit) {
    val surah = viewModel.selectedSurah
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val smoothGreenGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF004D40), Color(0xFF00695C), Color(0xFF2E7D32))
    )

    // Scroll automatically to target ayat or currently playing ayat
    LaunchedEffect(viewModel.scrollToAyatTrigger, viewModel.currentlyPlayingAyat, viewModel.selectedSurah) {
        val targetAyat = viewModel.scrollToAyatTrigger ?: viewModel.currentlyPlayingAyat ?: 0
        if (targetAyat > 0) {
            val index = viewModel.filteredAyat.indexOfFirst { it.nomorAyat == targetAyat }
            if (index >= 0) {
                delay(300)
                listState.animateScrollToItem(index + 1)
                if (viewModel.scrollToAyatTrigger != null) viewModel.scrollToAyatTrigger = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(surah?.namaLatin ?: "Memuat...", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(surah?.arti ?: "", style = MaterialTheme.typography.labelSmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                modifier = Modifier.background(smoothGreenGradient)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(Color(0xFFF1F8E9))
        ) {
            // Search Bar Ayat
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(20.dp),
                elevation = CardDefaults.cardElevation(2.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                OutlinedTextField(
                    value = viewModel.searchQuery,
                    onValueChange = { viewModel.searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    placeholder = { Text("Cari ayat atau terjemahan...") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Color(0xFF2E7D32)) },
                    trailingIcon = { 
                        if (viewModel.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.searchQuery = "" }) {
                                Icon(Icons.Default.Close, null, tint = Color(0xFF2E7D32))
                            }
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
                    )
                )
            }

            if (viewModel.isDetailLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF2E7D32))
                }
            } else if (viewModel.errorMessage != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = viewModel.errorMessage!!, color = MaterialTheme.colorScheme.error)
                        Button(onClick = { viewModel.getDetailSurah(surah?.nomor ?: 0) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))) { Text("Coba Lagi") }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    item {
                        DetailHeaderCard(surah, viewModel.isAutoPlaying) {
                            viewModel.playFullSurah()
                        }
                    }
                    
                    items(viewModel.filteredAyat) { ayat ->
                        AyatItem(
                            ayat = ayat,
                            isPlaying = viewModel.currentlyPlayingAyat == ayat.nomorAyat,
                            isLastRead = viewModel.lastReadSurahNomor == surah?.nomor && viewModel.lastReadAyatNomor == ayat.nomorAyat,
                            onPlay = { 
                                viewModel.isAutoPlaying = false
                                viewModel.playAudio(ayat.audio[viewModel.selectedQariKey], ayat.nomorAyat)
                            },
                            onCopy = {
                                val textToCopy = "${ayat.teksArab}\n\n${ayat.teksIndonesia}\n(QS. ${surah?.namaLatin}: ${ayat.nomorAyat})"
                                viewModel.copyToClipboard(context, textToCopy)
                            },
                            onBookmark = {
                                viewModel.saveLastRead(surah?.nomor ?: 0, surah?.namaLatin ?: "", ayat.nomorAyat, context)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DetailHeaderCard(surah: DetailSurah?, isAutoPlaying: Boolean, onPlayAll: () -> Unit) {
    if (surah == null) return
    val gradient = Brush.linearGradient(
        colors = listOf(Color(0xFF00695C).copy(alpha = 0.08f), Color(0xFF43A047).copy(alpha = 0.08f))
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = surah.nama,
                    style = MaterialTheme.typography.displaySmall,
                    color = Color(0xFF1B5E20),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif
                )
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(modifier = Modifier.width(120.dp), thickness = 2.dp, color = Color(0xFF43A047).copy(alpha = 0.3f))
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "${surah.namaLatin} • ${surah.ayat.size} Ayat",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xFF636E72),
                    fontWeight = FontWeight.Medium
                )
                
                Spacer(modifier = Modifier.height(24.dp))
                
                Button(
                    onClick = onPlayAll,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (isAutoPlaying) Color(0xFFD32F2F) else Color(0xFF2E7D32)),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                    elevation = ButtonDefaults.buttonElevation(4.dp)
                ) {
                    Icon(if (isAutoPlaying) Icons.Default.Close else Icons.Default.PlayArrow, null)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isAutoPlaying) "Hentikan Murottal" else "Putar Full Surah",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun AyatItem(
    ayat: Ayat,
    isPlaying: Boolean,
    isLastRead: Boolean,
    onPlay: () -> Unit,
    onCopy: () -> Unit,
    onBookmark: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isPlaying || isLastRead) 6.dp else 1.dp),
        border = BorderStroke(1.dp, if (isPlaying) Color(0xFF43A047).copy(alpha = 0.6f) else if (isLastRead) Color(0xFF43A047).copy(alpha = 0.3f) else Color(0xFF43A047).copy(alpha = 0.08f))
    ) {
        Column(modifier = Modifier
            .padding(24.dp)
            .fillMaxWidth()) {
            
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isPlaying) Color(0xFF43A047).copy(alpha = 0.18f) else if (isLastRead) Color(0xFF43A047).copy(alpha = 0.08f) else Color(0xFF43A047).copy(alpha = 0.06f))
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF00796B), Color(0xFF388E3C))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = ayat.nomorAyat.toString(),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Row {
                    if (isLastRead && !isPlaying) {
                        Text(
                            "Tanda Baca", 
                            style = MaterialTheme.typography.labelSmall, 
                            color = Color(0xFF2E7D32),
                            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)
                        )
                    }
                    IconButton(onClick = onBookmark) {
                        Icon(
                            imageVector = if (isLastRead) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Bookmark",
                            tint = Color(0xFF2E7D32),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Default.Share, contentDescription = "Copy", tint = Color(0xFF2E7D32), modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = onPlay) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = "Play",
                            tint = if (isPlaying) Color(0xFFD32F2F) else Color(0xFF2E7D32),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(28.dp))
            
            Text(
                text = ayat.teksArab,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isPlaying) Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF43A047).copy(alpha = 0.12f))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                        else Modifier
                    ),
                style = MaterialTheme.typography.headlineMedium.copy(
                    lineHeight = 58.sp,
                    fontSize = 32.sp,
                    fontFamily = FontFamily.Serif
                ),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                color = if (isPlaying) Color(0xFF1B5E20) else Color(0xFF2D3436)
            )
            
            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = ayat.teksLatin,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontStyle = FontStyle.Italic,
                    color = Color(0xFF2E7D32),
                    lineHeight = 24.sp
                )
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = ayat.teksIndonesia,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF546E7A),
                lineHeight = 26.sp
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun HomeScreenPreview() {
    EquranAppTheme {
        MainScreen()
    }
}
