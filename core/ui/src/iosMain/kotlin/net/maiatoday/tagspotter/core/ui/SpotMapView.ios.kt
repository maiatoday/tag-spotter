@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package net.maiatoday.tagspotter.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGAffineTransformMakeScale
import platform.CoreLocation.CLLocationCoordinate2DMake
import platform.Foundation.NSSelectorFromString
import platform.MapKit.MKAnnotationProtocol
import platform.MapKit.MKAnnotationView
import platform.MapKit.MKAnnotationViewZPriorityDefaultSelected
import platform.MapKit.MKAnnotationViewZPriorityDefaultUnselected
import platform.MapKit.MKCircle
import platform.MapKit.MKCircleRenderer
import platform.MapKit.MKCoordinateRegionMakeWithDistance
import platform.MapKit.MKMapView
import platform.MapKit.MKMapViewDelegateProtocol
import platform.MapKit.MKOverlayProtocol
import platform.MapKit.MKOverlayRenderer
import platform.MapKit.MKPinAnnotationView
import platform.MapKit.MKPointAnnotation
import platform.MapKit.addOverlay
import platform.MapKit.overlays
import platform.MapKit.removeOverlays
import platform.UIKit.UIColor
import platform.UIKit.UIGestureRecognizer
import platform.UIKit.UIGestureRecognizerDelegateProtocol
import platform.UIKit.UITapGestureRecognizer
import platform.UIKit.UITouch
import platform.darwin.NSObject

@Composable
actual fun SpotMapView(
    latitude: Double,
    longitude: Double,
    zoomLevel: Double,
    markers: List<MapMarker>,
    useDarkMap: Boolean,
    modifier: Modifier,
    cameraRequestId: Long,
    radiusCircleCenterLatitude: Double?,
    radiusCircleCenterLongitude: Double?,
    radiusCircleMeters: Double,
    onMapClick: ((Double, Double) -> Unit)?,
    onMapReady: (() -> Unit)?
) {
    val coordinate = CLLocationCoordinate2DMake(latitude, longitude)
    
    // Create and remember the MKMapView
    val mapView = remember {
        MKMapView().apply {
            showsUserLocation = true
        }
    }
    var lastCameraTarget by remember {
        mutableStateOf(Triple(latitude, longitude, zoomLevel))
    }
    var lastCameraRequestId by remember {
        mutableStateOf(cameraRequestId)
    }

    // Set map delegate to handle overlays and custom pin colors/interactions
    val delegate = remember(markers) {
        SpotMapViewDelegate(markers)
    }

    val tapHandler = remember(mapView) {
        SpotMapTapHandler(mapView, onMapClick)
    }
    tapHandler.onMapClick = onMapClick

    UIKitView(
        factory = {
            mapView.delegate = delegate

            val tapRecognizer = UITapGestureRecognizer(
                target = tapHandler,
                action = NSSelectorFromString("handleMapTap:")
            ).apply {
                cancelsTouchesInView = false
                this.delegate = tapHandler
            }
            mapView.addGestureRecognizer(tapRecognizer)
            
            // Set initial center region
            val meters = 100000.0 / (zoomLevel * zoomLevel)
            val region = MKCoordinateRegionMakeWithDistance(coordinate, meters, meters)
            mapView.setRegion(region, animated = false)
            
            onMapReady?.invoke()
            mapView
        },
        update = { view ->
            val newCameraTarget = Triple(latitude, longitude, zoomLevel)
            if (newCameraTarget != lastCameraTarget || cameraRequestId != lastCameraRequestId) {
                lastCameraTarget = newCameraTarget
                lastCameraRequestId = cameraRequestId
                val meters = 100000.0 / (zoomLevel * zoomLevel)
                val region = MKCoordinateRegionMakeWithDistance(coordinate, meters, meters)
                view.setRegion(region, animated = true)
            }

            // Keep delegate up-to-date when markers change
            view.delegate = delegate

            // Clear existing annotations and overlays
            view.removeAnnotations(view.annotations)
            view.removeOverlays(view.overlays)
            
            // Add overlays
            if (radiusCircleCenterLatitude != null && radiusCircleCenterLongitude != null && radiusCircleMeters > 0.0) {
                val circleCenter = CLLocationCoordinate2DMake(radiusCircleCenterLatitude, radiusCircleCenterLongitude)
                val circle = MKCircle.circleWithCenterCoordinate(circleCenter, radiusCircleMeters)
                view.addOverlay(circle)
            }
            
            // Add annotations (selected markers last so they appear on top)
            markers.sortedBy { it.isSelected }.forEach { mapMarker ->
                val annotation = SpotPointAnnotation(mapMarker).apply {
                    setCoordinate(CLLocationCoordinate2DMake(mapMarker.latitude, mapMarker.longitude))
                    setTitle(mapMarker.title)
                }
                view.addAnnotation(annotation)
            }
        },
        modifier = modifier
    )
}

private class SpotPointAnnotation(
    val marker: MapMarker
) : MKPointAnnotation()

private class SpotMapTapHandler(
    private val mapView: MKMapView,
    var onMapClick: ((Double, Double) -> Unit)?
) : NSObject(), UIGestureRecognizerDelegateProtocol {

    override fun gestureRecognizer(
        gestureRecognizer: UIGestureRecognizer,
        shouldReceiveTouch: UITouch
    ): Boolean {
        var view = shouldReceiveTouch.view
        while (view != null) {
            if (view is MKAnnotationView) return false
            view = view.superview
        }
        return true
    }

    @ObjCAction
    fun handleMapTap(recognizer: UITapGestureRecognizer) {
        val point = recognizer.locationInView(mapView)
        val coord = mapView.convertPoint(point, toCoordinateFromView = mapView)
        coord.useContents {
            onMapClick?.invoke(latitude, longitude)
        }
    }
}

private class SpotMapViewDelegate(
    private val markers: List<MapMarker>
) : NSObject(), MKMapViewDelegateProtocol {
    
    override fun mapView(mapView: MKMapView, viewForAnnotation: MKAnnotationProtocol): MKAnnotationView? {
        if (viewForAnnotation === mapView.userLocation) return null
        
        val reuseId = "SpotMarker"
        var annotationView = mapView.dequeueReusableAnnotationViewWithIdentifier(reuseId) as? MKPinAnnotationView
        if (annotationView == null) {
            annotationView = MKPinAnnotationView(viewForAnnotation, reuseId)
            annotationView.canShowCallout = true
        } else {
            annotationView.annotation = viewForAnnotation
        }
        
        // Customize pin color based on marker category
        val marker = (viewForAnnotation as? SpotPointAnnotation)?.marker
            ?: markers.find { it.title == viewForAnnotation.title }
        if (marker != null) {
            val colorHex = if (marker.status == "erased") {
                "#808080" // Gray
            } else {
                when (marker.category.lowercase()) {
                    "sticker" -> "#FF007F"
                    "stencil" -> "#39FF14"
                    "poster" -> "#FFFF00"
                    "throwup" -> "#00FFFF"
                    "piece" -> "#FF00FF"
                    "burner" -> "#FF4500"
                    else -> "#9D00FF"
                }
            }
            annotationView.pinTintColor = colorFromHex(colorHex)
            if (marker.isSelected) {
                annotationView.zPriority = MKAnnotationViewZPriorityDefaultSelected
                annotationView.transform = CGAffineTransformMakeScale(1.3, 1.3)
                annotationView.layer.borderWidth = 2.5
                annotationView.layer.borderColor = UIColor.whiteColor.CGColor
                annotationView.layer.cornerRadius = 12.0
            } else {
                annotationView.zPriority = MKAnnotationViewZPriorityDefaultUnselected
                annotationView.transform = CGAffineTransformMakeScale(1.0, 1.0)
                annotationView.layer.borderWidth = 0.0
                annotationView.layer.borderColor = null
                annotationView.layer.cornerRadius = 0.0
            }
        } else {
            annotationView.pinTintColor = UIColor.redColor
            annotationView.zPriority = MKAnnotationViewZPriorityDefaultUnselected
            annotationView.transform = CGAffineTransformMakeScale(1.0, 1.0)
            annotationView.layer.borderWidth = 0.0
            annotationView.layer.borderColor = null
            annotationView.layer.cornerRadius = 0.0
        }
        
        return annotationView
    }

    override fun mapView(mapView: MKMapView, didSelectAnnotationView: MKAnnotationView) {
        val annotation = didSelectAnnotationView.annotation ?: return
        val marker = (annotation as? SpotPointAnnotation)?.marker
            ?: markers.find { it.title == annotation.title }
        marker?.onClick?.invoke()
    }
    
    override fun mapView(mapView: MKMapView, rendererForOverlay: MKOverlayProtocol): MKOverlayRenderer {
        if (rendererForOverlay is MKCircle) {
            return MKCircleRenderer(rendererForOverlay).apply {
                fillColor = colorFromHex("#00FFCC").colorWithAlphaComponent(0.12)
                strokeColor = colorFromHex("#00FFCC")
                lineWidth = 2.0
            }
        }
        return MKOverlayRenderer(rendererForOverlay)
    }
}

private fun colorFromHex(hex: String): UIColor {
    val cleanHex = hex.removePrefix("#")
    val rgb = cleanHex.toInt(16)
    val r = ((rgb shr 16) and 0xFF).toDouble() / 255.0
    val g = ((rgb shr 8) and 0xFF).toDouble() / 255.0
    val b = (rgb and 0xFF).toDouble() / 255.0
    return UIColor.colorWithRed(r, green = g, blue = b, alpha = 1.0)
}
