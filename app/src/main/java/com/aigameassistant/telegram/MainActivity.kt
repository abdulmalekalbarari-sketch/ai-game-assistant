package com.aigameassistant.telegram

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.ui.components.PermissionDisclosureDialog
import com.aigameassistant.telegram.ui.navigation.AppRoute
import com.aigameassistant.telegram.ui.navigation.BottomNavRoutes
import com.aigameassistant.telegram.ui.screens.AssistantControlScreen
import com.aigameassistant.telegram.ui.screens.CalibrationScreen
import com.aigameassistant.telegram.ui.screens.DashboardScreen
import com.aigameassistant.telegram.ui.screens.GameDiscoveryScreen
import com.aigameassistant.telegram.ui.screens.GameLibraryScreen
import com.aigameassistant.telegram.ui.screens.SettingsScreen
import com.aigameassistant.telegram.ui.theme.AIGameAssistantTheme
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startCaptureWithConsent(result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val layoutDirection = if (uiState.settings.language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                AIGameAssistantTheme(themeMode = uiState.settings.themeMode) {
                    MainAppShell(
                        viewModel = viewModel,
                        onLaunchMediaProjectionConsent = { launchMediaProjectionPrompt() },
                        onOpenAccessibilitySettings = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    )
                }
            }
        }
    }

    private fun launchMediaProjectionPrompt() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }
}

@Composable
private fun MainAppShell(
    viewModel: MainViewModel,
    onLaunchMediaProjectionConsent: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val navController = rememberNavController()
    val isAr = uiState.settings.language == AppLanguage.ARABIC

    var showCaptureDisclosure by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    if (showCaptureDisclosure) {
        PermissionDisclosureDialog(
            title = if (isAr) "إذن التقاط الشاشة (MediaProjection)" else "Screen Capture Permission",
            body = if (isAr) {
                "يحتاج المساعد إلى إذن التقاط الشاشة لقراءة لوحة اللعبة المرئية فقط وتحليل البطاقات أو القطع محلياً على جهازك. يمكنك إيقاف الالتقاط فوراً في أي لحظة من الإشعار أو من التطبيق."
            } else {
                "The assistant needs screen capture permission solely to observe the visible game board locally on your device. You can stop capture immediately at any time."
            },
            confirmText = if (isAr) "متابعة ومنح الإذن" else "Continue",
            cancelText = if (isAr) "إلغاء" else "Cancel",
            onConfirm = {
                showCaptureDisclosure = false
                onLaunchMediaProjectionConsent()
            },
            onDismiss = { showCaptureDisclosure = false }
        )
    }

    if (showAccessibilityDisclosure) {
        PermissionDisclosureDialog(
            title = if (isAr) "إذن خدمة إمكانية الوصول (Accessibility)" else "Accessibility Service Permission",
            body = if (isAr) {
                "تُستخدم خدمة إمكانية الوصول فقط لتنفيذ النقرات والإيماءات المصرح بها على لوحة اللعبة. لا يقرأ التطبيق محادثات تيليجرام ولا يجمع أي كلمات مرور أو بيانات شخصية."
            } else {
                "Accessibility Service is used solely to perform authorized taps and gestures on the game board. The app never reads Telegram messages or collects credentials."
            },
            confirmText = if (isAr) "فتح إعدادات إمكانية الوصول" else "Open Settings",
            cancelText = if (isAr) "لاحقاً" else "Later",
            onConfirm = {
                showAccessibilityDisclosure = false
                onOpenAccessibilitySettings()
            },
            onDismiss = { showAccessibilityDisclosure = false }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalGlassTokens.current.backgroundBrush)
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                val backStack by navController.currentBackStackEntryAsState()
                val currentRoute = backStack?.destination?.route
                NavigationBar(containerColor = LocalGlassTokens.current.cardSurfaceStrong) {
                    BottomNavRoutes.forEach { item ->
                        NavigationBarItem(
                            selected = currentRoute == item.route,
                            onClick = {
                                navController.navigate(item.route) {
                                    launchSingleTop = true
                                    popUpTo(AppRoute.DASHBOARD.route)
                                }
                            },
                            icon = { item.icon?.let { Icon(it, contentDescription = null) } },
                            label = { Text(if (isAr) item.titleAr else item.titleEn) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = AppRoute.DASHBOARD.route,
                modifier = Modifier.padding(innerPadding)
            ) {
                composable(AppRoute.DASHBOARD.route) {
                    DashboardScreen(
                        uiState = uiState,
                        onQuickStart = { navController.navigate(AppRoute.CONTROL.route) },
                        onOpenLibrary = { navController.navigate(AppRoute.LIBRARY.route) },
                        onOpenCalibration = { navController.navigate(AppRoute.CALIBRATION.route) },
                        onOpenDiscovery = { navController.navigate(AppRoute.DISCOVERY.route) }
                    )
                }
                composable(AppRoute.LIBRARY.route) {
                    GameLibraryScreen(
                        uiState = uiState,
                        onSelectAndOpen = { gameId ->
                            viewModel.selectGame(gameId)
                            navController.navigate(AppRoute.CONTROL.route)
                        },
                        onOpenDiscovery = { navController.navigate(AppRoute.DISCOVERY.route) }
                    )
                }
                composable(AppRoute.CONTROL.route) {
                    AssistantControlScreen(
                        uiState = uiState,
                        onRequestStartCapture = { showCaptureDisclosure = true },
                        onPause = { viewModel.pauseAssistant() },
                        onResume = { viewModel.resumeAssistant() },
                        onStop = { viewModel.stopAssistantImmediately() },
                        onSelectMode = { viewModel.setOperatingMode(it) },
                        onConfirmAssistedMove = { viewModel.confirmAssistedMove() },
                        onRequestAccessibility = { showAccessibilityDisclosure = true }
                    )
                }
                composable(AppRoute.DISCOVERY.route) {
                    GameDiscoveryScreen(
                        uiState = uiState,
                        onScanFrame = { viewModel.runGameDiscoveryScan() },
                        onSaveProfile = { name, rules -> viewModel.saveDiscoveredProfile(name, rules) },
                        onMarkValidated = { viewModel.markProfileValidatedInAssisted(it) }
                    )
                }
                composable(AppRoute.CALIBRATION.route) {
                    CalibrationScreen(
                        uiState = uiState,
                        onSaveCalibration = { id, profile ->
                            viewModel.updateCalibration(id, profile)
                            navController.popBackStack()
                        }
                    )
                }
                composable(AppRoute.SETTINGS.route) {
                    SettingsScreen(
                        uiState = uiState,
                        onLanguageChange = { viewModel.updateLanguage(it) },
                        onThemeChange = { viewModel.updateTheme(it) },
                        onQualityChange = { viewModel.updateCaptureQuality(it) },
                        onIntervalChange = { viewModel.updateProcessingInterval(it) },
                        onTouchDelayChange = { viewModel.updateTouchDelay(it) },
                        onCloudToggle = { enabled -> viewModel.updateCloudAiToggle(enabled, consentGranted = enabled) }
                    )
                }
            }
        }
    }
}
