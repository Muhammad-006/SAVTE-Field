package pk.savte.field

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import pk.savte.field.domain.model.Connection
import pk.savte.field.ui.components.ConnectionStrip
import pk.savte.field.ui.components.NumberPlate
import pk.savte.field.ui.components.SignalBar
import pk.savte.field.ui.theme.FieldTheme

class ComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun plateSpeaksItsMismatch() {
        compose.setContent { FieldTheme { NumberPlate("LEB-4B17", expected = "LEB-4817") } }
        compose.onNodeWithContentDescription("one character differs", substring = true).assertIsDisplayed()
    }

    @Test fun missingSignalIsNotShownAsZero() {
        compose.setContent { FieldTheme { SignalBar("Number plate", null, missing = "Not read") } }
        compose.onNodeWithContentDescription("Number plate: Not read").assertExists()
    }

    @Test fun offlineStripCountsWaitingChangesAndRetries() {
        var retries = 0
        compose.setContent { FieldTheme { ConnectionStrip(Connection.Offline(0, ""), waiting = 2, onRetry = { retries++ }, onSignIn = {}) } }
        compose.onNodeWithText("2 changes will be sent", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try now").performClick()
        assertEquals(1, retries)
    }
}
