package com.zyxevls.equranapp

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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

// API Service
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

// ViewModel
class SurahViewModel : ViewModel() {
    var surahList by mutableStateOf<List<Surah>>(emptyList())
    var isLoading by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var selectedSurah by mutableStateOf<DetailSurah?>(null)
    var isDetailLoading by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var selectedQariKey by mutableStateOf("05") // Abdullah Al-Juhany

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
            } catch (e: Exception) {
                errorMessage = "Gagal memuat data: ${e.localizedMessage}"
            } finally {
                isLoading = false
            }
        }
    }

    fun getDetailSurah(nomor: Int) {
        viewModelScope.launch {
            isDetailLoading = true
            selectedSurah = null
            errorMessage = null
            stopAudio()
            try {
                val response = SurahApiService.getInstance().getDetailSurah(nomor)
                if (response.code == 200) {
                    selectedSurah = response.data
                } else {
                    errorMessage = "Error: ${response.message}"
                }
            } catch (e: Exception) {
                errorMessage = "Gagal memuat detail surah."
            } finally {
                isDetailLoading = false
            }
        }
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
        } catch (e: Exception) {
            e.printStackTrace()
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

    fun copyToClipboard(context: android.content.Context, text: String) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("Ayat", text)
        clipboard.setPrimaryClip(clip)
        android.widget.Toast.makeText(context, "Ayat disalin", android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onCleared() {
        super.onCleared()
        stopAudio()
    }
}

// UI Components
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

    LaunchedEffect(Unit) {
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
                            "E-Quran App",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent
                    ),
                    modifier = Modifier.background(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color(0xFF667EEA), Color(0xFF764BA2))
                        )
                    )
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(Color(0xFFF8F9FA))
            ) {
                if (viewModel.isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color(0xFF667EEA))
                    }
                } else if (viewModel.errorMessage != null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(text = viewModel.errorMessage!!, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
                            Button(onClick = { viewModel.getSurahList() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF667EEA))) {
                                Text("Coba Lagi")
                            }
                        }
                    }
                } else {
                    SuratList(viewModel.surahList) { surah ->
                        viewModel.getDetailSurah(surah.nomor)
                        currentScreen = "detail"
                    }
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
fun HeaderSection() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = RoundedCornerShape(24.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF667EEA), Color(0xFF764BA2))
                    )
                )
        ) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                modifier = Modifier
                    .size(160.dp)
                    .align(Alignment.BottomEnd)
                    .offset(x = 40.dp, y = 40.dp)
                    .rotate(-15f),
                tint = Color.White.copy(alpha = 0.15f)
            )

            Column(modifier = Modifier.padding(28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Mari Membaca Al-Qur'an",
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "Lanjutkan Membaca",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Dapatkan keberkahan setiap hari",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
fun SuratList(surahs: List<Surah>, onSurahClick: (Surah) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            HeaderSection()
        }
        item {
            Text(
                text = "Daftar Surah",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF2D3436),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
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
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(50.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize().rotate(45f),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF667EEA).copy(alpha = 0.1f)
                ) {}
                Text(
                    text = surah.nomor.toString(),
                    color = Color(0xFF667EEA),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Spacer(modifier = Modifier.width(20.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = surah.namaLatin,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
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
                color = Color(0xFF764BA2),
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

    // Scroll automatically to currently playing ayat
    LaunchedEffect(viewModel.currentlyPlayingAyat) {
        viewModel.currentlyPlayingAyat?.let { ayatNo ->
            val index = viewModel.filteredAyat.indexOfFirst { it.nomorAyat == ayatNo }
            if (index >= 0) {
                // +1 because of Header Card at index 0
                listState.animateScrollToItem(index + 1)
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
                actions = {
                    IconButton(onClick = { viewModel.getDetailSurah(surah?.nomor ?: 0) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                modifier = Modifier.background(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color(0xFF667EEA), Color(0xFF764BA2))
                    )
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(Color(0xFFF8F9FA))
        ) {
            // Search Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Color.White,
                shadowElevation = 4.dp
            ) {
                OutlinedTextField(
                    value = viewModel.searchQuery,
                    onValueChange = { viewModel.searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    placeholder = { Text("Cari nomor atau terjemahan...") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { 
                        if (viewModel.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.searchQuery = "" }) {
                                Icon(Icons.Default.Close, null)
                            }
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF667EEA),
                        unfocusedBorderColor = Color.LightGray
                    )
                )
            }

            if (viewModel.isDetailLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF667EEA))
                }
            } else if (viewModel.errorMessage != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = viewModel.errorMessage!!, color = MaterialTheme.colorScheme.error)
                        Button(onClick = { viewModel.getDetailSurah(surah?.nomor ?: 0) }) { Text("Coba Lagi") }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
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
                            onPlay = { 
                                viewModel.isAutoPlaying = false
                                viewModel.playAudio(ayat.audio[viewModel.selectedQariKey], ayat.nomorAyat)
                            },
                            onCopy = {
                                val textToCopy = "${ayat.teksArab}\n\n${ayat.teksIndonesia}\n(QS. ${surah?.namaLatin}: ${ayat.nomorAyat})"
                                viewModel.copyToClipboard(context, textToCopy)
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
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF667EEA).copy(alpha = 0.05f), Color(0xFF764BA2).copy(alpha = 0.05f))
                    )
                )
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = surah.nama,
                    style = MaterialTheme.typography.displaySmall,
                    color = Color(0xFF764BA2),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif
                )
                Spacer(modifier = Modifier.height(8.dp))
                Divider(modifier = Modifier.width(100.dp), color = Color(0xFF667EEA).copy(alpha = 0.3f))
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "${surah.namaLatin} • ${surah.ayat.size} Ayat",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xFF636E72)
                )
                
                Spacer(modifier = Modifier.height(16.dp))
                
                Button(
                    onClick = onPlayAll,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (isAutoPlaying) Color.Red else Color(0xFF667EEA)),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Icon(if (isAutoPlaying) Icons.Default.Close else Icons.Default.PlayArrow, null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isAutoPlaying) "Hentikan Murottal" else "Putar Full Surah")
                }
            }
        }
    }
}

@Composable
fun AyatItem(
    ayat: Ayat,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onCopy: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isPlaying) 4.dp else 2.dp),
        border = BorderStroke(1.dp, if (isPlaying) Color(0xFF667EEA).copy(alpha = 0.5f) else Color(0xFF667EEA).copy(alpha = 0.1f))
    ) {
        Column(modifier = Modifier
            .padding(20.dp)
            .fillMaxWidth()) {
            
            // Action Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isPlaying) Color(0xFF667EEA).copy(alpha = 0.15f) else Color(0xFF667EEA).copy(alpha = 0.05f))
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF667EEA), Color(0xFF764BA2))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = ayat.nomorAyat.toString(),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row {
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Default.Share, contentDescription = "Copy/Share", tint = Color(0xFF667EEA))
                    }
                    IconButton(onClick = onPlay) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = "Play",
                            tint = if (isPlaying) Color.Red else Color(0xFF667EEA)
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Text(
                text = ayat.teksArab,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isPlaying) Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF667EEA).copy(alpha = 0.1f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                        else Modifier
                    ),
                style = MaterialTheme.typography.headlineMedium.copy(
                    lineHeight = 54.sp,
                    fontSize = 30.sp,
                    fontFamily = FontFamily.Serif
                ),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                color = if (isPlaying) Color(0xFF764BA2) else Color(0xFF2D3436)
            )
            
            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = ayat.teksLatin,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontStyle = FontStyle.Italic,
                    color = Color(0xFF667EEA)
                ),
                lineHeight = 22.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = ayat.teksIndonesia,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF636E72),
                lineHeight = 24.sp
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
