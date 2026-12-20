package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Terrain
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavySurface
import com.example.ui.theme.RoseError
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.VioletAccent

/**
 * Pantalla inicial de Video3D con acceso a importar GPX y al historial local guardado.
 */
@Composable
fun EmptyRouteScreen(
    isImporting: Boolean,
    errorMessage: String?,
    hasMapboxToken: Boolean,
    savedCount: Int,
    exportedVideosCount: Int,
    onImportClick: () -> Unit,
    onOpenSampleRoute: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenVideos: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepNavy)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyanAccent.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.18f, size.height * 0.16f),
                        radius = size.width * 0.65f,
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(VioletAccent.copy(alpha = 0.18f), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.34f),
                        radius = size.width * 0.58f,
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(SolarOrange.copy(alpha = 0.12f), Color.Transparent),
                        center = Offset(size.width * 0.52f, size.height * 0.88f),
                        radius = size.width * 0.65f,
                    ),
                )
            }
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = NavyElevated.copy(alpha = 0.85f),
                shape = CircleShape,
                border = BorderStroke(1.dp, NavyBorder),
            ) {
                Text(
                    text = stringResource(R.string.phase_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            Box(
                modifier = Modifier
                    .size(128.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(listOf(CyanAccent.copy(alpha = 0.7f), VioletAccent.copy(alpha = 0.6f), SolarOrange.copy(alpha = 0.7f))),
                        shape = RoundedCornerShape(30.dp),
                    ),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_video3d_launcher_1797668443372),
                    contentDescription = stringResource(R.string.cd_app_logo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, color = IceWhite)
            Spacer(modifier = Modifier.height(10.dp))
            Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge, color = IceWhite, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.empty_subtitle), style = MaterialTheme.typography.bodyLarge, color = SlateMuted, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(22.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FeatureBadge(Icons.Rounded.AutoFixHigh, "Sobrevuelo 3D", CyanAccent, Modifier.weight(1f))
                FeatureBadge(Icons.Rounded.PhotoLibrary, "Fotos EXIF", VioletAccent, Modifier.weight(1f))
                FeatureBadge(Icons.Rounded.MovieCreation, "Exportar MP4", SolarOrange, Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(26.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.horizontalGradient(listOf(ElectricBlue, RoyalBlue)))
                    .testTag("empty_import_gpx_button")
                    .clickable(enabled = !isImporting, onClick = onImportClick),
                contentAlignment = Alignment.Center,
            ) {
                if (isImporting) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                        Text(stringResource(R.string.importing_gpx), style = MaterialTheme.typography.labelLarge, color = Color.White)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Text(stringResource(R.string.empty_cta), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = Color.White)
                    }
                }
            }

            if (savedCount > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onOpenHistory,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("empty_open_history_button"),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Abrir historial guardado ($savedCount)", color = CyanAccent)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenSampleRoute,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("empty_open_sample_route_button"),
            ) {
                Icon(Icons.Rounded.Terrain, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Ver ejemplo: Puig Campana", color = CyanAccent)
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenVideos,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("empty_open_videos_button"),
            ) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = SolarOrange, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (exportedVideosCount > 0) "Vídeos creados ($exportedVideosCount)" else "Vídeos creados",
                    color = SolarOrange,
                )
            }

            if (!hasMapboxToken) {
                Spacer(modifier = Modifier.height(18.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = NavySurface.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, SolarOrange.copy(alpha = 0.45f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.map_missing_token_title), style = MaterialTheme.typography.titleMedium, color = SolarOrange)
                        Text(stringResource(R.string.map_missing_token_body), style = MaterialTheme.typography.bodyMedium, color = SlateMuted)
                    }
                }
            }

            AnimatedVisibility(visible = errorMessage != null) {
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = RoseError.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, RoseError.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = RoseError, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.weight(1f))
                            IconButton(onClick = onDismissError, modifier = Modifier.testTag("dismiss_error_button")) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_banner), tint = IceWhite, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureBadge(icon: ImageVector, label: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = NavySurface.copy(alpha = 0.85f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = IceWhite, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}
