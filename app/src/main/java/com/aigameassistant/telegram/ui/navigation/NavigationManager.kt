package com.aigameassistant.telegram.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Games
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

enum class AppRoute(
    val route: String,
    val titleAr: String,
    val titleEn: String,
    val icon: ImageVector? = null
) {
    DASHBOARD("dashboard", "الرئيسية", "Dashboard", Icons.Default.Dashboard),
    LIBRARY("library", "الألعاب", "Games", Icons.Default.Games),
    CONTROL("control", "التحكم", "Control", Icons.Default.PlayCircle),
    SETTINGS("settings", "الإعدادات", "Settings", Icons.Default.Settings),
    DISCOVERY("discovery", "اكتشاف", "Discovery"),
    CALIBRATION("calibration", "معايرة", "Calibration")
}

val BottomNavRoutes = listOf(
    AppRoute.DASHBOARD,
    AppRoute.LIBRARY,
    AppRoute.CONTROL,
    AppRoute.SETTINGS
)
