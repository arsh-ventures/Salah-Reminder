package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.sensor.CompassSensorManager
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.fill
import com.example.ui.theme.StatusLate
import com.example.ui.theme.StatusOnTime
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun isGpsEnabled(context: Context): Boolean {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
    return try {
        lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    } catch (_: Exception) {
        false
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QiblaScreen(
    compassSensorManager: CompassSensorManager,
    userLat: Double?,
    userLng: Double?,
    onLocationUpdated: (Double, Double) -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val azimuth by compassSensorManager.azimuthFlow.collectAsState()
    val hasSensors by compassSensorManager.hasSensors.collectAsState()
    val needsCalibration by compassSensorManager.needsCalibration.collectAsState()

    var isLocationEnabled by remember { mutableStateOf(isGpsEnabled(context)) }
    var isFetchingGps by remember { mutableStateOf(false) }

    // Keep sensor manager updated with user coordinates for True North magnetic declination
    LaunchedEffect(userLat, userLng) {
        compassSensorManager.setUserLocation(userLat, userLng)
    }

    DisposableEffect(Unit) {
        compassSensorManager.startListening()
        onDispose {
            compassSensorManager.stopListening()
        }
    }

    fun fetchAccurateGpsLocation() {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        isFetchingGps = true
        try {
            val fused = LocationServices.getFusedLocationProviderClient(context)
            // First grab cached location immediately if available
            fused.lastLocation.addOnSuccessListener { lastLoc ->
                if (lastLoc != null) {
                    onLocationUpdated(lastLoc.latitude, lastLoc.longitude)
                }
            }
            // Also request fresh high-accuracy fix
            val cts = CancellationTokenSource()
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { freshLoc ->
                    isFetchingGps = false
                    if (freshLoc != null) {
                        onLocationUpdated(freshLoc.latitude, freshLoc.longitude)
                    }
                }
                .addOnFailureListener {
                    isFetchingGps = false
                }
        } catch (_: SecurityException) {
            isFetchingGps = false
        }
    }

    val gpsResolutionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        isLocationEnabled = isGpsEnabled(context)
        if (result.resultCode == Activity.RESULT_OK || isLocationEnabled) {
            fetchAccurateGpsLocation()
        }
    }

    fun promptToTurnOnGpsForQibla() {
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
            .setWaitForAccurateLocation(false)
            .build()
        val settingsRequest = LocationSettingsRequest.Builder()
            .addLocationRequest(locationRequest)
            .setAlwaysShow(true)
            .build()

        LocationServices.getSettingsClient(context)
            .checkLocationSettings(settingsRequest)
            .addOnSuccessListener {
                isLocationEnabled = true
                fetchAccurateGpsLocation()
            }
            .addOnFailureListener { exception ->
                if (exception is ResolvableApiException) {
                    try {
                        val req = IntentSenderRequest.Builder(exception.resolution).build()
                        gpsResolutionLauncher.launch(req)
                    } catch (_: Exception) {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                } else {
                    try {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    } catch (_: Exception) {}
                }
            }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.any { it }
        if (granted) {
            isLocationEnabled = isGpsEnabled(context)
            if (!isLocationEnabled) {
                promptToTurnOnGpsForQibla()
            } else {
                fetchAccurateGpsLocation()
            }
        }
    }

    // Automatically request or refresh GPS when opening the Qibla tab
    LaunchedEffect(Unit) {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            isLocationEnabled = isGpsEnabled(context)
            if (isLocationEnabled) {
                fetchAccurateGpsLocation()
            }
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isLocationEnabled = isGpsEnabled(context)
                if (isLocationEnabled && userLat == null) {
                    fetchAccurateGpsLocation()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Without a location the Qibla is unknown, so the screen shows no direction at all
    val hasLocation = userLat != null && userLng != null
    val qiblaBearing = remember(userLat, userLng) {
        if (userLat != null && userLng != null) CompassSensorManager.calculateQiblaBearing(userLat, userLng) else 0f
    }

    // Relative angle between current phone heading and Kaaba direction (0..360)
    val relativeAngle = (qiblaBearing - azimuth + 360f) % 360f

    // Shortest angular distance to Kaaba (-180..+180)
    val shortestError = CompassSensorManager.shortestAngleDelta(azimuth, qiblaBearing)
    val isAligned = abs(shortestError) <= 5.0f

    // Unwrap continuous dial rotation (-azimuth) so crossing 0°/360° never spins 358° backwards
    var continuousDialRotation by remember { mutableFloatStateOf(-azimuth) }
    LaunchedEffect(azimuth) {
        val target = -azimuth
        val delta = CompassSensorManager.shortestAngleDelta(continuousDialRotation, target)
        continuousDialRotation += delta
    }

    // Unwrap continuous Kaaba needle rotation (relativeAngle) so crossing 0°/360° never spins backwards
    var continuousNeedleRotation by remember { mutableFloatStateOf(relativeAngle) }
    LaunchedEffect(relativeAngle) {
        val delta = CompassSensorManager.shortestAngleDelta(continuousNeedleRotation, relativeAngle)
        continuousNeedleRotation += delta
    }

    val animatedDialRotation by animateFloatAsState(
        targetValue = continuousDialRotation,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "compass_dial_rotation"
    )

    val animatedNeedleRotation by animateFloatAsState(
        targetValue = continuousNeedleRotation,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "kaaba_needle_rotation"
    )

    val dialBorderColor by animateColorAsState(
        targetValue = if (isAligned) StatusOnTime else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        label = "dial_border_color"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag("qibla_tab"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top Header + Optional GPS Off Prompt
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!isLocationEnabled) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clickable { promptToTurnOnGpsForQibla() }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.LocationOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = strings.gpsOff,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = { promptToTurnOnGpsForQibla() },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(strings.turnOn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Text(
                text = strings.qiblaDirectionTitle,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(6.dp))

            if (hasLocation) {
                // Bearing & Live Heading Pill Row
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "${strings.kaabaBearingPrefix} ${String.format(Locale.US, "%.1f°", qiblaBearing)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = "${strings.phoneHeadingPrefix} ${String.format(Locale.US, "%.0f°", azimuth)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // East is on the right side of a compass in every language, so the dial never mirrors
        if (hasLocation) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            // Compass Dial Container with Top Alignment Pointer
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Fixed Top Reference Triangle / Indicator (Points straight ahead of the phone)
                Icon(
                    imageVector = Icons.Default.Navigation,
                    contentDescription = null,
                    tint = if (isAligned) StatusOnTime else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .size(22.dp)
                        .padding(bottom = 2.dp)
                )

                Box(
                    modifier = Modifier
                        .size(280.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(3.5.dp, dialBorderColor, CircleShape)
                        .testTag("compass_dial"),
                    contentAlignment = Alignment.Center
                ) {
                    // Rotating Compass Rose (Cardinal points N, E, S, W & tick marks)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .rotate(animatedDialRotation),
                        contentAlignment = Alignment.Center
                    ) {
                        CompassRoseCanvas(primaryColor = MaterialTheme.colorScheme.primary)

                        // Cardinal labels N, E, S, W
                        Text(
                            text = "N",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = Color(0xFFD32F2F),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 22.dp)
                        )
                        Text(
                            text = "S",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 22.dp)
                        )
                        Text(
                            text = "E",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 24.dp)
                        )
                        Text(
                            text = "W",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 24.dp)
                        )

                        // Kaaba Badge on the Compass Ring at exact qiblaBearing from North
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .rotate(qiblaBearing),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(if (isAligned) StatusOnTime else MaterialTheme.colorScheme.secondary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mosque,
                                    contentDescription = strings.kaaba,
                                    tint = Color.Black,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    // Central Qibla Needle pointing directly toward the Kaaba
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .rotate(animatedNeedleRotation),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.offset(y = (-24).dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = null,
                                tint = if (isAligned) StatusOnTime else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(72.dp)
                            )
                            Text(
                                text = strings.kaaba,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.6.sp
                                ),
                                color = if (isAligned) StatusOnTime else MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Center Pivot Pin
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (isAligned) StatusOnTime else MaterialTheme.colorScheme.secondary)
                    )
                }
            }
        }

        // Bottom Status & Calibration / GPS Controls
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!hasLocation) {
                Text(
                    text = strings.qiblaNeedsLocation,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            } else if (!hasSensors) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    Text(
                        text = strings.noCompass.fill("degrees" to String.format(Locale.US, "%.1f°", qiblaBearing)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            } else if (isAligned) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusOnTime.copy(alpha = 0.15f),
                    border = BorderStroke(1.2.dp, StatusOnTime),
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = StatusOnTime,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.facingKaaba,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = StatusOnTime
                        )
                    }
                }
            } else {
                val turnDirection = (if (shortestError > 0) strings.turnRight else strings.turnLeft)
                    .fill("degrees" to String.format(Locale.US, "%.0f°", abs(shortestError)))
                Text(
                    text = turnDirection,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (needsCalibration) {
                        strings.calibrateHint
                    } else {
                        strings.holdFlatHint
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (needsCalibration) StatusLate else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedButton(
                onClick = {
                    val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (hasFine || hasCoarse) {
                        if (!isGpsEnabled(context)) {
                            promptToTurnOnGpsForQibla()
                        } else {
                            fetchAccurateGpsLocation()
                        }
                    } else {
                        locationPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        isFetchingGps -> strings.loading
                        hasLocation -> "${strings.updateGpsButton} (${String.format(Locale.US, "%.2f°, %.2f°", userLat, userLng)})"
                        else -> strings.updateGpsButton
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun CompassRoseCanvas(primaryColor: Color) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = (size.width / 2f) - 14.dp.toPx()

        for (i in 0 until 72) {
            val angleDeg = i * 5f
            val angleRad = Math.toRadians(angleDeg.toDouble())
            val isCardinal = angleDeg % 90 == 0f
            val isMajor = angleDeg % 30 == 0f
            val tickLength = when {
                isCardinal -> 14.dp.toPx()
                isMajor -> 10.dp.toPx()
                else -> 5.dp.toPx()
            }

            val startX = center.x + (radius - tickLength) * sin(angleRad).toFloat()
            val startY = center.y - (radius - tickLength) * cos(angleRad).toFloat()
            val endX = center.x + radius * sin(angleRad).toFloat()
            val endY = center.y - radius * cos(angleRad).toFloat()

            drawLine(
                color = when {
                    angleDeg == 0f -> Color(0xFFD32F2F)
                    isCardinal -> primaryColor
                    isMajor -> primaryColor.copy(alpha = 0.55f)
                    else -> primaryColor.copy(alpha = 0.22f)
                },
                start = Offset(startX, startY),
                end = Offset(endX, endY),
                strokeWidth = when {
                    isCardinal -> 2.8.dp.toPx()
                    isMajor -> 1.8.dp.toPx()
                    else -> 1.dp.toPx()
                }
            )
        }
    }
}
