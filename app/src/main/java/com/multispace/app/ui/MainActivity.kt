package com.multispace.app.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.multispace.app.data.CloneInstanceEntity
import com.multispace.app.data.VaultItemEntity
import com.multispace.app.features.MapPickerActivity
import com.multispace.app.features.RoutePlannerActivity

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MultiSpaceTheme {
                val vm: MultiSpaceViewModel = viewModel()
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            vm.refreshClonesAndStatuses()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val snackbarHostState = remember { SnackbarHostState() }
                val toastMsg by vm.toastMessage.collectAsState()
                val envConfigs by vm.envConfigs.collectAsState()
                val realHost by vm.realHostEnv.collectAsState()
                var currentTab by remember { mutableIntStateOf(0) }

                var pendingBackupClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }
                var pendingRestoreClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }
                var pendingVaultExport by remember { mutableStateOf<VaultItemEntity?>(null) }
                var pendingMapClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }
                var pendingRouteClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }
                var pendingCameraClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }

                val mapPickerLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val clone = pendingMapClone
                    pendingMapClone = null
                    if (result.resultCode == Activity.RESULT_OK && clone != null) {
                        val data = result.data ?: return@rememberLauncherForActivityResult
                        val lat = data.getDoubleExtra(MapPickerActivity.EXTRA_RESULT_LAT, realHost.latWgs84)
                        val lng = data.getDoubleExtra(MapPickerActivity.EXTRA_RESULT_LNG, realHost.lngWgs84)
                        val lbl = data.getStringExtra(MapPickerActivity.EXTRA_RESULT_LABEL).orEmpty().ifBlank { "地图选点" }
                        val startJoy = data.getBooleanExtra(MapPickerActivity.EXTRA_START_JOYSTICK, false)
                        vm.applyMapPickedLocation(clone, lat, lng, lbl, startJoystickAndLaunch = startJoy)
                    }
                }

                val routePlannerLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val clone = pendingRouteClone
                    pendingRouteClone = null
                    if (result.resultCode == Activity.RESULT_OK && clone != null) {
                        val json = result.data?.getStringExtra(RoutePlannerActivity.EXTRA_RESULT_WAYPOINTS_JSON).orEmpty()
                        if (json.isNotBlank()) vm.saveRouteWaypoints(clone, json)
                    }
                }

                val cameraPhotoLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri ->
                    val clone = pendingCameraClone
                    pendingCameraClone = null
                    if (uri != null && clone != null) {
                        vm.setCameraProtectPhoto(clone, uri)
                    }
                }

                fun openMapForClone(clone: CloneInstanceEntity) {
                    pendingMapClone = clone
                    vm.selectCloneForEnv(clone.instanceId)
                    val saved = envConfigs.firstOrNull { it.instanceId == clone.instanceId }
                    val intent = Intent(this@MainActivity, MapPickerActivity::class.java).apply {
                        putExtra(MapPickerActivity.EXTRA_INIT_LAT, saved?.mockLatWgs84 ?: realHost.latWgs84)
                        putExtra(MapPickerActivity.EXTRA_INIT_LNG, saved?.mockLngWgs84 ?: realHost.lngWgs84)
                        putExtra(MapPickerActivity.EXTRA_INIT_LABEL, saved?.mockLocationLabel ?: "当前位置")
                        putExtra(MapPickerActivity.EXTRA_CLONE_NAME, clone.displayName)
                    }
                    mapPickerLauncher.launch(intent)
                }

                fun openRoutePlannerForClone(clone: CloneInstanceEntity) {
                    pendingRouteClone = clone
                    vm.selectCloneForEnv(clone.instanceId)
                    val saved = envConfigs.firstOrNull { it.instanceId == clone.instanceId }
                    val intent = Intent(this@MainActivity, RoutePlannerActivity::class.java).apply {
                        putExtra(RoutePlannerActivity.EXTRA_INSTANCE_ID, clone.instanceId)
                        putExtra(RoutePlannerActivity.EXTRA_CLONE_PKG, clone.clonePackageName)
                        putExtra(RoutePlannerActivity.EXTRA_CLONE_NAME, clone.displayName)
                        putExtra(RoutePlannerActivity.EXTRA_INIT_LAT, saved?.mockLatWgs84 ?: realHost.latWgs84)
                        putExtra(RoutePlannerActivity.EXTRA_INIT_LNG, saved?.mockLngWgs84 ?: realHost.lngWgs84)
                        putExtra(RoutePlannerActivity.EXTRA_WAYPOINTS_JSON, saved?.routeWaypointsJson.orEmpty())
                    }
                    routePlannerLauncher.launch(intent)
                }

                fun pickCameraPhotoForClone(clone: CloneInstanceEntity) {
                    pendingCameraClone = clone
                    cameraPhotoLauncher.launch("image/*")
                }

                val exportBackupLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri ->
                    val clone = pendingBackupClone
                    if (uri != null && clone != null) vm.exportCloneBackup(clone, uri)
                    pendingBackupClone = null
                }

                val importBackupLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    val clone = pendingRestoreClone
                    if (uri != null && clone != null) vm.importCloneBackup(clone, uri)
                    pendingRestoreClone = null
                }

                val importVaultLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) vm.importVaultFile(uri)
                }

                val exportVaultLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("*/*")
                ) { uri ->
                    val item = pendingVaultExport
                    if (uri != null && item != null) vm.exportVaultFile(item, uri)
                    pendingVaultExport = null
                }

                LaunchedEffect(toastMsg) {
                    toastMsg?.let {
                        snackbarHostState.showSnackbar(it)
                        vm.consumeToast()
                    }
                }

                Scaffold(
                    containerColor = MsColors.Canvas,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        Box {
                            HorizontalDivider(color = MsColors.Divider, thickness = 1.dp)
                            NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                                val navColors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MsColors.Primary,
                                    selectedTextColor = MsColors.Primary,
                                    indicatorColor = MsColors.PrimarySoft,
                                    unselectedIconColor = MsColors.TextSecondary,
                                    unselectedTextColor = MsColors.TextSecondary
                                )
                                NavigationBarItem(
                                    selected = currentTab == 0,
                                    onClick = { currentTab = 0 },
                                    icon = { Icon(Icons.Default.Layers, null) },
                                    label = { Text("分身空间") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = currentTab == 1,
                                    onClick = { currentTab = 1 },
                                    icon = { Icon(Icons.Default.LocationOn, null) },
                                    label = { Text("定位环境") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = currentTab == 2,
                                    onClick = { currentTab = 2 },
                                    icon = { Icon(Icons.Default.Security, null) },
                                    label = { Text("隐私保护") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = currentTab == 3,
                                    onClick = { currentTab = 3 },
                                    icon = { Icon(Icons.Default.Build, null) },
                                    label = { Text("工具箱") },
                                    colors = navColors
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding)) {
                        when (currentTab) {
                            0 -> ClonesTab(
                                vm = vm,
                                onOpenMapForClone = { openMapForClone(it) },
                                onOpenRouteForClone = { openRoutePlannerForClone(it) },
                                onOpenEnvForClone = { clone, section ->
                                    if (clone != null) vm.selectCloneForEnv(clone.instanceId)
                                    vm.selectEnvSection(section)
                                    currentTab = 1
                                },
                                onJumpToPrivacy = { currentTab = 2 },
                                onRequestBackupExport = { clone ->
                                    pendingBackupClone = clone
                                    exportBackupLauncher.launch("${clone.displayName}_backup.zip")
                                },
                                onRequestBackupImport = { clone ->
                                    pendingRestoreClone = clone
                                    importBackupLauncher.launch(arrayOf("application/zip", "*/*"))
                                }
                            )
                            1 -> EnvLocationTab(
                                vm = vm,
                                onOpenMapPicker = { clone -> openMapForClone(clone) },
                                onOpenRoutePlanner = { clone -> openRoutePlannerForClone(clone) },
                                onPickCameraPhoto = { clone -> pickCameraPhotoForClone(clone) }
                            )
                            2 -> PrivacyTab(
                                vm = vm,
                                onRequestVaultImport = { importVaultLauncher.launch(arrayOf("*/*")) },
                                onRequestVaultExport = { item ->
                                    pendingVaultExport = item
                                    exportVaultLauncher.launch(item.originalName)
                                }
                            )
                            3 -> ToolkitTab(vm = vm)
                        }
                    }
                }
            }
        }
    }
}
