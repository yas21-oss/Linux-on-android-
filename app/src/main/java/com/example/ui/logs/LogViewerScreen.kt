package com.example.ui.logs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.logging.LogEntry
import com.example.logging.LogLevel
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.GlitchTitle
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogViewerScreen(
  useWideLayout: Boolean,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: LogViewerViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val listState = rememberLazyListState()
  val coroutineScope = rememberCoroutineScope()
  val view = LocalView.current
  var autoScrollEnabled by rememberSaveable { mutableStateOf(true) }
  var isProgrammaticScroll by remember { mutableStateOf(false) }

  LaunchedEffect(listState) {
    snapshotFlow {
      val layoutInfo = listState.layoutInfo
      val total = layoutInfo.totalItemsCount
      val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
      val atBottom = total == 0 || lastVisibleIndex >= total - 1
      listState.isScrollInProgress to atBottom
    }.collect { (scrolling, atBottom) ->
      if (!isProgrammaticScroll && scrolling) {
        autoScrollEnabled = atBottom
      }
    }
  }

  val lastEntryId = uiState.visibleEntries.lastOrNull()?.id
  LaunchedEffect(lastEntryId, uiState.visibleEntries.size, uiState.selectedFilter, autoScrollEnabled) {
    if (autoScrollEnabled && uiState.visibleEntries.isNotEmpty()) {
      isProgrammaticScroll = true
      try {
        listState.scrollToItem(uiState.visibleEntries.lastIndex)
      } finally {
        isProgrammaticScroll = false
      }
    }
  }

  Column(modifier = modifier.fillMaxSize()) {
    TopAppBar(
      windowInsets =
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
      navigationIcon = {
        IconButton(
          onClick = {
            performLightHaptic(view)
            onNavigateBack()
          },
          modifier = Modifier.testTag("log_viewer_back_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.cd_back),
          )
        }
      },
      title = {
        Column {
          GlitchTitle(
            text = stringResource(R.string.log_viewer_title),
            style = MaterialTheme.typography.titleLarge,
          )
          Text(
            text =
              "${uiState.visibleEntries.size} lines (${uiState.selectedFilter.label}) • ${uiState.totalBufferedCount} buffered".uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("log_viewer_subtitle"),
          )
        }
      },
      actions = {
        IconButton(
          onClick = {
            performLightHaptic(view)
            viewModel.refreshLog()
          },
          modifier = Modifier.testTag("log_viewer_refresh_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = stringResource(R.string.log_viewer_refresh),
          )
        }
      },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surface,
          titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      modifier =
        Modifier.fillMaxWidth()
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .padding(horizontal = if (useWideLayout) 16.dp else 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          LogFilter.entries.forEach { filter ->
            val selected = uiState.selectedFilter == filter
            val labelRes =
              when (filter) {
                LogFilter.ALL -> R.string.log_viewer_filter_all
                LogFilter.WARN_PLUS -> R.string.log_viewer_filter_warn_plus
                LogFilter.ERROR_ONLY -> R.string.log_viewer_filter_error
              }
            FilterChip(
              selected = selected,
              onClick = {
                performLightHaptic(view)
                autoScrollEnabled = true
                viewModel.selectFilter(filter)
              },
              shape = CyberCutShape(6.dp),
              label = { Text(stringResource(labelRes)) },
              leadingIcon =
                if (selected) {
                  {
                    Icon(
                      imageVector = Icons.Outlined.Check,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                } else null,
              modifier = Modifier.testTag("log_filter_${filter.name}"),
            )
          }
        }
      }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Box(
      modifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
          )
    ) {
      CyberCard(
        modifier = Modifier.fillMaxSize().padding(if (useWideLayout) 12.dp else 8.dp),
        cutSize = 12.dp,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
      ) {
        if (uiState.visibleEntries.isEmpty()) {
          Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
              text = stringResource(R.string.log_viewer_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("log_viewer_empty_state"),
            )
          }
        } else {
          SelectionContainer {
            LazyColumn(
              state = listState,
              modifier = Modifier.fillMaxSize().testTag("log_viewer_list"),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              items(items = uiState.visibleEntries, key = { it.id }) { entry ->
                LogLineRow(entry = entry)
              }
            }
          }
        }
      }

      androidx.compose.animation.AnimatedVisibility(
        visible = !autoScrollEnabled && uiState.visibleEntries.isNotEmpty(),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
      ) {
        SmallFloatingActionButton(
          onClick = {
            performLightHaptic(view)
            autoScrollEnabled = true
            coroutineScope.launch {
              if (uiState.visibleEntries.isNotEmpty()) {
                isProgrammaticScroll = true
                try {
                  listState.animateScrollToItem(uiState.visibleEntries.lastIndex)
                } finally {
                  isProgrammaticScroll = false
                }
              }
            }
          },
          shape = CyberCutShape(8.dp),
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
          modifier = Modifier.testTag("log_viewer_jump_to_end_button"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.ArrowDownward,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.log_viewer_jump_to_end),
              style = MaterialTheme.typography.labelMedium,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun LogLineRow(entry: LogEntry) {
  val lineColor =
    when (entry.level) {
      LogLevel.ERROR -> MaterialTheme.colorScheme.error
      LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
      LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
      LogLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
      null -> MaterialTheme.colorScheme.primary
    }

  Text(
    text = entry.rawLine,
    style =
      TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        color = lineColor,
      ),
    modifier = Modifier.fillMaxWidth(),
  )
}
