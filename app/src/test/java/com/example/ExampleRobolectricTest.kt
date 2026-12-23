package com.example

import android.content.Context
import android.content.pm.PackageManager
import com.example.core.qa.SecurityPolicyAuditor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun appName_isOgShare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("OG Share", context.getString(R.string.app_name))
    }

    @Test
    fun manifest_declaresZeroForbiddenPermissions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val declared = pkgInfo.requestedPermissions?.toList().orEmpty()
        val forbidden = SecurityPolicyAuditor.findForbiddenPermissions(declared)
        assertEquals("Forbidden broad permissions declared: $forbidden", emptyList<String>(), forbidden)
    }

    @Test
    fun mainNavigation_switchesAcrossAllFiveDestinations() {
        composeTestRule.setContent {
            OgShareApp()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("discover_scan_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasTestTag("nearby_avatar_section"))
        composeTestRule.onNodeWithTag("nearby_avatar_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasTestTag("tapconnect_card"))
        composeTestRule.onNodeWithTag("tapconnect_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasTestTag("og_gravity_pad"))
        composeTestRule.onNodeWithTag("og_gravity_pad").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasAnyDescendant(hasTestTag("nearby_radar_view")))
        composeTestRule.onNodeWithTag("nearby_radar_view").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasAnyDescendant(hasTestTag("discover_visibility_switch")))
        composeTestRule.onNodeWithTag("discover_visibility_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_list")
            .performScrollToNode(hasTestTag("discover_manual_btn"))
        composeTestRule.onNodeWithTag("discover_manual_btn").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_library").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("library_storage_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lib_tab_photos").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("lib_tab_videos").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("library_search_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("library_sort_btn").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_transfers").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("island_transfer").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("telemetry_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("telemetry_mode_detailed").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("telemetry_mode_advanced").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("transfers_list")
            .performScrollToNode(hasTestTag("transfers_plan_file_btn"))
        composeTestRule.onNodeWithTag("transfers_plan_file_btn").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_sharing").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sharing_create_room_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("transport_mode_card"))
        composeTestRule.onNodeWithTag("transport_mode_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("qr_turbo_create_btn"))
        composeTestRule.onNodeWithTag("qr_turbo_create_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("edgedrop_section"))
        composeTestRule.onNodeWithTag("edgedrop_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edgedrop_autodetect_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("edgedrop_autodetect_pad").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("edgedrop_dir_computer_to_phone").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("edgedrop_zone_right").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("desktop_bridge_section"))
        composeTestRule.onNodeWithTag("desktop_bridge_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("web_bridge_create_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("continuity_section"))
        composeTestRule.onNodeWithTag("continuity_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continuity_clipboard_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("handoff_prepare_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("sharing_list")
            .performScrollToNode(hasTestTag("online_mode_section"))
        composeTestRule.onNodeWithTag("online_mode_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("online_mode_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("online_check_backend_btn").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Appearance").assertIsDisplayed()
        composeTestRule.onNodeWithTag("accent_cyan_core").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("toggle_high_contrast").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("security_identity_card"))
        composeTestRule.onNodeWithTag("security_identity_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("security_self_check_btn"))
        composeTestRule.onNodeWithTag("security_self_check_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("ecosystem_section"))
        composeTestRule.onNodeWithTag("ecosystem_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ecosystem_remote_access_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ecosystem_smart_consent_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("animations_section"))
        composeTestRule.onNodeWithTag("animations_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("qa_readiness_section"))
        composeTestRule.onNodeWithTag("qa_readiness_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("release_centre_section"))
        composeTestRule.onNodeWithTag("release_centre_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("sharing_interactions_section"))
        composeTestRule.onNodeWithTag("sharing_interactions_section").assertIsDisplayed()
    }
}
