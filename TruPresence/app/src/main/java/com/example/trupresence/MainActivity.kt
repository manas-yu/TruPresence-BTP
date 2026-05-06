package com.example.trupresence

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.example.trupresence.data.local.TokenStore
import com.example.trupresence.ui.screens.BackgroundLocationGate
import com.example.trupresence.ui.screens.CheckInScreen
import com.example.trupresence.ui.screens.DashboardScreen
import com.example.trupresence.ui.screens.LoginScreen
import com.example.trupresence.ui.theme.TruPresenceTheme
import com.example.trupresence.viewmodel.AuthViewModel

// =============================================================================
// MainActivity.kt — Navigation Host
// =============================================================================
// Route map:
//   "login"                → LoginScreen
//   "dashboard"            → DashboardScreen
//   "bg_location"          → BackgroundLocationGate (API 29+ only, once per session)
//   "checkin/{geofenceId}" → CheckInScreen
// =============================================================================

object Routes {
    const val LOGIN       = "login"
    const val DASHBOARD   = "dashboard"
    const val BG_LOCATION = "bg_location/{geofenceId}"
    const val CHECK_IN    = "checkin/{geofenceId}"

    fun bgLocation(geofenceId: String) = "bg_location/$geofenceId"
    fun checkIn(geofenceId: String)    = "checkin/$geofenceId"
}

// The geofence UUID from your DB — the user set this already.
const val DEFAULT_GEOFENCE_ID = "f605dd36-8efc-41ae-b0a4-1699d79c810b"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TruPresenceTheme {
                TruPresenceNavHost()
            }
        }
    }
}

@Composable
fun TruPresenceNavHost() {
    val navController = rememberNavController()
    val authViewModel: AuthViewModel = viewModel()

    val session by TokenStore.sessionFlow(navController.context)
        .collectAsStateWithLifecycle(initialValue = null)

    val startDestination = when {
        session == null      -> null
        session!!.isLoggedIn -> Routes.DASHBOARD
        else                 -> Routes.LOGIN
    } ?: return

    LaunchedEffect(Unit) {
        TokenStore.sessionExpiredEvent.collect {
            authViewModel.logout()
            navController.navigate(Routes.LOGIN) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    NavHost(navController = navController, startDestination = startDestination) {

        // ── Login ──────────────────────────────────────────────────────────
        composable(Routes.LOGIN) {
            LoginScreen(
                onLoginSuccess = {
                    navController.navigate(Routes.DASHBOARD) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                },
                viewModel = authViewModel
            )
        }

        // ── Dashboard ──────────────────────────────────────────────────────
        composable(Routes.DASHBOARD) {
            DashboardScreen(
                userName = session?.name ?: "User",
                onStartCheckIn = { selectedGeofenceId ->
                    // Route through the background location gate first with the selected ID.
                    navController.navigate(Routes.bgLocation(selectedGeofenceId))
                },
                onLogout = {
                    authViewModel.logout()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        // ── Background Location Gate ───────────────────────────────────────
        // Shows a rationale screen on Android 10+ if background location
        // hasn't been granted yet, then proceeds to CheckInScreen.
        // If already granted (or user skips), jumps directly to CheckInScreen.
        composable(
            route      = Routes.BG_LOCATION,
            arguments  = listOf(navArgument("geofenceId") { type = NavType.StringType })
        ) { backStackEntry ->
            val geofenceId = backStackEntry.arguments
                ?.getString("geofenceId") ?: DEFAULT_GEOFENCE_ID

            BackgroundLocationGate(
                // Called when granted or skipped — navigate forward.
                onProceed = {
                    navController.navigate(Routes.checkIn(geofenceId)) {
                        // Pop the gate so Back goes to Dashboard, not back to gate.
                        popUpTo(Routes.BG_LOCATION) { inclusive = true }
                    }
                }
            ) {
                // Background location already granted — go straight to CheckIn.
                // LaunchedEffect so we don't navigate during composition.
                LaunchedEffect(Unit) {
                    navController.navigate(Routes.checkIn(geofenceId)) {
                        popUpTo(Routes.BG_LOCATION) { inclusive = true }
                    }
                }
            }
        }

        // ── Check-In ───────────────────────────────────────────────────────
        composable(
            route     = Routes.CHECK_IN,
            arguments = listOf(navArgument("geofenceId") { type = NavType.StringType })
        ) { backStackEntry ->
            val geofenceId = backStackEntry.arguments
                ?.getString("geofenceId") ?: DEFAULT_GEOFENCE_ID
            CheckInScreen(
                geofenceId = geofenceId,
                onDismiss  = { navController.popBackStack() }
            )
        }
    }
}