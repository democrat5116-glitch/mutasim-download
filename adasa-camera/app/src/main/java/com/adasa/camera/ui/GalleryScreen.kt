package com.adasa.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.adasa.camera.glass.backdropSource
import com.adasa.camera.glass.rememberBackdrop
import com.adasa.camera.processing.MediaSaver
import com.adasa.camera.processing.MotionPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    val items by produceState(emptyList<MediaSaver.Item>(), reload) {
        value = withContext(Dispatchers.IO) { runCatching { MediaSaver.listOwn(context) }.getOrDefault(emptyList()) }
    }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Uri?>(null) }
    val glass = rememberBackdrop()

    BackHandler { if (viewing != null) viewing = null else onClose() }

    editing?.let { u ->
        EditorScreen(u, onClose = { editing = null }, onSaved = { editing = null; viewing = null; reload++ })
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val v = viewing
        if (v == null) {
            LazyVerticalGrid(
                GridCells.Fixed(3),
                Modifier.fillMaxSize().backdropSource(glass),
                contentPadding = PaddingValues(top = 110.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(items, key = { it.uri.toString() }) { item ->
                    val idx = items.indexOf(item)
                    Box(Modifier.aspectRatio(1f).clickable { viewing = idx }) {
                        val thumb by produceState<Bitmap?>(null, item.uri) {
                            value = withContext(Dispatchers.IO) {
                                runCatching { context.contentResolver.loadThumbnail(item.uri, Size(360, 360), null) }.getOrNull()
                            }
                        }
                        thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                        if (item.isVideo || item.isLive) {
                            Icon(
                                if (item.isVideo) Icons.Outlined.PlayArrow else Icons.Outlined.MotionPhotosOn, null,
                                tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp),
                            )
                        }
                    }
                }
            }
            if (items.isEmpty()) {
                Text("ما كو صور بعد – صوّر أول لقطة!", color = TextSecondary, modifier = Modifier.align(Alignment.Center))
            }
            Row(
                Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(glass, Icons.Outlined.ArrowBack, "رجوع", onClick = onClose)
                Spacer(Modifier.width(12.dp))
                GlassCapsule(glass, padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                    Text("معرض عدسة · ${items.size}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Viewer(items, v, glass, onDeleted = { reload++; viewing = null }, onBack = { viewing = null }, onEdit = { editing = it })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Viewer(
    items: List<MediaSaver.Item>,
    start: Int,
    glass: com.adasa.camera.glass.Backdrop,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
    onEdit: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(start) { items.size }
    var chrome by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxSize().backdropSource(glass)) { page ->
            val item = items[page]
            MediaPage(item, pager.currentPage == page) { chrome = !chrome }
        }
        if (chrome) {
            val item = items.getOrNull(pager.currentPage)
            Row(Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(glass, Icons.Outlined.ArrowBack, "رجوع", onClick = onBack)
                Spacer(Modifier.weight(1f))
                if (item?.isLive == true) {
                    GlassTextButton(glass, "LIVE · اضغط مطوّلاً للتشغيل", active = true) {}
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                GlassIconButton(glass, Icons.Outlined.Share, "مشاركة", size = 52.dp) {
                    item ?: return@GlassIconButton
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = if (item.isVideo) "video/mp4" else "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, item.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "مشاركة"))
                }
                if (item?.isVideo == false) {
                    GlassIconButton(glass, Icons.Outlined.Edit, "تعديل", size = 52.dp, active = true) { onEdit(item.uri) }
                }
                GlassIconButton(glass, Icons.Outlined.Delete, "حذف", size = 52.dp, tint = Color(0xFFFF453A)) {
                    item ?: return@GlassIconButton
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }.getOrDefault(false)
                        }
                        if (ok) onDeleted()
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPage(item: MediaSaver.Item, current: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    var playLive by remember { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, item.uri) {
        if (!item.isVideo) value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, item.uri)) { d, info, _ ->
                    val max = 2560
                    val s = info.size
                    if (s.width > max || s.height > max) {
                        val f = max.toFloat() / maxOf(s.width, s.height)
                        d.setTargetSize((s.width * f).toInt(), (s.height * f).toInt())
                    }
                }
            }.getOrNull()
        }
    }
    val liveFile by produceState<File?>(null, item.uri, item.isLive) {
        if (item.isLive) value = withContext(Dispatchers.IO) { runCatching { MotionPhoto.extractVideo(context, item.uri) }.getOrNull() }
    }
    LaunchedEffect(current) { if (!current) playLive = false }

    Box(
        Modifier.fillMaxSize().pointerInput(item.uri) {
            detectTapGestures(
                onTap = { onTap() },
                onLongPress = { if (item.isLive) playLive = true },
                onPress = { tryAwaitRelease(); playLive = false },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        if (item.isVideo) {
            if (current) VideoPlayer(item.uri, loop = false)
        } else {
            bitmap?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            val lf = liveFile
            if (playLive && lf != null) VideoPlayer(Uri.fromFile(lf), loop = true)
        }
    }
}

@Composable
private fun VideoPlayer(uri: Uri, loop: Boolean) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoURI(uri)
                setOnPreparedListener { mp -> mp.isLooping = loop; start() }
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = { it.stopPlayback() },
    )
}

