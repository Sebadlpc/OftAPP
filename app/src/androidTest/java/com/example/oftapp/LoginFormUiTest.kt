package com.example.oftapp

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.oftapp.ui.screens.LoginScreen
import com.example.oftapp.ui.theme.OftAPPTheme
import com.example.oftapp.ui.viewmodel.LoginViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Prueba instrumentada de interfaz Compose para [LoginScreen].
 *
 * Verifica la validación de campos vacíos, la interacción con los campos etiquetados
 * `testTag("Usuario")` y `testTag("Contraseña")`, y la limpieza reactiva de mensajes de error.
 */
@RunWith(AndroidJUnit4::class)
class LoginFormUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun loginScreen_emptyFieldsShowsError_andTypingInTaggedFieldsClearsError() {
        val viewModel = LoginViewModel()

        composeTestRule.setContent {
            OftAPPTheme {
                LoginScreen(
                    viewModel = viewModel,
                    onLoginSuccess = {}
                )
            }
        }

        // 1. Intentar iniciar sesión con campos vacíos
        composeTestRule.onNodeWithText("Iniciar Sesión").performClick()

        // 2. Verificar que el mensaje de error aparece en pantalla
        composeTestRule
            .onNodeWithText("Por favor, ingrese correo y contraseña")
            .assertIsDisplayed()

        // 3. Interactuar con testTag("Usuario") y testTag("Contraseña")
        composeTestRule
            .onNodeWithTag("Usuario")
            .assertIsDisplayed()
            .performTextInput("medico@oftapp.cl")

        composeTestRule
            .onNodeWithTag("Contraseña")
            .assertIsDisplayed()
            .performTextInput("OftApp2026!")

        // 4. Verificar que el texto fue ingresado y que el error desapareció
        composeTestRule
            .onNodeWithTag("Usuario")
            .assertTextContains("medico@oftapp.cl")

        composeTestRule
            .onNodeWithText("Por favor, ingrese correo y contraseña")
            .assertDoesNotExist()

        assertEquals("medico@oftapp.cl", viewModel.uiState.value.email)
        assertEquals("OftApp2026!", viewModel.uiState.value.password)
    }

    @Test
    fun loginScreen_quickRoleChipPopulatesCredentials() {
        val viewModel = LoginViewModel()

        composeTestRule.setContent {
            OftAPPTheme {
                LoginScreen(
                    viewModel = viewModel,
                    onLoginSuccess = {}
                )
            }
        }

        // Tocar chip de acceso rápido para Médico Oftalmólogo
        composeTestRule.onNodeWithText("Médico Oftalmólogo").performClick()

        composeTestRule
            .onNodeWithTag("Usuario")
            .assertTextContains("medico@oftapp.cl")

        assertEquals("medico@oftapp.cl", viewModel.uiState.value.email)
        assertEquals("OftApp2026!", viewModel.uiState.value.password)
        assertEquals("Médico Oftalmólogo", viewModel.uiState.value.selectedRole)
    }
}
