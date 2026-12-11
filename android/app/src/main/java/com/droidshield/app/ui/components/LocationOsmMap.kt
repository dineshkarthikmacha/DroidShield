package com.droidshield.app.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.core.models.LocationSample
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

@Composable
fun LocationOsmMap(
    latest: LocationSample?,
    history: List<LocationSample>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mapView = remember {
        Configuration.getInstance().userAgentValue = context.packageName
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            // Grayscale-invert slate-navy tint for clean dark SOC map readability
            val darkNavyFilter = ColorMatrix(
                floatArrayOf(
                    -0.25f, -0.45f, -0.15f, 0f, 220f,
                    -0.25f, -0.45f, -0.15f, 0f, 228f,
                    -0.20f, -0.40f, -0.15f, 0f, 240f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(darkNavyFilter))
        }
    }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }

    Box(modifier = modifier.clip(RoundedCornerShape(14.dp))) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                view.overlays.clear()

                if (history.size > 1) {
                    val line = Polyline(view).apply {
                        setPoints(history.map { GeoPoint(it.latitude, it.longitude) })
                        outlinePaint.color = android.graphics.Color.parseColor("#22D3EE")
                        outlinePaint.strokeWidth = 6f
                    }
                    view.overlays.add(line)
                }

                if (latest != null) {
                    val point = GeoPoint(latest.latitude, latest.longitude)
                    val accuracyCircle = Polygon(view).apply {
                        points = Polygon.pointsAsCircle(point, latest.accuracyMeters.toDouble().coerceAtLeast(15.0))
                        fillPaint.color = android.graphics.Color.argb(40, 16, 185, 129)
                        outlinePaint.color = android.graphics.Color.parseColor("#10B981")
                        outlinePaint.strokeWidth = 2f
                    }
                    view.overlays.add(accuracyCircle)

                    val marker = Marker(view).apply {
                        position = point
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = "Last Known Fix (${latest.provider})"
                        snippet = "±${latest.accuracyMeters.toInt()}m"
                    }
                    view.overlays.add(marker)
                    view.controller.setZoom(16.0)
                    view.controller.setCenter(point)
                } else {
                    view.controller.setZoom(3.0)
                }
                view.invalidate()
            },
        )

        if (latest == null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(20.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            ) {
                Column(modifier = Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No Live Coordinates Recorded", style = MaterialTheme.typography.titleSmall, color = SocAmber)
                    Text(
                        "Tap Refresh above to request a real GPS/Fused fix.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
