package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.example.R

@Composable
fun YasLogo(
  size: Dp,
  modifier: Modifier = Modifier,
) {
  Image(
    painter = painterResource(id = R.drawable.ic_yas_logo),
    contentDescription = stringResource(R.string.cd_yas_logo),
    contentScale = ContentScale.Fit,
    modifier = modifier.size(size),
  )
}
