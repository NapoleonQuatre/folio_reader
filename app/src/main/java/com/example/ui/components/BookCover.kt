package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.BookFormat
import com.example.ui.theme.CoverPalettes
import com.example.ui.theme.LiterataFontFamily
import java.io.File
import kotlin.math.absoluteValue

@Composable
fun FolioLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_folio_mark),
        contentDescription = stringResource(R.string.cd_logo),
        colorFilter = ColorFilter.tint(tint),
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size),
    )
}

@Composable
fun BookCover(
    title: String,
    author: String,
    format: BookFormat,
    coverImagePath: String?,
    modifier: Modifier = Modifier,
) {
    val hasValidCover = !coverImagePath.isNullOrBlank() && File(coverImagePath).exists()

    Surface(
        modifier = modifier.aspectRatio(0.68f),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (hasValidCover) {
                AsyncImage(
                    model = File(coverImagePath),
                    contentDescription = "Couverture de $title",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                GeneratedEditorialCover(
                    title = title,
                    author = author,
                    format = format,
                )
            }

            // Subtle physical book spine shadow for tactile depth
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(10.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.24f),
                                Color.White.copy(alpha = 0.08f),
                                Color.Transparent,
                            )
                        )
                    )
            )

            // Format badge in bottom-end corner
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Text(
                    text = format.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    ),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun GeneratedEditorialCover(
    title: String,
    author: String,
    format: BookFormat,
) {
    val paletteIndex = (title.hashCode() + author.hashCode()).absoluteValue % CoverPalettes.size
    val (bgBase, accent) = CoverPalettes[paletteIndex]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        bgBase,
                        bgBase.copy(alpha = 0.88f),
                        Color(
                            red = (bgBase.red * 0.72f).coerceIn(0f, 1f),
                            green = (bgBase.green * 0.72f).coerceIn(0f, 1f),
                            blue = (bgBase.blue * 0.72f).coerceIn(0f, 1f),
                            alpha = 1f,
                        ),
                    ),
                    start = Offset.Zero,
                    end = Offset(600f, 900f),
                )
            )
    ) {
        // Subtle geometric ornament
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.52f
            drawCircle(
                color = accent.copy(alpha = 0.14f),
                radius = radius,
                center = Offset(size.width * 0.85f, size.height * 0.22f),
            )
            drawCircle(
                color = accent.copy(alpha = 0.09f),
                radius = radius * 0.65f,
                center = Offset(size.width * 0.18f, size.height * 0.88f),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 18.dp, end = 14.dp, top = 22.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = LiterataFontFamily,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    fontSize = if (title.length > 34) 15.sp else 18.sp,
                ),
                color = Color(0xFFFDF8F2),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = FontWeight.Medium,
                    ),
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = format.label,
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                    color = Color.White.copy(alpha = 0.45f),
                )
            }
        }
    }
}
