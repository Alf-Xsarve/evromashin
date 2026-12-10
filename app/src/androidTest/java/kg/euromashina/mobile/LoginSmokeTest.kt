package kg.euromashina.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun demoDataIsHiddenAfterLogout() {
        compose.onNodeWithText("Посмотреть учебный режим").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Выйти").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Учебный режим").assertIsDisplayed()
        compose.onNodeWithText("Выйти").performClick()
        compose.onNodeWithText("Вход в 1С").assertIsDisplayed()
        compose.onNodeWithText("Счета на оплату").assertDoesNotExist()
    }

    /** Credentials are supplied at runtime, never compiled into either APK. */
    @Test fun liveLoginAndLogout() {
        val arguments = InstrumentationRegistry.getArguments()
        val username = arguments.getString("loginUser").orEmpty()
        val password = arguments.getString("loginPassword").orEmpty()
        assumeTrue("Live credentials were not supplied", username.isNotBlank())
        val server = arguments.getString("loginServer") ?: "http://rdp.it-help.kg:85/EM/"
        compose.onNode(hasSetTextAction() and hasText("Логин 1С")).performTextReplacement(username)
        compose.onNode(hasSetTextAction() and hasText("Пароль 1С")).performTextReplacement(password)
        if (arguments.containsKey("loginServer")) {
            assumeTrue("Server override requires Programmer", kg.euromashina.mobile.data.isProgrammerName(username))
            compose.onNodeWithText("Настроить адрес базы").performClick()
            compose.waitUntil(90_000) { compose.onAllNodesWithText("Адрес базы").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction() and hasText("Адрес базы")).performTextReplacement(server)
        }
        compose.onNodeWithText("Войти", substring = false).performClick()
        compose.waitUntil(90_000) { compose.onAllNodesWithText("Выйти").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(username).assertIsDisplayed()
        if (kg.euromashina.mobile.data.isProgrammerName(username)) {
            compose.onNodeWithText("Подключение").performClick()
            compose.onNodeWithText("Пользователь: $username").assertIsDisplayed()
        } else compose.onNodeWithText("Подключение").assertDoesNotExist()
        compose.onNodeWithText("Выйти").performClick()
        compose.onNodeWithText("Вход в 1С").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Пароль 1С"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }
}
