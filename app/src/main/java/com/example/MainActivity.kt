package com.example

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.MediaKind
import com.example.ui.StudioViewModel
import com.example.ui.components.ExportStatusDialog
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.shareExportedUri
import com.example.ui.screens.AudioStudioScreen
import com.example.ui.screens.FormatInspectorScreen
import com.example.ui.screens.PhotoEditorScreen
import com.example.ui.screens.StudioHomeScreen
import com.example.ui.screens.VideoEditorScreen
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.VideoHdrPlusTheme
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object VideoRoute
@Serializable data object PhotoRoute
@Serializable data object AudioRoute
@Serializable data object InspectorRoute

private data class StudioNavItem(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@UnstableApi
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            VideoHdrPlusTheme {
                VideoHdrPlusApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun VideoHdrPlusApp(
    viewModel: StudioViewModel = viewModel()
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val capabilities by viewModel.deviceCapabilities.collectAsStateWithLifecycle()
    val recentProjects by viewModel.recentProjects.collectAsStateWithLifecycle()
    val videoState by viewModel.videoState.collectAsStateWithLifecycle()
    val videoInfo by viewModel.videoInfo.collectAsStateWithLifecycle()
    val photoState by viewModel.photoState.collectAsStateWithLifecycle()
    val photoInfo by viewModel.photoInfo.collectAsStateWithLifecycle()
    val photoSourceBitmap by viewModel.photoSourceBitmap.collectAsStateWithLifecycle()
    val photoBitmap by viewModel.photoPreviewBitmap.collectAsStateWithLifecycle()
    val photoHasGainmap by viewModel.photoHasGainmap.collectAsStateWithLifecycle()
    val audioState by viewModel.audioState.collectAsStateWithLifecycle()
    val audioInfo by viewModel.audioInfo.collectAsStateWithLifecycle()
    val inspectedInfo by viewModel.inspectedInfo.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isExportProcessing = exportState is com.example.model.ExportUiState.Processing
    var askedNotificationPermission by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    DisposableEffect(context, isExportProcessing) {
        val window = (context as? Activity)?.window
        if (isExportProcessing) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(isExportProcessing) {
        if (isExportProcessing &&
            !askedNotificationPermission &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotificationPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun navigateToTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadVideo(it)
            navigateToTopLevel(VideoRoute)
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadPhoto(it)
            navigateToTopLevel(PhotoRoute)
        }
    }

    val anyVideoOpener = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadVideo(it)
            navigateToTopLevel(VideoRoute)
        }
    }

    val anyPhotoOpener = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadPhoto(it)
            navigateToTopLevel(PhotoRoute)
        }
    }

    val audioTrackOpener = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { viewModel.loadAudioTrackForVideo(it) }
    }

    val audioStudioOpener = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadAudio(it)
            navigateToTopLevel(AudioRoute)
        }
    }

    val inspectorOpener = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.inspectAnyMedia(it)
            navigateToTopLevel(InspectorRoute)
        }
    }

    val navItems = listOf(
        StudioNavItem(HomeRoute, R.string.nav_studio, Icons.Rounded.Home, Icons.Outlined.Home, "nav_studio"),
        StudioNavItem(VideoRoute, R.string.nav_video, Icons.Rounded.MovieCreation, Icons.Outlined.MovieCreation, "nav_video"),
        StudioNavItem(PhotoRoute, R.string.nav_photo, Icons.Rounded.PhotoLibrary, Icons.Outlined.PhotoLibrary, "nav_photo"),
        StudioNavItem(AudioRoute, R.string.nav_audio, Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq, "nav_audio"),
        StudioNavItem(InspectorRoute, R.string.nav_inspector, Icons.Rounded.Info, Icons.Outlined.Info, "nav_inspector")
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Row(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            TelemetryBadge(label = "4K HDR+", accentColor = HdrAmber)
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = ObsidianBg,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = StudioSurface,
                        tonalElevation = 0.dp
                    ) {
                        navItems.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(item.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = HdrAmber,
                                    selectedTextColor = HdrAmber,
                                    indicatorColor = HdrAmber.copy(alpha = 0.16f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = StudioSurface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        navItems.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = HdrAmber,
                                    selectedTextColor = HdrAmber,
                                    indicatorColor = HdrAmber.copy(alpha = 0.16f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("${item.testTag}_rail")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<HomeRoute> {
                        StudioHomeScreen(
                            capabilities = capabilities,
                            recentProjects = recentProjects,
                            isBusy = isBusy,
                            onPickVideoGallery = {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onCompress4GbTo2Gb = {
                                viewModel.armCompressUnder2GbOnNextPick()
                                anyVideoOpener.launch(arrayOf("video/*"))
                            },
                            onPickPhotoGallery = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onFaceCleanPhoto = {
                                viewModel.armFaceCleanOnNextPhoto()
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onRestoreBwPhoto = {
                                viewModel.armRestoreBwOnNextPhoto()
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onPickAnyFormat = {
                                inspectorOpener.launch(arrayOf("video/*", "image/*", "audio/*"))
                            },
                            onPickAudioAtmos = {
                                audioStudioOpener.launch(arrayOf("audio/*", "video/*"))
                            },
                            onLaunchDemoVideo = {
                                viewModel.launchDemoVideo { navigateToTopLevel(VideoRoute) }
                            },
                            onLaunchDemo480pVideo = {
                                viewModel.launchDemo480pTo4k { navigateToTopLevel(VideoRoute) }
                            },
                            onLaunchDemoPhoto = {
                                viewModel.launchDemoPhoto { navigateToTopLevel(PhotoRoute) }
                            },
                            onLaunchDemoAudio = {
                                viewModel.launchDemoAudio { navigateToTopLevel(AudioRoute) }
                            },
                            onOpenRecent = { record ->
                                val uri = Uri.parse(record.uriString)
                                when (record.kind) {
                                    MediaKind.PHOTO.name -> {
                                        viewModel.loadPhoto(uri)
                                        navigateToTopLevel(PhotoRoute)
                                    }
                                    MediaKind.AUDIO.name -> {
                                        viewModel.loadAudio(uri)
                                        navigateToTopLevel(AudioRoute)
                                    }
                                    else -> {
                                        viewModel.loadVideo(uri)
                                        navigateToTopLevel(VideoRoute)
                                    }
                                }
                            },
                            onClearHistory = { viewModel.clearHistory() }
                        )
                    }

                    composable<VideoRoute> {
                        VideoEditorScreen(
                            state = videoState,
                            info = videoInfo,
                            capabilities = capabilities,
                            audioProcessor = viewModel.liveAudioProcessor,
                            isExporting = exportState is com.example.model.ExportUiState.Processing,
                            onPickVideoGallery = {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onPickAnyVideoFormat = {
                                anyVideoOpener.launch(arrayOf("video/*"))
                            },
                            onPickAudioTrack = {
                                audioTrackOpener.launch(arrayOf("audio/*"))
                            },
                            onClearAudioTrack = { viewModel.clearAudioTrackOverlay() },
                            onLaunchDemoVideo = {
                                viewModel.launchDemoVideo { navigateToTopLevel(VideoRoute) }
                            },
                            onLaunchDemo480pVideo = {
                                viewModel.launchDemo480pTo4k { navigateToTopLevel(VideoRoute) }
                            },
                            onSetUpscaleMode = viewModel::setVideoUpscaleMode,
                            onUpdateState = viewModel::updateVideoState,
                            onApplyLut = viewModel::applyVideoLut,
                            onApplyAudioPreset = viewModel::applyAudioPreset,
                            onReset = viewModel::resetVideoEdits,
                            onExport = viewModel::exportVideo
                        )
                    }

                    composable<PhotoRoute> {
                        PhotoEditorScreen(
                            state = photoState,
                            info = photoInfo,
                            originalPreviewBitmap = photoSourceBitmap,
                            previewBitmap = photoBitmap,
                            hasGainmap = photoHasGainmap,
                            onPickPhotoGallery = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onPickAnyPhotoFormat = {
                                anyPhotoOpener.launch(arrayOf("image/*"))
                            },
                            onLaunchDemoPhoto = {
                                viewModel.launchDemoPhoto { navigateToTopLevel(PhotoRoute) }
                            },
                            onSetUpscaleMode = viewModel::setPhotoUpscaleMode,
                            onUpdateState = viewModel::updatePhotoState,
                            onAddHealSpot = viewModel::addPhotoHealSpot,
                            onUndoHealSpot = viewModel::undoPhotoHealSpot,
                            onClearHealSpots = viewModel::clearPhotoHealSpots,
                            onApplyLut = viewModel::applyPhotoLut,
                            onReset = viewModel::resetPhotoEdits,
                            onExport = viewModel::exportPhoto
                        )
                    }

                    composable<AudioRoute> {
                        AudioStudioScreen(
                            state = audioState,
                            info = audioInfo,
                            audioProcessor = viewModel.liveStudioAudioProcessor,
                            isExporting = exportState is com.example.model.ExportUiState.Processing,
                            onPickAudioFile = {
                                audioStudioOpener.launch(arrayOf("audio/*"))
                            },
                            onPickVideoAudioSource = {
                                audioStudioOpener.launch(arrayOf("video/*"))
                            },
                            onLaunchDemoAudio = {
                                viewModel.launchDemoAudio { navigateToTopLevel(AudioRoute) }
                            },
                            onSetUpscaleMode = viewModel::setAudioUpscaleMode,
                            onUpdateState = viewModel::updateAudioState,
                            onApplyPreset = viewModel::applyAudioStudioPreset,
                            onReset = viewModel::resetAudioEdits,
                            onExport = viewModel::exportAudio
                        )
                    }

                    composable<InspectorRoute> {
                        FormatInspectorScreen(
                            inspectedInfo = inspectedInfo,
                            onPickAnyMedia = {
                                inspectorOpener.launch(arrayOf("video/*", "image/*", "audio/*"))
                            },
                            onEditInVideoStudio = { info ->
                                viewModel.loadVideo(info.uri)
                                navigateToTopLevel(VideoRoute)
                            },
                            onEditInPhotoStudio = { info ->
                                viewModel.loadPhoto(info.uri)
                                navigateToTopLevel(PhotoRoute)
                            },
                            onEditInAudioStudio = { info ->
                                viewModel.loadAudio(info.uri)
                                navigateToTopLevel(AudioRoute)
                            }
                        )
                    }
                }
            }
        }

        ExportStatusDialog(
            state = exportState,
            onCancel = viewModel::cancelExport,
            onDismiss = viewModel::dismissExportDialog,
            onShare = { uri, isVideo, isAudio ->
                shareExportedUri(context, uri, isVideo, isAudio)
            }
        )
    }
}
