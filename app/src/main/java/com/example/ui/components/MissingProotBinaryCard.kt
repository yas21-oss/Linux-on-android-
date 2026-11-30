package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.runtime.ProotBinaryStatus
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun MissingProotBinaryCard(
  status: ProotBinaryStatus.Missing,
  onRecheck: () -> Unit,
  onOpenAbout: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  CyberCard(
    modifier = modifier.fillMaxWidth().testTag("missing_proot_binary_card"),
    cutSize = 14.dp,
    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f),
    borderColor = MaterialTheme.colorScheme.error,
    accentColor = MaterialTheme.colorScheme.error,
    highlighted = true,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.ErrorOutline,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          CyberSectionLabel(
            text = stringResource(R.string.proot_missing_badge),
            color = MaterialTheme.colorScheme.error,
          )
          Text(
            text = stringResource(R.string.proot_missing_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      Text(
        text = stringResource(R.string.proot_missing_body, status.primaryAbi),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Surface(
        shape = CyberCutShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "ABI: ${status.supportedAbis.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = "nativeLibraryDir: ${status.nativeLibDir}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "Missing: ${status.missingFiles.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.error,
          )
          status.expectedJniLibsPaths.forEach { path ->
            Text(
              text = "• $path",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CyberButton(
          onClick = onRecheck,
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("missing_proot_recheck_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.proot_missing_recheck))
        }

        if (onOpenAbout != null) {
          CyberButton(
            onClick = onOpenAbout,
            style = CyberButtonStyle.TONAL,
            modifier = Modifier.weight(1f).testTag("missing_proot_about_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.about_title))
          }
        }
      }
    }
  }
}
