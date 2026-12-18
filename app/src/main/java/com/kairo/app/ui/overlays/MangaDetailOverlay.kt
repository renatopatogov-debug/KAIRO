@file:OptIn(ExperimentalLayoutApi::class)

package com.kairo.app.ui.overlays

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kairo.app.providers.mangaStatusPt
import com.kairo.app.BuildConfig
import com.kairo.app.core.AppUpdateState
import com.kairo.app.core.AppUpdateStatus
import com.kairo.app.core.ChapterDownloadProgress
import com.kairo.app.core.GoogleAccountState
import com.kairo.app.core.KairoCrashReporter
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.StorageStats
import com.kairo.app.core.TomatoAccountState
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.HifiDiagnosticResult
import com.kairo.app.model.KairoAccent
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MangaReadingMode
import com.kairo.app.providers.AnimeDetailData
import com.kairo.app.providers.CinemetaFallback
import com.kairo.app.providers.MangaDetailData
import com.kairo.app.providers.MangaProvider
import com.kairo.app.ui.components.EmptyBox
import com.kairo.app.ui.components.KairoBadge
import com.kairo.app.ui.components.KairoConfirmDialog
import com.kairo.app.ui.components.KairoProgressBar
import com.kairo.app.ui.components.KairoSectionHeader
import com.kairo.app.ui.components.formatBytes
import com.kairo.app.ui.theme.InterFamily
import com.kairo.app.ui.theme.JetBrainsMonoFamily
import com.kairo.app.ui.theme.KairoColors
import com.kairo.app.ui.theme.LocalKairoAccent
import com.kairo.app.ui.theme.LocalKairoAccentText
import com.kairo.app.ui.theme.SilkscreenFamily
import com.kairo.app.ui.views.KairoActionChip
import com.kairo.app.ui.views.KairoFilterChip
import com.kairo.app.ui.views.KairoSearchBar
import com.kairo.app.ui.views.LoadingRow

@Composable
internal fun ChapterBucketRow(
    totalCount: Int,
    bucketSize: Int,
    selectedBucket: Int,
    onSelect: (Int) -> Unit,
) {
    val numBuckets = (totalCount + bucketSize - 1) / bucketSize
    if (numBuckets <= 1) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(numBuckets) { bIdx ->
            val start = bIdx * bucketSize + 1
            val end = ((bIdx + 1) * bucketSize).coerceAtMost(totalCount)
            KairoFilterChip(
                label = "$start–$end",
                selected = selectedBucket == bIdx,
                onClick = { onSelect(bIdx) },
            )
        }
    }
}

@Composable
fun MangaDetailOverlay(
    detail: MangaDetailData,
    isLoading: Boolean,
    errorMessage: String? = null,
    isFavorite: Boolean,
    downloadedChapterIds: Set<String>,
    downloadProgress: Map<String, ChapterDownloadProgress>,
    onRetry: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    onSwitchLang: (String) -> Unit,
    onSwitchSource: (String) -> Unit,
    onOpenChapter: (MangaChapter, List<MangaChapter>) -> Unit,
    onDownloadChapter: (MangaChapter) -> Unit,
    onDownloadNext5: (List<MangaChapter>) -> Unit,
    onDeleteChapter: (String) -> Unit = {},
    onDeleteMangaOfflineChapters: (List<String>) -> Unit = {},
    onOpenRec: (MangaItem) -> Unit,
    onClose: () -> Unit,
) {
    val accent = LocalKairoAccent.current
    val accentText = LocalKairoAccentText.current
    val focus = LocalFocusManager.current
    val manga = detail.manga
    val chaptersAsc = remember(detail.chapters) { detail.chapters.reversed() }
    var sortAsc by remember(manga.id, detail.source, detail.loadedLang) { mutableStateOf(false) }
    var chapterQuery by remember(manga.id, detail.source, detail.loadedLang) { mutableStateOf("") }
    var selectedBucket by remember(manga.id, detail.source, detail.loadedLang, sortAsc) { mutableIntStateOf(0) }
    var confirmClearChapters by remember(manga.id) { mutableStateOf<List<String>?>(null) }

    val orderedChapters = remember(detail.chapters, chaptersAsc, sortAsc, chapterQuery) {
        val base = if (sortAsc) chaptersAsc else detail.chapters
        val q = chapterQuery.trim()
        if (q.isEmpty()) {
            base
        } else {
            base.filter { ch ->
                ch.number?.contains(q, ignoreCase = true) == true ||
                    ch.title?.contains(q, ignoreCase = true) == true
            }
        }
    }
    val chBucketSize = 50
    val safeChBucket = selectedBucket.coerceIn(0, ((orderedChapters.size - 1) / chBucketSize).coerceAtLeast(0))
    val visibleChapters = remember(orderedChapters, safeChBucket, chapterQuery) {
        if (chapterQuery.isNotBlank() || orderedChapters.size <= chBucketSize) {
            orderedChapters
        } else {
            orderedChapters.drop(safeChBucket * chBucketSize).take(chBucketSize)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KairoColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KairoBadge("MANGÁ · ${detail.source.uppercase()}", hot = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(KairoColors.Surface)
                        .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Favoritar",
                        tint = if (isFavorite) accent else KairoColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                KairoActionChip("FECHAR", onClick = onClose)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .width(110.dp)
                            .aspectRatio(3f / 4f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Skeleton)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp)),
                    ) {
                        if (!manga.coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = manga.coverUrl,
                                contentDescription = manga.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(manga.title, fontFamily = InterFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = KairoColors.Text)
                        val meta = listOfNotNull(detail.author, mangaStatusPt(manga.status), manga.year?.toString()).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = KairoColors.Muted)
                        }
                        if (manga.tags.isNotEmpty()) {
                            Text(manga.tags.map { CinemetaFallback.genrePt(it) }.distinct().take(4).joinToString(" · "), fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = accentText)
                        }
                    }
                }
            }

            if (!manga.description.isNullOrBlank()) {
                item {
                    Text(
                        text = manga.description,
                        fontFamily = InterFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = KairoColors.Muted,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item {
                KairoSectionHeader("Idioma & Fonte", "trocar catálogo / scan")
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MangaProvider.LANG_PRIORITY.forEach { lang ->
                        val count = detail.langTotals[lang]
                        val label = lang.uppercase() + (count?.let { " ($it)" } ?: "")
                        KairoFilterChip(
                            label = label,
                            selected = detail.source == "mangadex" && detail.loadedLang == lang,
                            onClick = { onSwitchLang(lang) },
                        )
                    }
                    val kakaLabel = "KakaManga" + (detail.kakaAvailableCount?.let { " ($it)" } ?: " (Alt)")
                    listOf(
                        "tomato" to "Tomato",
                        "mangalivre" to "MangaLivre",
                        "mangaler" to "MangaLer",
                        "kakamanga" to kakaLabel,
                    ).forEach { (srcId, srcLabel) ->
                        KairoFilterChip(
                            label = srcLabel,
                            selected = detail.source == srcId,
                            onClick = { onSwitchSource(srcId) },
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val largeFontScale = LocalDensity.current.fontScale >= 1.3f
                    val offlineChapterIdsHere = detail.chapters
                        .map { it.id }
                        .filter { downloadedChapterIds.contains(it) }
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackHeader = largeFontScale || maxWidth < 380.dp
                        if (stackHeader) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Capítulos (${orderedChapters.size})",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = KairoColors.Text,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (detail.chapters.size > 1) {
                                        KairoActionChip(if (sortAsc) "↑ CAP. 1" else "↓ RECENTES") {
                                            sortAsc = !sortAsc
                                        }
                                    }
                                    if (chaptersAsc.isNotEmpty()) {
                                        KairoActionChip("BAIXAR 5", onClick = { onDownloadNext5(chaptersAsc) })
                                    }
                                    if (offlineChapterIdsHere.isNotEmpty()) {
                                        KairoActionChip(
                                            label = "LIMPAR (${offlineChapterIdsHere.size})",
                                            onClick = { confirmClearChapters = offlineChapterIdsHere },
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Capítulos (${orderedChapters.size})",
                                    fontFamily = InterFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = KairoColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (detail.chapters.size > 1) {
                                        KairoActionChip(if (sortAsc) "↑ CAP. 1" else "↓ RECENTES") {
                                            sortAsc = !sortAsc
                                        }
                                    }
                                    if (chaptersAsc.isNotEmpty()) {
                                        KairoActionChip("BAIXAR 5", onClick = { onDownloadNext5(chaptersAsc) })
                                    }
                                    if (offlineChapterIdsHere.isNotEmpty()) {
                                        KairoActionChip(
                                            label = "LIMPAR (${offlineChapterIdsHere.size})",
                                            onClick = { confirmClearChapters = offlineChapterIdsHere },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (detail.chapters.size > 12) {
                        KairoSearchBar(
                            value = chapterQuery,
                            onValueChange = { chapterQuery = it },
                            placeholder = "Ir para capítulo (ex: 120)...",
                            onSubmit = { focus.clearFocus() },
                        )
                    }
                    if (chapterQuery.isBlank() && orderedChapters.size > chBucketSize) {
                        ChapterBucketRow(
                            totalCount = orderedChapters.size,
                            bucketSize = chBucketSize,
                            selectedBucket = safeChBucket,
                            onSelect = { selectedBucket = it },
                        )
                    }
                }
            }

            if (isLoading && detail.chapters.isEmpty()) {
                item { LoadingRow("Carregando capítulos...") }
            } else if (visibleChapters.isEmpty()) {
                item {
                    EmptyBox(
                        message = errorMessage ?: "Nenhum capítulo encontrado neste filtro/idioma. Experimente trocar o idioma ou testar MangaLivre, MangaLer ou KakaManga.",
                        actionLabel = "TENTAR NOVAMENTE",
                        onAction = onRetry,
                    )
                }
            } else {
                items(visibleChapters, key = { it.id }, contentType = { "manga_chapter_row" }) { ch ->
                    val isOff = downloadedChapterIds.contains(ch.id)
                    val prog = downloadProgress[ch.id]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(KairoColors.Surface)
                            .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                            .clickable { onOpenChapter(ch, chaptersAsc) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = (ch.number?.let { "Cap. $it" } ?: "Capítulo") +
                                    (ch.title?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = KairoColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(ch.group, ch.lang.uppercase(), if (isOff) "OFFLINE" else null)
                                    .joinToString(" · "),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = if (isOff) KairoColors.SavedGreen else KairoColors.Muted,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        if (prog != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (prog.indeterminate) "..." else "${prog.done}/${prog.total}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = accentText,
                                )
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                            }
                        } else if (isOff) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "Salvo offline",
                                    tint = KairoColors.SavedGreen,
                                    modifier = Modifier.size(18.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onDeleteChapter(ch.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover download",
                                        tint = KairoColors.Muted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onDownloadChapter(ch) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = "Baixar capítulo",
                                    tint = KairoColors.Muted,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (detail.recommendations.isNotEmpty()) {
                item {
                    KairoSectionHeader("Relacionados", "AniList → MangaDex")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detail.recommendations, key = { it.id }, contentType = { "rec_card" }) { rec ->
                            Box(
                                modifier = Modifier
                                    .width(116.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KairoColors.Surface)
                                    .border(1.dp, KairoColors.Line, RoundedCornerShape(10.dp))
                                    .clickable { onOpenRec(rec) },
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(3f / 4f)
                                            .background(KairoColors.Skeleton),
                                    ) {
                                        if (!rec.coverUrl.isNullOrBlank()) {
                                            AsyncImage(model = rec.coverUrl, contentDescription = rec.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(rec.title, fontFamily = InterFamily, fontSize = 12.sp, color = KairoColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmClearChapters?.let { ids ->
        KairoConfirmDialog(
            title = "Remover ${ids.size} capítulo(s) offline?",
            message = "Os capítulos baixados de ${manga.title} serão apagados deste aparelho.",
            confirmLabel = "Remover",
            onConfirm = { onDeleteMangaOfflineChapters(ids) },
            onDismiss = { confirmClearChapters = null },
        )
    }
}
