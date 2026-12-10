package kg.euromashina.mobile

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import kg.euromashina.mobile.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionAccessTest {
    @get:Rule val compose = createComposeRule()

    @Test fun enteringProgrammerNameAloneDoesNotRevealAddress() {
        var state by mutableStateOf(AppState(settings = ConnectionSettings("https://example.test/base/")))
        var requested = false
        compose.setContent { MaterialTheme {
            LoginScreen(state, { _, _, _ -> }, {}, { _, _ -> requested = true },
                { state = state.copy(connectionEditorAuthorized = false) })
        } }
        compose.onNodeWithText("Адрес базы").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("Логин 1С")).performTextReplacement("Программист")
        compose.onNodeWithText("Адрес базы").assertDoesNotExist()
        compose.onNodeWithText("Настроить адрес базы").performClick()
        compose.runOnIdle { assertTrue(requested) }
        compose.onNodeWithText("Адрес базы").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(connectionEditorAuthorized = true) }
        compose.onNodeWithText("Адрес базы").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Логин 1С")).performTextReplacement("Менеджер")
        compose.onNodeWithText("Адрес базы").assertDoesNotExist()
    }

    @Test fun ordinaryLoginCannotOverrideServerEvenByCallingViewModelDirectly() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        var calls = 0
        val model = AppViewModel(application) { _, _ -> calls++; error("Network should not be reached") }
        model.login("https://another.test/base/", "Менеджер", "test")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, calls)
        assertFalse(model.state.value.loggedIn)
        model.checkConnection()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, calls)
        assertFalse(model.state.value.canManageConnection)
    }

    @Test fun settingsUnlockRequiresSuccessfulOneCAuthentication() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val metadata = javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use { it.readText() }
        val model = AppViewModel(application) { settings, password ->
            ODataClient(settings, password, true, ODataTransport { uri, auth, _ ->
                when {
                    uri.path.endsWith("\$metadata") -> ODataResponse(200, metadata)
                    auth == null || password != "test-correct" -> ODataResponse(401, "")
                    else -> ODataResponse(200, """{"value":[]}""")
                }
            })
        }
        fun await() {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (model.state.value.busy && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertFalse(model.state.value.busy)
        }
        model.authorizeConnectionSettings("Программист", "wrong"); await()
        assertFalse(model.state.value.connectionEditorAuthorized)
        model.authorizeConnectionSettings("Программист", "test-correct"); await()
        assertTrue(model.state.value.connectionEditorAuthorized)
        assertFalse(model.state.value.loggedIn)
        model.lockConnectionSettings()
        assertFalse(model.state.value.connectionEditorAuthorized)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionTabTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyAuthenticatedProgrammerCanSeeConnectionTab() {
        val model = AppViewModel(ApplicationProvider.getApplicationContext<Application>())
        var state by mutableStateOf(AppState(account = AccountIdentity("https://example.test/base/", "Менеджер")))
        compose.setContent { MaterialTheme { WorkspaceScreen(state, model) } }
        compose.onNodeWithText("Подключение", substring = false).assertDoesNotExist()
        compose.onNodeWithText("https://example.test/base/").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(account = AccountIdentity("https://example.test/base/", "Программист")) }
        compose.onNodeWithText("Подключение", substring = false).performClick()
        compose.onNodeWithText("https://example.test/base/").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(account = AccountIdentity("https://example.test/base/", "Менеджер")) }
        compose.onNodeWithText("Подключение", substring = false).assertDoesNotExist()
        compose.onNodeWithText("https://example.test/base/").assertDoesNotExist()
    }
}
