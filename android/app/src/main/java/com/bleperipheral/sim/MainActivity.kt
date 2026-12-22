package com.bleperipheral.sim

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bleperipheral.sim.core.BlePermissions
import com.bleperipheral.sim.core.SystemBluetoothName
import com.bleperipheral.sim.webui.WebUiServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val permissionState = MutableStateFlow(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = BlePermissions.hasRequiredPermissions(this)
        permissionState.value = granted
        if (granted) ensureControlService()
        BlePeripheralRuntime.addLog(
            if (granted) "蓝牙及局域网所需权限已授予" else "蓝牙或局域网权限被拒绝，无法启动外设",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_BlePeripheralSim)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.BLACK,
            ),
        )
        permissionState.value = BlePermissions.hasRequiredPermissions(this)
        if (savedInstanceState == null && !permissionState.value) {
            requestPermissions()
        }

        setContent {
            val colors = lightColorScheme(
                primary = colorResource(R.color.brand_red),
                onPrimary = colorResource(R.color.brand_background),
                background = Color(0xFFF8F4F8),
                surface = colorResource(R.color.brand_background),
                onBackground = Color(0xFF241A1B),
                onSurface = Color(0xFF241A1B),
                onSurfaceVariant = Color(0xFF6E5E60),
            )
            MaterialTheme(colorScheme = colors) {
                Scaffold(
                    modifier = Modifier.fillMaxSize().entryBackdrop(colors.background),
                    containerColor = Color.Transparent,
                ) { insets ->
                    val state by BlePeripheralRuntime.state.collectAsStateWithLifecycle()
                    val permissionsGranted by permissionState.collectAsStateWithLifecycle()
                    ConsoleEntry(
                        url = state.webUiUrl.takeIf { permissionsGranted },
                        permissionsGranted = permissionsGranted,
                        onRecoverPermissions = ::recoverPermissions,
                        onRetry = ::ensureControlService,
                        onOpenWebUi = ::openWebUi,
                        modifier = Modifier.padding(insets),
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = BlePermissions.hasRequiredPermissions(this)
        permissionState.value = granted
        // The service also republishes its URL after returning from a different network.
        if (granted) ensureControlService()
    }

    private fun ensureControlService() {
        if (!BlePeripheralRuntime.state.value.running) {
            SystemBluetoothName.restorePending(this)
        }
        BlePeripheralRuntime.ensureControlService(applicationContext)
    }

    private fun requestPermissions() {
        permissionLauncher.launch(BlePermissions.requiredPermissions().toTypedArray())
    }

    private fun recoverPermissions() {
        if (BlePermissions.requiredPermissions().any(::shouldShowRequestPermissionRationale)) {
            requestPermissions()
        } else {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:$packageName".toUri(),
                ),
            )
        }
    }

    private fun openWebUi() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, WebUiServer.LOCAL_ACCESS_URL.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.web_ui_no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}

private fun Modifier.entryBackdrop(base: Color): Modifier = drawWithCache {
    val rose = Brush.radialGradient(
        colors = listOf(Color(0xFFF5C5D3), Color.Transparent),
        center = Offset(size.width * 0.82f, size.height * 0.40f),
        radius = size.maxDimension * 0.42f,
    )
    val lavender = Brush.radialGradient(
        colors = listOf(Color(0xFFD5D8F4), Color.Transparent),
        center = Offset(size.width * 0.10f, size.height * 0.70f),
        radius = size.maxDimension * 0.43f,
    )
    onDrawBehind {
        drawRect(base)
        drawRect(rose)
        drawRect(lavender)
    }
}

@Composable
private fun ConsoleEntry(
    url: String?,
    permissionsGranted: Boolean,
    onRecoverPermissions: () -> Unit,
    onRetry: () -> Unit,
    onOpenWebUi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val addressLabel = stringResource(R.string.web_ui_address)
    val cardShape = RoundedCornerShape(16.dp)
    val buttonShape = RoundedCornerShape(8.dp)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .shadow(8.dp, cardShape, spotColor = Color(0xFF5B475F))
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFFFFFBFC), Color(0xFFF5EFF5)),
                        ),
                        shape = cardShape,
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier.size(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = null,
                            modifier = Modifier.requiredSize(64.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = addressLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (url != null) {
                            TextButton(
                                shape = buttonShape,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(addressLabel, url)))
                                        Toast.makeText(context, R.string.web_ui_copied, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_content_copy),
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(R.string.web_ui_copy),
                                    modifier = Modifier.padding(start = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                    Text(
                        text = url ?: stringResource(
                            if (permissionsGranted) R.string.web_ui_waiting else R.string.web_ui_permission_required,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        fontFamily = if (url != null) FontFamily.Monospace else null,
                    )
                }

                Button(
                    onClick = {
                        when {
                            url != null -> onOpenWebUi()
                            permissionsGranted -> onRetry()
                            else -> onRecoverPermissions()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = buttonShape,
                ) {
                    Text(
                        text = stringResource(
                            when {
                                url != null -> R.string.web_ui_open
                                permissionsGranted -> R.string.web_ui_retry
                                else -> R.string.web_ui_grant_permission
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    if (url != null) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_browser),
                            contentDescription = null,
                            modifier = Modifier.padding(start = 6.dp).size(14.dp),
                        )
                    }
                }
            }
        }
    }
}
