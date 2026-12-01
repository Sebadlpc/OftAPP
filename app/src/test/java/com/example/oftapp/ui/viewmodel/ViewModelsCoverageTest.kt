package com.example.oftapp.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.oftapp.data.local.entity.ConsultaEntity
import com.example.oftapp.data.local.entity.DocumentoEntity
import com.example.oftapp.data.local.entity.ExamEntity
import com.example.oftapp.data.local.security.EncryptedSessionManager
import com.example.oftapp.data.remote.InsforgeClientProvider
import com.example.oftapp.data.remote.NetworkResult
import com.example.oftapp.data.remote.dto.FhirBundleDto
import com.example.oftapp.data.remote.dto.FhirCodeableConceptDto
import com.example.oftapp.data.remote.dto.FhirCodingDto
import com.example.oftapp.data.remote.dto.FhirEntryDto
import com.example.oftapp.data.remote.dto.FhirQuantityDto
import com.example.oftapp.data.remote.dto.FhirResourceDto
import com.example.oftapp.data.repository.OftAppRepository
import dev.insforge.InsforgeClient
import dev.insforge.auth.Auth
import dev.insforge.auth.auth
import dev.insforge.auth.models.SignInResponse
import dev.insforge.auth.models.User
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsCoverageTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private lateinit var repository: OftAppRepository
    private lateinit var sessionManager: EncryptedSessionManager

    private val isOnlineFlow = MutableStateFlow(true)
    private val pendingSyncCountFlow = MutableStateFlow(0)
    private val allExamsFlow = MutableStateFlow<List<ExamEntity>>(emptyList())

    @Before
    fun setUp() {
        repository = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)

        every { repository.isOnline } returns isOnlineFlow
        every { repository.getPendingExamsCount() } returns pendingSyncCountFlow
        every { repository.getAllExams() } returns allExamsFlow
        coEvery { repository.seedDatabaseIfNeeded() } returns Unit
        coEvery { repository.fetchFhirObservations() } returns NetworkResult.Success(FhirBundleDto())
    }

    private fun createExam(
        id: String = "EX-1",
        patientName: String = "Juan Pérez",
        examType: String = "OCT Retinal",
        eye: String = "OD",
        status: String = "Pendiente",
        branch: String = "Sucursal Central",
        doctorName: String = "Dra. Carla Ruiz"
    ): ExamEntity {
        return ExamEntity(
            id = id,
            consultaId = "con-$id",
            patientName = patientName,
            examType = examType,
            eye = eye,
            date = Date(1700000000000L),
            status = status,
            branch = branch,
            doctorName = doctorName,
            notes = "Notas clínicas"
        )
    }

    // =========================================================================
    // 1. LoginViewModel (local, roles, sessionManager, Insforge éxito/fallback/errores)
    // =========================================================================

    @Test
    fun loginViewModel_roleSelectionSessionManagerAndAllLocalRoles() = runTest {
        val viewModel = LoginViewModel(repository)
        viewModel.setSessionManager(sessionManager)

        viewModel.onRoleSelect("Médico Oftalmólogo")
        assertEquals("Médico Oftalmólogo", viewModel.uiState.value.selectedRole)
        assertNull(viewModel.sessionToken)

        // Probar los 4 roles con correos y contraseñas alternativas ("OftApp2026!" y "1234")
        val cases = listOf(
            Triple("tecnologo@oftapp.cl", "OftApp2026!", "TECNOLOGO"),
            Triple("Tecnólogo", "1234", "TECNOLOGO"),
            Triple("medico@oftapp.cl", "OftApp2026!", "MEDICO"),
            Triple("admin@oftapp.cl", "OftApp2026!", "ADMIN"),
            Triple("paciente@oftapp.cl", "1234", "PACIENTE"),
            Triple("Juan Pérez", "1234", "PACIENTE"),
            Triple("Juan", "OftApp2026!", "PACIENTE")
        )

        for ((email, password, expectedRoleCode) in cases) {
            viewModel.onEmailChange(email)
            viewModel.login(password)
            advanceUntilIdle()

            assertTrue("Debe autenticar para $email", viewModel.uiState.value.isAuthenticated)
            assertEquals(expectedRoleCode, viewModel.uiState.value.userRole)
            assertEquals("demo-local-token", viewModel.sessionToken)
        }

        verify(atLeast = cases.size) {
            sessionManager.saveSession(any(), any(), any(), any(), any())
        }

        viewModel.logout()
        verify(exactly = 1) { sessionManager.clearSession() }
        assertFalse(viewModel.uiState.value.isAuthenticated)
        assertNull(viewModel.sessionToken)
    }

    @Test
    fun loginViewModel_loginWithInsforge_successResolvesAllRolesTokensAndSession() = runTest {
        val mockClient = mockk<InsforgeClient>()
        val mockAuth = mockk<Auth>()

        mockkObject(InsforgeClientProvider)
        mockkStatic("dev.insforge.auth.AuthKt")
        try {
            every { InsforgeClientProvider.client } returns mockClient
            every { mockClient.auth } returns mockAuth

            val viewModel = LoginViewModel(repository, sessionManager)

            // Caso 1: MEDICO con accessToken y nombre desde profile
            val medicoUser = mockk<User>(relaxed = true)
            every { medicoUser.profile } returns mapOf("role" to "MEDICO", "name" to "Dra. Nube")
            every { medicoUser.metadata } returns null
            every { medicoUser.name } returns null
            val medicoResponse = mockk<SignInResponse>(relaxed = true)
            every { medicoResponse.user } returns medicoUser
            every { medicoResponse.accessToken } returns "access-jwt-1"
            every { medicoResponse.refreshToken } returns null
            coEvery { mockAuth.signIn(email = "doctor@clinica.cl", password = "pwd") } returns medicoResponse

            viewModel.onEmailChange("doctor@clinica.cl")
            viewModel.onPasswordChange("pwd")
            viewModel.loginWithInsforge()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isAuthenticated)
            assertEquals("MEDICO", viewModel.uiState.value.userRole)
            assertEquals("Médico Oftalmólogo", viewModel.uiState.value.selectedRole)
            assertEquals("Dra. Nube", viewModel.uiState.value.userName)
            assertEquals("access-jwt-1", viewModel.sessionToken)

            // Caso 2: ADMIN usando metadata["role"] y nombre en blanco -> fallback Carlos Vega
            val adminUser = mockk<User>(relaxed = true)
            every { adminUser.profile } returns null
            every { adminUser.metadata } returns mapOf("role" to "ADMIN")
            every { adminUser.name } returns "   "
            val adminResponse = mockk<SignInResponse>(relaxed = true)
            every { adminResponse.user } returns adminUser
            every { adminResponse.accessToken } returns "access-jwt-2"
            every { adminResponse.refreshToken } returns "refresh-jwt-2"
            coEvery { mockAuth.signIn(email = "admin@clinica.cl", password = "pwd") } returns adminResponse

            viewModel.onEmailChange("admin@clinica.cl")
            viewModel.onPasswordChange("pwd")
            viewModel.loginWithInsforge()
            advanceUntilIdle()

            assertEquals("ADMIN", viewModel.uiState.value.userRole)
            assertEquals("Personal Administrativo", viewModel.uiState.value.selectedRole)
            assertEquals("Carlos Vega", viewModel.uiState.value.userName)
            assertEquals("access-jwt-2", viewModel.sessionToken)

            // Caso 3: PACIENTE por email sin cloudRole
            val pacienteUser = mockk<User>(relaxed = true)
            every { pacienteUser.profile } returns null
            every { pacienteUser.metadata } returns null
            every { pacienteUser.name } returns null
            val pacienteResponse = mockk<SignInResponse>(relaxed = true)
            every { pacienteResponse.user } returns pacienteUser
            every { pacienteResponse.accessToken } returns "access-jwt-3"
            every { pacienteResponse.refreshToken } returns null
            coEvery { mockAuth.signIn(email = "paciente@clinica.cl", password = "pwd") } returns pacienteResponse

            viewModel.onEmailChange("paciente@clinica.cl")
            viewModel.onPasswordChange("pwd")
            viewModel.loginWithInsforge()
            advanceUntilIdle()

            assertEquals("PACIENTE", viewModel.uiState.value.userRole)
            assertEquals("Paciente", viewModel.uiState.value.selectedRole)
            assertEquals("Juan Pérez", viewModel.uiState.value.userName)
            assertEquals("access-jwt-3", viewModel.sessionToken)

            // Caso 4: TECNOLOGO por default cuando rol/email no coincide con ninguno específico
            val techUser = mockk<User>(relaxed = true)
            every { techUser.profile } returns mapOf("role" to "OTRO")
            every { techUser.metadata } returns null
            every { techUser.name } returns "Lic. Sofía"
            val techResponse = mockk<SignInResponse>(relaxed = true)
            every { techResponse.user } returns techUser
            every { techResponse.accessToken } returns "tok-tech"
            coEvery { mockAuth.signIn(email = "sofia@clinica.cl", password = "pwd") } returns techResponse

            viewModel.onEmailChange("sofia@clinica.cl")
            viewModel.onPasswordChange("pwd")
            viewModel.loginWithInsforge()
            advanceUntilIdle()

            assertEquals("TECNOLOGO", viewModel.uiState.value.userRole)
            assertEquals("Tecnólogo Médico", viewModel.uiState.value.selectedRole)
            assertEquals("Lic. Sofía", viewModel.uiState.value.userName)

            verify(exactly = 4) { sessionManager.saveSession(any(), any(), any(), any(), any()) }
        } finally {
            unmockkStatic("dev.insforge.auth.AuthKt")
            unmockkObject(InsforgeClientProvider)
        }
    }

    @Test
    fun loginViewModel_loginWithInsforge_exceptionFallbackAndErrorMessages() = runTest {
        val mockClient = mockk<InsforgeClient>()
        val mockAuth = mockk<Auth>()

        mockkObject(InsforgeClientProvider)
        mockkStatic("dev.insforge.auth.AuthKt")
        try {
            every { InsforgeClientProvider.client } returns mockClient
            every { mockClient.auth } returns mockAuth

            val viewModel = LoginViewModel(repository, sessionManager)

            // Fallback offline/local exitoso para los 4 roles cuando Insforge falla
            coEvery { mockAuth.signIn(any(), any()) } throws RuntimeException("Network down")

            val fallbackCases = listOf(
                Triple("tecnologo@oftapp.cl", "OftApp2026!", "TECNOLOGO"),
                Triple("medico@oftapp.cl", "1234", "MEDICO"),
                Triple("admin@oftapp.cl", "1234", "ADMIN"),
                Triple("paciente@oftapp.cl", "OftApp2026!", "PACIENTE")
            )
            for ((email, password, roleCode) in fallbackCases) {
                viewModel.onEmailChange(email)
                viewModel.onPasswordChange(password)
                viewModel.loginWithInsforge()
                advanceUntilIdle()

                assertTrue(viewModel.uiState.value.isAuthenticated)
                assertEquals(roleCode, viewModel.uiState.value.userRole)
                assertFalse(viewModel.uiState.value.isLoading)
            }

            // Errores específicos cuando las credenciales no aplican a fallback local
            val errorScenarios = listOf(
                RuntimeException("HTTP 503 Service Unavailable") to "Servicio Insforge no disponible (503). Verifique el estado del backend.",
                RuntimeException("Unable to resolve host insforge.app") to "Sin conexión a internet hacia Insforge. Verifique su red.",
                RuntimeException("Email verification required") to "El correo no ha sido verificado. Confírmalo en tu bandeja de entrada o desactiva 'Confirm email' en la consola de Insforge.",
                RuntimeException("email not confirmed") to "El correo no ha sido verificado. Confírmalo en tu bandeja de entrada o desactiva 'Confirm email' en la consola de Insforge.",
                RuntimeException("Invalid login credentials") to "Invalid login credentials",
                RuntimeException() to "Credenciales incorrectas o error en Insforge."
            )

            for ((exception, expectedMsg) in errorScenarios) {
                coEvery { mockAuth.signIn(any(), any()) } throws exception
                viewModel.onEmailChange("desconocido@clinica.cl")
                viewModel.onPasswordChange("claveMala")
                viewModel.loginWithInsforge()
                advanceUntilIdle()

                assertFalse(viewModel.uiState.value.isAuthenticated)
                assertFalse(viewModel.uiState.value.isLoading)
                assertEquals(expectedMsg, viewModel.uiState.value.errorMessage)
            }
        } finally {
            unmockkStatic("dev.insforge.auth.AuthKt")
            unmockkObject(InsforgeClientProvider)
        }
    }

    // =========================================================================
    // 2. DashboardViewModel (métricas, conectividad, sincronización manual, FHIR)
    // =========================================================================

    @Test
    fun dashboardViewModel_tracksMetricsConnectivityPendingSyncAndManualSyncStates() = runTest {
        allExamsFlow.value = listOf(
            createExam(id = "1", status = "Pendiente"),
            createExam(id = "2", status = "En Proceso"),
            createExam(id = "3", status = "Validado"),
            createExam(id = "4", status = "Completado"),
            createExam(id = "5", status = "Pendiente"),
            createExam(id = "6", status = "Validado")
        )
        isOnlineFlow.value = false
        pendingSyncCountFlow.value = 3

        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        val initialState = viewModel.uiState.value
        assertEquals(6, initialState.totalCount)
        assertEquals(3, initialState.pendingCount)
        assertEquals(3, initialState.validatedCount)
        assertEquals(5, initialState.recentExams.size)
        assertFalse(initialState.isOnline)
        assertEquals(3, initialState.pendingSyncCount)

        // Cambio reactivo a online
        isOnlineFlow.value = true
        pendingSyncCountFlow.value = 0
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isOnline)
        assertEquals(0, viewModel.uiState.value.pendingSyncCount)

        // Sincronización manual exitosa (> 0)
        coEvery { repository.synchronizePendingExams() } returns NetworkResult.Success(3)
        viewModel.syncPendingExams()
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isSyncing)
        assertEquals("3 exámenes sincronizados correctamente", viewModel.uiState.value.syncMessage)

        // Limpiar mensaje Snackbar
        viewModel.clearSyncMessage()
        assertNull(viewModel.uiState.value.syncMessage)

        // Sincronización manual exitosa (0 al día)
        coEvery { repository.synchronizePendingExams() } returns NetworkResult.Success(0)
        viewModel.syncPendingExams()
        advanceUntilIdle()
        assertEquals("0 exámenes sincronizados correctamente (al día)", viewModel.uiState.value.syncMessage)

        // Sincronización manual con error de red
        coEvery { repository.synchronizePendingExams() } returns NetworkResult.Error("No se pudo conectar")
        viewModel.syncPendingExams()
        advanceUntilIdle()
        assertEquals("No se pudo conectar", viewModel.uiState.value.syncMessage)

        // Sincronización manual con estado Loading
        coEvery { repository.synchronizePendingExams() } returns NetworkResult.Loading
        viewModel.syncPendingExams()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.syncMessage)

        // Guardia contra re-entrada mientras isSyncing == true
        val deferred = CompletableDeferred<NetworkResult<Int>>()
        coEvery { repository.synchronizePendingExams() } coAnswers { deferred.await() }
        viewModel.syncPendingExams()
        testScheduler.runCurrent()
        assertTrue(viewModel.uiState.value.isSyncing)

        // Segunda llamada mientras está sincronizando debe ignorarse
        viewModel.syncPendingExams()
        deferred.complete(NetworkResult.Success(1))
        advanceUntilIdle()
        assertEquals("1 exámenes sincronizados correctamente", viewModel.uiState.value.syncMessage)
    }

    @Test
    fun dashboardViewModel_loadsFhirObservationsSuccessErrorAndLoading() = runTest {
        val fhirBundle = FhirBundleDto(
            resourceType = "Bundle",
            total = 6,
            entry = listOf(
                // Entrada sin resource -> ignorada
                FhirEntryDto(fullUrl = "empty", resource = null),
                // Recurso con code.text, valueQuantity y fecha
                FhirEntryDto(
                    resource = FhirResourceDto(
                        id = "obs-1",
                        status = "final",
                        code = FhirCodeableConceptDto(text = "Presión Intraocular"),
                        valueQuantity = FhirQuantityDto(value = 14.5, unit = "mmHg"),
                        effectiveDateTime = "2026-11-10T10:00:00Z"
                    )
                ),
                // Recurso con coding.display, valueString, sin id ni fecha ni status
                FhirEntryDto(
                    resource = FhirResourceDto(
                        id = null,
                        status = null,
                        code = FhirCodeableConceptDto(
                            text = null,
                            coding = listOf(FhirCodingDto(display = "Agudeza Visual"))
                        ),
                        valueString = "20/20",
                        effectiveDateTime = null
                    )
                ),
                // Recurso con todos los campos nulos -> fallbacks por defecto
                FhirEntryDto(
                    resource = FhirResourceDto(
                        id = "obs-3",
                        status = "preliminary",
                        code = null,
                        valueQuantity = null,
                        valueString = "   "
                    )
                ),
                // Recurso con valueQuantity con value y unit nulos
                FhirEntryDto(
                    resource = FhirResourceDto(
                        id = "obs-4",
                        status = "final",
                        code = FhirCodeableConceptDto(text = "OCT"),
                        valueQuantity = FhirQuantityDto(value = null, unit = null),
                        effectiveDateTime = "2026-11-11"
                    )
                ),
                // Quinto recurso válido (debe cortarse con take(4))
                FhirEntryDto(
                    resource = FhirResourceDto(
                        id = "obs-5",
                        status = "final",
                        code = FhirCodeableConceptDto(text = "Extra")
                    )
                )
            )
        )
        coEvery { repository.fetchFhirObservations() } returns NetworkResult.Success(fhirBundle)

        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.fhirLoading)
        assertNull(state.fhirError)
        assertEquals(4, state.fhirObservations.size)

        assertEquals("obs-1", state.fhirObservations[0].id)
        assertEquals("Presión Intraocular", state.fhirObservations[0].title)
        assertEquals("14.5 mmHg", state.fhirObservations[0].value)
        assertEquals("2026-11-10", state.fhirObservations[0].date)
        assertEquals("FINAL", state.fhirObservations[0].status)

        assertEquals("Agudeza Visual", state.fhirObservations[1].title)
        assertEquals("20/20", state.fhirObservations[1].value)
        assertEquals("Reciente", state.fhirObservations[1].date)
        assertEquals("FINAL", state.fhirObservations[1].status)

        assertEquals("Observación Médica General", state.fhirObservations[2].title)
        assertEquals("Parámetro registrado", state.fhirObservations[2].value)
        assertEquals("PRELIMINARY", state.fhirObservations[2].status)

        // Error en HAPI FHIR
        coEvery { repository.fetchFhirObservations() } returns NetworkResult.Error("Error en HL7 FHIR: HTTP 503")
        viewModel.loadFhirObservations()
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.fhirLoading)
        assertEquals("Error en HL7 FHIR: HTTP 503", viewModel.uiState.value.fhirError)

        // Estado Loading en HAPI FHIR
        coEvery { repository.fetchFhirObservations() } returns NetworkResult.Loading
        viewModel.loadFhirObservations()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.fhirLoading)
    }

    // =========================================================================
    // 3. RegistroAtencionViewModel (validaciones, adjuntos, errores, resetState)
    // =========================================================================

    @Test
    fun registroAtencionViewModel_validatesFieldsHandlesAttachmentsErrorsAndReset() = runTest {
        val viewModel = RegistroAtencionViewModel(repository)

        // Validaciones secuenciales
        viewModel.registrarAtencion()
        assertEquals("El ID del paciente es obligatorio", viewModel.uiState.value.errorMessage)

        viewModel.onPatientIdChange("12.345.678-9")
        viewModel.registrarAtencion()
        assertEquals("Debe seleccionar una sede", viewModel.uiState.value.errorMessage)

        viewModel.onBranchChange("Sucursal Central")
        viewModel.registrarAtencion()
        assertEquals("Debe seleccionar el tipo de examen", viewModel.uiState.value.errorMessage)

        viewModel.onExamTypeChange("OCT Macular")
        viewModel.registrarAtencion()
        assertEquals("Debe seleccionar el ojo evaluado", viewModel.uiState.value.errorMessage)

        // Guardado exitoso usando notes del uiState y fileUri sin fileName (usa "documento_adjunto.pdf")
        val mockUri = mockk<Uri>()
        viewModel.onEyeChange("OI")
        viewModel.onNotesChange("Notas desde el formulario")
        viewModel.onFileSelected(uri = mockUri, fileName = null)

        val docSlot = slot<DocumentoEntity>()
        coEvery { repository.insertConsulta(any()) } returns Unit
        coEvery { repository.insertExam(any()) } returns Unit
        coEvery { repository.insertDocumento(capture(docSlot)) } returns Unit

        viewModel.registrarAtencion()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isSuccess)
        assertFalse(viewModel.uiState.value.isSaving)
        assertNotNull(viewModel.uiState.value.createdExamId)
        assertEquals("documento_adjunto.pdf", docSlot.captured.fileName)
        assertEquals(mockUri, docSlot.captured.fileUri)

        // Reset del estado del formulario
        viewModel.resetState()
        assertEquals(RegistroUiState(), viewModel.uiState.value)

        // Error con mensaje nulo del repositorio -> fallback "Error al registrar la atención"
        coEvery { repository.insertConsulta(any<ConsultaEntity>()) } throws RuntimeException()
        viewModel.onPatientIdChange("PAC-2")
        viewModel.onBranchChange("Sede Sur")
        viewModel.onExamTypeChange("Tonometría")
        viewModel.onEyeChange("AO")
        viewModel.registrarAtencion(doctorName = "Dr. Silva", notes = "Nota directa")
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSuccess)
        assertEquals("Error al registrar la atención", viewModel.uiState.value.errorMessage)

        // Error con mensaje explícito del repositorio
        coEvery { repository.insertConsulta(any<ConsultaEntity>()) } throws IllegalStateException("Fallo SQLite")
        viewModel.registrarAtencion()
        advanceUntilIdle()
        assertEquals("Fallo SQLite", viewModel.uiState.value.errorMessage)
    }

    // =========================================================================
    // 4. ListadoBusquedaViewModel (todos los filtros y privacidad por rol)
    // =========================================================================

    @Test
    fun listadoBusquedaViewModel_filtersByAllPendingValidatedCustomAndRole() = runTest {
        val sampleExams = listOf(
            createExam(id = "1", patientName = "Juan Pérez", examType = "OCT", status = "Pendiente", branch = "Sede Norte"),
            createExam(id = "2", patientName = "María López", examType = "Tonometría", status = "En Proceso", branch = "Sede Sur"),
            createExam(id = "3", patientName = "Carlos Gómez", examType = "Campimetría", status = "Validado", branch = "Sede Central"),
            createExam(id = "4", patientName = "Ana Martínez", examType = "Fundoscopía", status = "Completado", branch = "Sede Las Condes")
        )
        every { repository.searchExams(any()) } answers {
            val q = firstArg<String>()
            flowOf(
                if (q.isBlank()) sampleExams
                else sampleExams.filter {
                    it.patientName.contains(q, true) || it.examType.contains(q, true)
                }
            )
        }

        val viewModel = ListadoBusquedaViewModel(repository)
        val collector = backgroundScope.launch { viewModel.uiState.collect {} }

        // Todos
        advanceUntilIdle()
        assertEquals(4, viewModel.uiState.value.exams.size)

        // Filtro en blanco actúa como Todos
        viewModel.onFilterSelect("")
        advanceUntilIdle()
        assertEquals(4, viewModel.uiState.value.exams.size)

        // Pendientes (incluye Pendiente y En Proceso)
        viewModel.onFilterSelect("Pendientes")
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.exams.size)

        // Validados (incluye Validado y Completado)
        viewModel.onFilterSelect("Validados")
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.exams.size)

        // Filtro personalizado por sucursal
        viewModel.onFilterSelect("Las Condes")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.exams.size)
        assertEquals("Ana Martínez", viewModel.uiState.value.exams.first().patientName)

        // Filtro personalizado por estado exacto
        viewModel.onFilterSelect("En Proceso")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.exams.size)

        // Búsqueda por texto + rol Paciente
        viewModel.onFilterSelect("Todos")
        viewModel.setUserRole("Paciente", "Juan Pérez")
        viewModel.onSearchQueryChange("Juan")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.exams.size)
        assertEquals("Juan Pérez", viewModel.uiState.value.exams.first().patientName)

        collector.cancel()
    }

    // =========================================================================
    // 5. HistorialClinicoViewModel (lazy loading, selectPatient, búsqueda y rol Paciente)
    // =========================================================================

    @Test
    fun historialClinicoViewModel_coversPaginationSearchPatientSelectionAndRoleGuards() = runTest {
        val juanExams = (1..7).map { i -> createExam(id = "J-$i", patientName = "Juan Pérez", examType = "OCT $i") }
        val mariaExams = listOf(createExam(id = "M-1", patientName = "María López", examType = "Tonometría"))
        allExamsFlow.value = juanExams + mariaExams
        every { repository.getExamsByPatient("Juan Pérez") } returns flowOf(juanExams)
        every { repository.getExamsByPatient("María López") } returns flowOf(mariaExams)

        val viewModel = HistorialClinicoViewModel(repository)
        advanceUntilIdle()

        // Primer bloque de 5 para el paciente por defecto (Juan Pérez)
        assertEquals(5, viewModel.uiState.value.patientExams.size)
        assertEquals(7, viewModel.uiState.value.totalExamsCount)
        assertTrue(viewModel.uiState.value.hasMoreItems)

        // Cargar siguiente bloque (Lazy Loading)
        viewModel.loadNextBlock()
        // Llamada redundante mientras isLoadingMore == true debe ignorarse
        testScheduler.runCurrent()
        viewModel.loadNextBlock()
        advanceTimeBy(200)
        advanceUntilIdle()

        assertEquals(7, viewModel.uiState.value.patientExams.size)
        assertFalse(viewModel.uiState.value.hasMoreItems)

        // Llamada con hasMoreItems == false debe ignorarse
        viewModel.loadNextBlock()
        advanceUntilIdle()
        assertEquals(7, viewModel.uiState.value.patientExams.size)

        // selectPatient vacío -> muestra todos los exámenes paginados
        viewModel.selectPatient("")
        advanceUntilIdle()
        assertEquals(8, viewModel.uiState.value.totalExamsCount)
        assertEquals(5, viewModel.uiState.value.patientExams.size)

        // selectPatient específico -> consulta getExamsByPatient
        viewModel.selectPatient("María López")
        advanceUntilIdle()
        assertEquals("María López", viewModel.uiState.value.selectedPatient)
        assertEquals(1, viewModel.uiState.value.patientExams.size)

        // Cambio a rol staff (rama else en setUserRole) y búsqueda por texto
        viewModel.setUserRole("Médico Oftalmólogo")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isRestrictedToPatient)

        viewModel.onSearchQueryChange("María")
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.patientExams.size)

        viewModel.onSearchQueryChange("")
        advanceUntilIdle()
        assertEquals(8, viewModel.uiState.value.totalExamsCount)

        // Rol Paciente bloquea búsquedas externas y fuerza su propio historial
        viewModel.setUserRole("Paciente", "Juan Pérez")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isRestrictedToPatient)
        assertEquals("Juan Pérez", viewModel.uiState.value.selectedPatient)

        viewModel.onSearchQueryChange("María")
        advanceUntilIdle()
        assertEquals("Juan Pérez", viewModel.uiState.value.selectedPatient)

        // loadAllExams con rol Paciente también restringe a sus propios exámenes
        viewModel.loadAllExams()
        advanceUntilIdle()
        assertEquals(7, viewModel.uiState.value.totalExamsCount)
        assertEquals("Juan Pérez", viewModel.uiState.value.selectedPatient)
    }

    @Test
    fun historialClinicoViewModel_handlesEmptyDatabaseGracefully() = runTest {
        allExamsFlow.value = emptyList()
        val viewModel = HistorialClinicoViewModel(repository)
        advanceUntilIdle()

        assertEquals("", viewModel.uiState.value.selectedPatient)
        assertTrue(viewModel.uiState.value.patientExams.isEmpty())
        assertFalse(viewModel.uiState.value.hasMoreItems)
    }

    // =========================================================================
    // 6. DetalleExamenViewModel (sin initialExamId, examen no encontrado, validación)
    // =========================================================================

    @Test
    fun detalleExamenViewModel_handlesNullExamNotFoundReloadAndValidate() = runTest {
        val viewModel = DetalleExamenViewModel(repository, initialExamId = null)

        // validateExam sin examen cargado no debe insertar nada
        viewModel.validateExam()
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.insertExam(any()) }

        // Cargar examen inexistente
        every { repository.getExamById("NO-EXISTE") } returns flowOf(null)
        viewModel.loadExam("NO-EXISTE")
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.exam)
        assertFalse(viewModel.uiState.value.isLoading)

        // Recargar con un examen real y validarlo
        val exam = createExam(id = "EX-77", status = "Pendiente")
        every { repository.getExamById("EX-77") } returns flowOf(exam)
        viewModel.loadExam("EX-77")
        advanceUntilIdle()
        assertEquals(exam, viewModel.uiState.value.exam)

        viewModel.validateExam()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.insertExam(match { it.id == "EX-77" && it.status == "Validado" }) }
    }

    // =========================================================================
    // 7. AppViewModelFactory (creación de los 6 ViewModels + excepción)
    // =========================================================================

    @Test
    fun appViewModelFactory_createsAllSupportedViewModels() {
        val factory = AppViewModelFactory(
            repository = repository,
            examId = "EX-1",
            sessionManager = sessionManager
        )

        assertEquals(DashboardViewModel::class.java, factory.create(DashboardViewModel::class.java)::class.java)
        assertEquals(RegistroAtencionViewModel::class.java, factory.create(RegistroAtencionViewModel::class.java)::class.java)
        assertEquals(ListadoBusquedaViewModel::class.java, factory.create(ListadoBusquedaViewModel::class.java)::class.java)
        assertEquals(DetalleExamenViewModel::class.java, factory.create(DetalleExamenViewModel::class.java)::class.java)
        assertEquals(HistorialClinicoViewModel::class.java, factory.create(HistorialClinicoViewModel::class.java)::class.java)
        assertEquals(LoginViewModel::class.java, factory.create(LoginViewModel::class.java)::class.java)

        // También probar sobrecarga create(modelClass, extras) heredada de ViewModelProvider.Factory
        val viaExtras = factory.create(LoginViewModel::class.java, CreationExtras.Empty)
        assertEquals(LoginViewModel::class.java, viaExtras::class.java)
    }

    @Test(expected = IllegalArgumentException::class)
    fun appViewModelFactory_unknownViewModel_throwsIllegalArgumentException() {
        class UnknownViewModel : ViewModel()
        val factory = AppViewModelFactory(repository)
        factory.create(UnknownViewModel::class.java)
    }
}
