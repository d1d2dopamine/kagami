package dev.kagami.telemetry.ui.home

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.data.export.SmartMediaTrackSummary
import dev.kagami.telemetry.data.music.ListeningStore
import dev.kagami.telemetry.data.music.SOURCE_ALL
import dev.kagami.telemetry.ui.music.TrackHistory
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import java.time.LocalDate
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayTrackSheet(
    item: SmartMediaTrackSummary,
    day: LocalDate,
    store: ListeningStore,
    onToggleFavorite: (String?, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val dayLibrary = remember(store, day, item.contentKind) {
        store.observe(day, 1, flowOf(SOURCE_ALL), flowOf(item.contentKind))
    }
    val library by dayLibrary.collectAsStateWithLifecycle(initialValue = null)
    val track = remember(item, library) {
        val artist = if (item.isVideo) MediaContentClassifier.cleanVideoSource(item.artist)
            else item.artist
        val title = if (item.isVideo) MediaContentClassifier.cleanVideoTitle(item.title, artist)
            else item.title
        library?.tracks?.firstOrNull {
            it.packageName == item.pkgName && it.contentKind == item.contentKind &&
                it.artist.equals(artist.orEmpty().trim(), ignoreCase = true) &&
                it.title.equals(title.orEmpty().trim(), ignoreCase = true)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.background,
        contentColor = colors.ink
    ) {
        if (track != null) {
            TrackHistory(track, { onToggleFavorite(track.artist, track.title) }, onDismiss)
        } else {
            Text(
                when {
                    library == null -> "Загружаем историю…"
                    library?.failed == true -> "Не удалось загрузить историю. Попробуй открыть запись ещё раз."
                    else -> "Для этой записи нет подробностей за выбранный день."
                },
                modifier = Modifier.padding(24.dp)
            )
        }
    }
}
