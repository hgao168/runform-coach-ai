package com.runformcoach.runformcoachai

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.AndroidEntryPoint

data class TabItem(
    val labelRes: Int,
    val icon: ImageVector,
)

private val TABS =
    listOf(
        TabItem(R.string.tab_analyze, Icons.Default.DirectionsRun),
        TabItem(R.string.tab_history, Icons.Default.History),
        TabItem(R.string.tab_plan, Icons.Default.QueryStats),
        TabItem(R.string.tab_challenge, Icons.Default.EmojiEvents),
        TabItem(R.string.tab_profile, Icons.Default.Person),
    )

/** Auth sub-screens available before login. */
enum class AuthScreen { LOGIN, REGISTER, FORGOT_PASSWORD }

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            runFormTheme {
                appRoot()
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
@Suppress("FunctionName")
fun appRoot(vm: AppViewModel = hiltViewModel()) {
    // ── Auth gate: show auth screens if not authenticated ──
    if (!vm.isAuthenticated) {
        var currentAuthScreen by remember { mutableStateOf(AuthScreen.LOGIN) }

        appBackground(modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            Box(Modifier.fillMaxSize()) {
                when (currentAuthScreen) {
                    AuthScreen.LOGIN -> {
                        loginScreen(
                            vm = vm,
                            onNavigateToForgotPassword = { currentAuthScreen = AuthScreen.FORGOT_PASSWORD },
                            onNavigateToRegister = { currentAuthScreen = AuthScreen.REGISTER },
                        )
                    }
                    AuthScreen.REGISTER -> {
                        registerScreen(
                            vm = vm,
                            onRegisterSuccess = { /* isAuthenticated flips → appRoot re-renders to main */ },
                            onNavigateToLogin = { currentAuthScreen = AuthScreen.LOGIN },
                        )
                    }
                    AuthScreen.FORGOT_PASSWORD -> {
                        forgotPasswordScreen(
                            vm = vm,
                            onNavigateToLogin = { currentAuthScreen = AuthScreen.LOGIN },
                        )
                    }
                }
                authlanguageSelector(Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 12.dp))
            }
        }
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var confirmSyncReapply by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTab) {
        if (selectedTab == 1 || selectedTab == 2) vm.refreshSavedData()
    }
    if (confirmSyncReapply) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmSyncReapply = false },
            title = { Text(stringResource(R.string.saved_data_sync_review)) },
            text = { Text(stringResource(R.string.saved_data_sync_conflict)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmSyncReapply = false
                    vm.reapplySavedDataConflicts()
                }) { Text(stringResource(R.string.saved_data_sync_reapply)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmSyncReapply = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    appBackground(modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(
                    containerColor = AppColors.Ink,
                    tonalElevation = 0.dp,
                ) {
                    TABS.forEachIndexed { index, tab ->
                        val selected = selectedTab == index
                        val label = stringResource(tab.labelRes)
                        NavigationBarItem(
                            modifier =
                                when (index) {
                                    1 -> Modifier.testTag("history_tab")
                                    2 -> Modifier.testTag("plan_tab")
                                    4 -> Modifier.testTag("profile_tab")
                                    else -> Modifier
                                },
                            selected = selected,
                            onClick = { selectedTab = index },
                            icon = {
                                Icon(tab.icon, contentDescription = label)
                            },
                            label = {
                                Text(
                                    label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            colors =
                                NavigationBarItemDefaults.colors(
                                    selectedIconColor = AppColors.Mint,
                                    selectedTextColor = AppColors.Mint,
                                    unselectedIconColor = AppColors.TextMuted,
                                    unselectedTextColor = AppColors.TextMuted,
                                    indicatorColor = AppColors.Mint.copy(alpha = 0.15f),
                                ),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .testTag("home_screen"),
            ) {
                when (selectedTab) {
                    0 -> analyzeScreen(vm)
                    1 -> historyScreen(vm)
                    2 -> planScreen(vm)
                    3 -> challengeScreen(vm)
                    4 -> profileScreen(vm)
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionName")
private fun authlanguageSelector(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier.testTag("auth_language_selector")) {
        androidx.compose.material3.TextButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag("auth_language_button"),
        ) { Text(stringResource(R.string.language_short)) }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            AppLanguage.entries.forEach { language ->
                val label =
                    when (language) {
                        AppLanguage.SYSTEM -> stringResource(R.string.language_system)
                        AppLanguage.ENGLISH -> stringResource(R.string.language_english)
                        AppLanguage.SIMPLIFIED_CHINESE -> stringResource(R.string.language_simplified_chinese)
                    }
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { AppLanguageManager.setAndRecreate(context, language) },
                    modifier = Modifier.testTag("auth_language_${language.name.lowercase()}"),
                )
            }
        }
    }
}
