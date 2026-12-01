package com.example.oftapp.data.repository

import android.content.Context
import android.net.Uri
import com.example.oftapp.data.local.AppDatabase
import com.example.oftapp.data.local.dao.ConsultaDao
import com.example.oftapp.data.local.dao.DocumentoDao
import com.example.oftapp.data.local.dao.ExamDao
import com.example.oftapp.data.local.dao.PacienteDao
import com.example.oftapp.data.local.entity.ConsultaEntity
import com.example.oftapp.data.local.entity.DocumentoEntity
import com.example.oftapp.data.local.entity.ExamEntity
import com.example.oftapp.data.local.entity.PacienteEntity
import com.example.oftapp.data.local.security.EncryptedSessionManager
import com.example.oftapp.data.remote.HapiFhirApiService
import com.example.oftapp.data.remote.NetworkConnectivityObserver
import com.example.oftapp.data.remote.NetworkResult
import com.example.oftapp.data.remote.SpringBootApiService
import com.example.oftapp.data.remote.dto.ActualizarEstadoDto
import com.example.oftapp.data.remote.dto.ExamenSyncDto
import com.example.oftapp.data.remote.dto.FhirBundleDto
import com.example.oftapp.data.remote.dto.FhirCodeableConceptDto
import com.example.oftapp.data.remote.dto.FhirEntryDto
import com.example.oftapp.data.remote.dto.FhirQuantityDto
import com.example.oftapp.data.remote.dto.FhirResourceDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class OftAppRepositoryImplTest {

    private lateinit var examDao: ExamDao
    private lateinit var pacienteDao: PacienteDao
    private lateinit var consultaDao: ConsultaDao
    private lateinit var documentoDao: DocumentoDao
    private lateinit var springBootApiService: SpringBootApiService
    private lateinit var hapiFhirApiService: HapiFhirApiService
    private lateinit var connectivityObserver: NetworkConnectivityObserver
    private lateinit var sessionManager: EncryptedSessionManager

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        resetSingletonInstance()
        examDao = mockk(relaxed = true)
        pacienteDao = mockk(relaxed = true)
        consultaDao = mockk(relaxed = true)
        documentoDao = mockk(relaxed = true)
        springBootApiService = mockk(relaxed = true)
        hapiFhirApiService = mockk(relaxed = true)
        connectivityObserver = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        resetSingletonInstance()
    }

    private fun resetSingletonInstance() {
        val field = OftAppRepositoryImpl::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        field.set(null, null)
    }

    private fun createRepository(
        springApi: SpringBootApiService? = springBootApiService,
        fhirApi: HapiFhirApiService? = hapiFhirApiService,
        observer: NetworkConnectivityObserver? = connectivityObserver,
        session: EncryptedSessionManager? = sessionManager
    ): OftAppRepositoryImpl {
        return OftAppRepositoryImpl(
            examDao = examDao,
            pacienteDao = pacienteDao,
            consultaDao = consultaDao,
            documentoDao = documentoDao,
            springBootApiService = springApi,
            hapiFhirApiService = fhirApi,
            connectivityObserver = observer,
            sessionManager = session,
            ioDispatcher = testDispatcher
        )
    }

    private fun sampleExam(
        id: String = "EX-001",
        patientName: String = "Juan Pérez",
        examType: String = "OCT Macular",
        eye: String = "Ojo Derecho (OD)",
        status: String = "Pendiente",
        branch: String = "Sucursal Central",
        doctorName: String = "Dra. Carla Ruiz",
        notes: String = "Presión normal",
        fileUri: Uri? = null,
        syncStatus: String = "PENDIENTE",
        remoteId: Long? = null,
        lastSyncedAt: Date? = null
    ): ExamEntity {
        return ExamEntity(
            id = id,
            consultaId = "consulta-1",
            patientName = patientName,
            examType = examType,
            eye = eye,
            date = Date(1700000000000L),
            status = status,
            branch = branch,
            doctorName = doctorName,
            notes = notes,
            fileUri = fileUri,
            syncStatus = syncStatus,
            remoteId = remoteId,
            lastSyncedAt = lastSyncedAt
        )
    }

    // =========================================================================
    // 1. Conectividad y Consultas Reactivas (Flow)
    // =========================================================================

    @Test
    fun isOnline_usesConnectivityObserverWhenProvided() {
        val onlineState = MutableStateFlow(false)
        every { connectivityObserver.isOnline } returns onlineState

        val repository = createRepository(observer = connectivityObserver)
        assertFalse(repository.isOnline.value)

        onlineState.value = true
        assertTrue(repository.isOnline.value)
    }

    @Test
    fun isOnline_usesFallbackTrueWhenObserverIsNull() {
        val repository = createRepository(observer = null)
        assertTrue(repository.isOnline.value)
    }

    @Test
    fun getAllExams_delegatesToExamDao() = runTest(testDispatcher) {
        val expected = listOf(sampleExam("EX-1"), sampleExam("EX-2"))
        every { examDao.getAllExams() } returns flowOf(expected)

        val repository = createRepository()
        val result = repository.getAllExams().first()

        assertEquals(expected, result)
        verify(exactly = 1) { examDao.getAllExams() }
    }

    @Test
    fun searchExams_withBlankQuery_returnsAllExams() = runTest(testDispatcher) {
        val expected = listOf(sampleExam("EX-1"))
        every { examDao.getAllExams() } returns flowOf(expected)

        val repository = createRepository()
        val result = repository.searchExams("   ").first()

        assertEquals(expected, result)
        verify(exactly = 1) { examDao.getAllExams() }
        verify(exactly = 0) { examDao.searchExams(any()) }
    }

    @Test
    fun searchExams_withNonBlankQuery_trimsAndDelegatesToDao() = runTest(testDispatcher) {
        val expected = listOf(sampleExam("EX-2", examType = "Tonometría"))
        every { examDao.searchExams("Tonometría") } returns flowOf(expected)

        val repository = createRepository()
        val result = repository.searchExams("  Tonometría  ").first()

        assertEquals(expected, result)
        verify(exactly = 1) { examDao.searchExams("Tonometría") }
    }

    @Test
    fun getExamById_delegatesToExamDao() = runTest(testDispatcher) {
        val exam = sampleExam("EX-99")
        every { examDao.getExamById("EX-99") } returns flowOf(exam)
        every { examDao.getExamById("MISSING") } returns flowOf(null)

        val repository = createRepository()
        assertEquals(exam, repository.getExamById("EX-99").first())
        assertNull(repository.getExamById("MISSING").first())
    }

    @Test
    fun getExamsByPatient_delegatesToExamDao() = runTest(testDispatcher) {
        val expected = listOf(sampleExam("EX-3", patientName = "María López"))
        every { examDao.getExamsByPatientName("María López") } returns flowOf(expected)

        val repository = createRepository()
        val result = repository.getExamsByPatient("María López").first()

        assertEquals(expected, result)
        verify(exactly = 1) { examDao.getExamsByPatientName("María López") }
    }

    @Test
    fun getPendingExamsCount_delegatesToExamDao() = runTest(testDispatcher) {
        every { examDao.getPendingExamsCountFlow() } returns flowOf(4)

        val repository = createRepository()
        val count = repository.getPendingExamsCount().first()

        assertEquals(4, count)
        verify(exactly = 1) { examDao.getPendingExamsCountFlow() }
    }

    // =========================================================================
    // 2. Inserción de Exámenes y Entidades Auxiliares (Online / Offline)
    // =========================================================================

    @Test
    fun insertExam_withoutRemoteId_savesAsPendienteOfflineFirst() = runTest(testDispatcher) {
        val exam = sampleExam(id = "EX-LOCAL", remoteId = null, syncStatus = "SINCRONIZADO")
        val examSlot = slot<ExamEntity>()
        coEvery { examDao.insertExam(capture(examSlot)) } returns 1L

        val repository = createRepository()
        repository.insertExam(exam)

        coVerify(exactly = 1) { examDao.insertExam(any()) }
        assertEquals("PENDIENTE", examSlot.captured.syncStatus)
        assertNull(examSlot.captured.remoteId)
    }

    @Test
    fun insertExam_withRemoteIdAndNullLastSyncedAt_savesAsSincronizadoWithTimestamp() = runTest(testDispatcher) {
        val exam = sampleExam(id = "EX-REMOTE-1", remoteId = 42L, syncStatus = "PENDIENTE", lastSyncedAt = null)
        val examSlot = slot<ExamEntity>()
        coEvery { examDao.insertExam(capture(examSlot)) } returns 1L

        val repository = createRepository()
        repository.insertExam(exam)

        coVerify(exactly = 1) { examDao.insertExam(any()) }
        assertEquals("SINCRONIZADO", examSlot.captured.syncStatus)
        assertEquals(42L, examSlot.captured.remoteId)
        assertNotNull(examSlot.captured.lastSyncedAt)
    }

    @Test
    fun insertExam_withRemoteIdAndExistingLastSyncedAt_preservesTimestamp() = runTest(testDispatcher) {
        val existingDate = Date(1700000123456L)
        val exam = sampleExam(id = "EX-REMOTE-2", remoteId = 99L, lastSyncedAt = existingDate)
        val examSlot = slot<ExamEntity>()
        coEvery { examDao.insertExam(capture(examSlot)) } returns 1L

        val repository = createRepository()
        repository.insertExam(exam)

        assertEquals("SINCRONIZADO", examSlot.captured.syncStatus)
        assertEquals(existingDate, examSlot.captured.lastSyncedAt)
    }

    @Test
    fun insertPacienteConsultaDocumento_delegateToCorrespondingDaos() = runTest(testDispatcher) {
        val paciente = PacienteEntity("pac-1", "12.345.678-9", "Juan Pérez", "juan@test.cl", "+56912345678")
        val consulta = ConsultaEntity("con-1", "pac-1", Date(), "Sucursal Central", "Dr. Silva")
        val documento = DocumentoEntity("doc-1", "EX-1", "informe.pdf", null, Date())

        val repository = createRepository()
        repository.insertPaciente(paciente)
        repository.insertConsulta(consulta)
        repository.insertDocumento(documento)

        coVerify(exactly = 1) { pacienteDao.insertPaciente(paciente) }
        coVerify(exactly = 1) { consultaDao.insertConsulta(consulta) }
        coVerify(exactly = 1) { documentoDao.insertDocumento(documento) }
    }

    // =========================================================================
    // 3. Actualización de Estado de Examen (Online / Error HTTP / Excepción / Offline)
    // =========================================================================

    @Test
    fun updateExamStatus_whenExamNotFound_doesNothing() = runTest(testDispatcher) {
        coEvery { examDao.findExamById("NO-EXISTE") } returns null

        val repository = createRepository()
        repository.updateExamStatus("NO-EXISTE", "Validado", "Nota")

        coVerify(exactly = 0) { examDao.updateExam(any()) }
        coVerify(exactly = 0) { springBootApiService.updateEstado(any(), any()) }
    }

    @Test
    fun updateExamStatus_onlineSuccessValidado_savesAsSincronizado() = runTest(testDispatcher) {
        val localExam = sampleExam(id = "EX-10", remoteId = 10L, notes = "Nota previa", lastSyncedAt = null)
        coEvery { examDao.findExamById("EX-10") } returns localExam

        val dtoSlot = slot<ActualizarEstadoDto>()
        val apiResponseDto = ExamenSyncDto(
            id = 10L,
            pacienteId = 1L,
            pacienteNombre = "Juan Pérez",
            tipoExamen = "OCT Macular",
            ojoEvaluado = "OD",
            fecha = "2026-11-10T10:00:00Z",
            estado = "VALIDADO",
            doctor = "Dra. Carla Ruiz"
        )
        coEvery { springBootApiService.updateEstado(10L, capture(dtoSlot)) } returns Response.success(apiResponseDto)

        val updatedSlot = slot<ExamEntity>()
        coEvery { examDao.updateExam(capture(updatedSlot)) } returns 1

        val repository = createRepository()
        repository.updateExamStatus("EX-10", "Validado", "Hallazgo confirmado")

        assertEquals("VALIDADO", dtoSlot.captured.estado)
        assertEquals("Hallazgo confirmado", dtoSlot.captured.notas)
        assertEquals("Validado", updatedSlot.captured.status)
        assertEquals("Hallazgo confirmado", updatedSlot.captured.notes)
        assertEquals("SINCRONIZADO", updatedSlot.captured.syncStatus)
        assertNotNull(updatedSlot.captured.lastSyncedAt)
    }

    @Test
    fun updateExamStatus_onlineSuccessOtherStatusAndNullNotes_keepsLocalNotes() = runTest(testDispatcher) {
        val localExam = sampleExam(id = "EX-11", remoteId = 11L, notes = "Nota original")
        coEvery { examDao.findExamById("EX-11") } returns localExam

        val dtoSlot = slot<ActualizarEstadoDto>()
        coEvery { springBootApiService.updateEstado(11L, capture(dtoSlot)) } returns Response.success(
            ExamenSyncDto(11L, 1L, "Juan Pérez", "OCT", "OD", "2026-11-10T10:00:00Z", "En Proceso", "Dr")
        )

        val updatedSlot = slot<ExamEntity>()
        coEvery { examDao.updateExam(capture(updatedSlot)) } returns 1

        val repository = createRepository()
        repository.updateExamStatus("EX-11", "En Proceso", null)

        assertEquals("En Proceso", dtoSlot.captured.estado)
        assertEquals("Nota original", dtoSlot.captured.notas)
        assertEquals("Nota original", updatedSlot.captured.notes)
        assertEquals("SINCRONIZADO", updatedSlot.captured.syncStatus)
    }

    @Test
    fun updateExamStatus_onlineHttpError_fallsBackToPendiente() = runTest(testDispatcher) {
        val oldSyncedAt = Date(1700000000000L)
        val localExam = sampleExam(id = "EX-12", remoteId = 12L, lastSyncedAt = oldSyncedAt)
        coEvery { examDao.findExamById("EX-12") } returns localExam
        coEvery { springBootApiService.updateEstado(12L, any()) } returns Response.error(
            500,
            "Internal Server Error".toResponseBody("text/plain".toMediaType())
        )

        val updatedSlot = slot<ExamEntity>()
        coEvery { examDao.updateExam(capture(updatedSlot)) } returns 1

        val repository = createRepository()
        repository.updateExamStatus("EX-12", "Validado", "Nota")

        assertEquals("PENDIENTE", updatedSlot.captured.syncStatus)
        assertEquals(oldSyncedAt, updatedSlot.captured.lastSyncedAt)
    }

    @Test
    fun updateExamStatus_networkException_fallsBackResilientlyToPendiente() = runTest(testDispatcher) {
        val localExam = sampleExam(id = "EX-13", remoteId = 13L)
        coEvery { examDao.findExamById("EX-13") } returns localExam
        coEvery { springBootApiService.updateEstado(13L, any()) } throws IOException("Connection reset")

        val updatedSlot = slot<ExamEntity>()
        coEvery { examDao.updateExam(capture(updatedSlot)) } returns 1

        val repository = createRepository()
        repository.updateExamStatus("EX-13", "Validado", null)

        assertEquals("Validado", updatedSlot.captured.status)
        assertEquals("PENDIENTE", updatedSlot.captured.syncStatus)
    }

    @Test
    fun updateExamStatus_withoutRemoteIdOrService_savesAsPendienteOffline() = runTest(testDispatcher) {
        val localExamNoRemote = sampleExam(id = "EX-14", remoteId = null)
        coEvery { examDao.findExamById("EX-14") } returns localExamNoRemote
        val updatedSlot = slot<ExamEntity>()
        coEvery { examDao.updateExam(capture(updatedSlot)) } returns 1

        val repositoryWithApi = createRepository()
        repositoryWithApi.updateExamStatus("EX-14", "Validado", "Offline")

        assertEquals("PENDIENTE", updatedSlot.captured.syncStatus)
        coVerify(exactly = 0) { springBootApiService.updateEstado(any(), any()) }

        // También cuando remoteId != null pero springBootApiService == null
        val localExamWithRemote = sampleExam(id = "EX-15", remoteId = 15L)
        coEvery { examDao.findExamById("EX-15") } returns localExamWithRemote
        val repositoryNoApi = createRepository(springApi = null)
        repositoryNoApi.updateExamStatus("EX-15", "Validado", "Sin servicio")

        assertEquals("PENDIENTE", updatedSlot.captured.syncStatus)
    }

    // =========================================================================
    // 4. Sincronización en Lote (synchronizePendingExams + toExamenSyncDto)
    // =========================================================================

    @Test
    fun synchronizePendingExams_whenServiceIsNull_returnsError() = runTest(testDispatcher) {
        val repository = createRepository(springApi = null)
        val result = repository.synchronizePendingExams()

        assertTrue(result is NetworkResult.Error)
        assertTrue((result as NetworkResult.Error).message.contains("SpringBootApiService no configurado"))
    }

    @Test
    fun synchronizePendingExams_whenNoPendingExams_returnsSuccessZero() = runTest(testDispatcher) {
        coEvery { examDao.getPendingExams() } returns emptyList()

        val repository = createRepository()
        val result = repository.synchronizePendingExams()

        assertTrue(result is NetworkResult.Success)
        assertEquals(0, (result as NetworkResult.Success).data)
        coVerify(exactly = 0) { springBootApiService.syncExamenes(any()) }
    }

    @Test
    fun synchronizePendingExams_success_mapsAllDtoBranchesAndUpdatesRoom() = runTest(testDispatcher) {
        val mockedUri = mockk<Uri>()
        every { mockedUri.toString() } returns "content://oftapp/docs/oct.pdf"

        val pendingList = listOf(
            sampleExam(id = "E1", patientName = "Juan Pérez", eye = "Ojo Derecho (OD)", status = "Completado", fileUri = mockedUri),
            sampleExam(id = "E2", patientName = "María López", eye = "Ojo Izquierdo (OI)", status = "Validado"),
            sampleExam(id = "E3", patientName = "Maria Soto", eye = "Ambos Ojos (AO)", status = "Pendiente"),
            sampleExam(id = "E4", patientName = "Carlos Gómez", eye = "Bifocal", status = "En Proceso"),
            sampleExam(id = "E5", patientName = "Ana Martínez", eye = "OD", status = "Pendiente"),
            sampleExam(id = "E6", patientName = "PAC-42", eye = "OI", status = "Pendiente"),
            sampleExam(
                id = "E7",
                patientName = "   ",
                examType = "   ",
                eye = "Otro",
                status = "Pendiente",
                doctorName = "   ",
                notes = "   "
            )
        )
        coEvery { examDao.getPendingExams() } returns pendingList

        val sentDtosSlot = slot<List<ExamenSyncDto>>()
        val remoteResponse = pendingList.mapIndexed { idx, _ ->
            ExamenSyncDto(
                id = (100L + idx),
                pacienteId = 1L,
                pacienteNombre = "P",
                tipoExamen = "T",
                ojoEvaluado = "OD",
                fecha = "2026-11-10T10:00:00Z",
                estado = "PENDIENTE",
                doctor = "Dr"
            )
        }
        coEvery { springBootApiService.syncExamenes(capture(sentDtosSlot)) } returns Response.success(remoteResponse)
        coEvery { examDao.updateSyncStatus(any(), any(), any(), any()) } returns 1

        val repository = createRepository()
        val result = repository.synchronizePendingExams()

        assertTrue(result is NetworkResult.Success)
        assertEquals(7, (result as NetworkResult.Success).data)

        val dtos = sentDtosSlot.captured
        assertEquals(7, dtos.size)

        // Verificaciones de mapeo toExamenSyncDto
        assertEquals(1L, dtos[0].pacienteId)
        assertEquals("OD", dtos[0].ojoEvaluado)
        assertEquals("VALIDADO", dtos[0].estado)
        assertEquals("content://oftapp/docs/oct.pdf", dtos[0].documentoUrl)

        assertEquals(2L, dtos[1].pacienteId)
        assertEquals("OI", dtos[1].ojoEvaluado)
        assertEquals("VALIDADO", dtos[1].estado)

        assertEquals(2L, dtos[2].pacienteId)
        assertEquals("Bifocal", dtos[2].ojoEvaluado)
        assertEquals("PENDIENTE", dtos[2].estado)

        assertEquals(3L, dtos[3].pacienteId)
        assertEquals(4L, dtos[4].pacienteId)
        assertEquals(42L, dtos[5].pacienteId)

        // Fallbacks para campos en blanco
        assertEquals(1L, dtos[6].pacienteId)
        assertEquals("Paciente General", dtos[6].pacienteNombre)
        assertEquals("Examen General", dtos[6].tipoExamen)
        assertEquals("Dr. Oftalmólogo", dtos[6].doctor)
        assertNull(dtos[6].notas)
        assertNull(dtos[6].documentoUrl)

        coVerify(exactly = 7) {
            examDao.updateSyncStatus(any(), eq("SINCRONIZADO"), any(), any())
        }
    }

    @Test
    fun synchronizePendingExams_httpErrorOrNullBody_returnsError() = runTest(testDispatcher) {
        coEvery { examDao.getPendingExams() } returns listOf(sampleExam())
        coEvery { springBootApiService.syncExamenes(any()) } returns Response.error(
            502,
            "Bad Gateway".toResponseBody("text/plain".toMediaType())
        )

        val repository = createRepository()
        val errorResult = repository.synchronizePendingExams()
        assertTrue(errorResult is NetworkResult.Error)
        assertTrue((errorResult as NetworkResult.Error).message.contains("HTTP 502"))

        // Cuerpo nulo con 200 OK
        coEvery { springBootApiService.syncExamenes(any()) } returns Response.success(null)
        val nullBodyResult = repository.synchronizePendingExams()
        assertTrue(nullBodyResult is NetworkResult.Error)
        assertTrue((nullBodyResult as NetworkResult.Error).message.contains("HTTP 200"))
    }

    @Test
    fun synchronizePendingExams_networkExceptions_returnsFriendlyMessages() = runTest(testDispatcher) {
        coEvery { examDao.getPendingExams() } returns listOf(sampleExam())
        val repository = createRepository()

        coEvery { springBootApiService.syncExamenes(any()) } throws IOException("Failed to connect to /10.0.2.2:8080")
        val failedConnect = repository.synchronizePendingExams() as NetworkResult.Error
        assertEquals("No se pudo conectar con el servidor (10.0.2.2:8080)", failedConnect.message)

        coEvery { springBootApiService.syncExamenes(any()) } throws IOException("Connection refused")
        val connRefused = repository.synchronizePendingExams() as NetworkResult.Error
        assertEquals("No se pudo conectar con el servidor (10.0.2.2:8080)", connRefused.message)

        coEvery { springBootApiService.syncExamenes(any()) } throws RuntimeException("Timeout de socket")
        val genericError = repository.synchronizePendingExams() as NetworkResult.Error
        assertTrue(genericError.message.contains("Timeout de socket"))

        coEvery { springBootApiService.syncExamenes(any()) } throws RuntimeException()
        val nullMsgError = repository.synchronizePendingExams() as NetworkResult.Error
        assertTrue(nullMsgError.message.contains("10.0.2.2:8080"))
    }

    // =========================================================================
    // 5. Interoperabilidad HL7 HAPI FHIR
    // =========================================================================

    @Test
    fun fetchFhirObservations_whenServiceIsNull_returnsError() = runTest(testDispatcher) {
        val repository = createRepository(fhirApi = null)
        val result = repository.fetchFhirObservations()

        assertTrue(result is NetworkResult.Error)
        assertEquals("Cliente HAPI FHIR no configurado", (result as NetworkResult.Error).message)
    }

    @Test
    fun fetchFhirObservations_success_returnsBundle() = runTest(testDispatcher) {
        val bundle = FhirBundleDto(
            resourceType = "Bundle",
            total = 1,
            entry = listOf(
                FhirEntryDto(
                    fullUrl = "https://hapi.fhir.org/baseR4/Observation/1",
                    resource = FhirResourceDto(
                        resourceType = "Observation",
                        id = "obs-1",
                        status = "final",
                        code = FhirCodeableConceptDto(text = "Presión Intraocular"),
                        valueQuantity = FhirQuantityDto(value = 15.0, unit = "mmHg"),
                        effectiveDateTime = "2026-11-10T12:00:00Z"
                    )
                )
            )
        )
        coEvery { hapiFhirApiService.getObservations(count = 10) } returns Response.success(bundle)

        val repository = createRepository()
        val result = repository.fetchFhirObservations()

        assertTrue(result is NetworkResult.Success)
        assertEquals(bundle, (result as NetworkResult.Success).data)
    }

    @Test
    fun fetchFhirObservations_httpErrorAndNullBody_returnsError() = runTest(testDispatcher) {
        coEvery { hapiFhirApiService.getObservations(count = 10) } returns Response.error(
            503,
            "Service Unavailable".toResponseBody("text/plain".toMediaType())
        )

        val repository = createRepository()
        val httpError = repository.fetchFhirObservations()
        assertTrue(httpError is NetworkResult.Error)
        assertEquals("Error en HL7 FHIR: HTTP 503", (httpError as NetworkResult.Error).message)

        coEvery { hapiFhirApiService.getObservations(count = 10) } returns Response.success(null)
        val nullBody = repository.fetchFhirObservations()
        assertTrue(nullBody is NetworkResult.Error)
        assertEquals("Error en HL7 FHIR: HTTP 200", (nullBody as NetworkResult.Error).message)
    }

    @Test
    fun fetchFhirObservations_networkException_returnsError() = runTest(testDispatcher) {
        coEvery { hapiFhirApiService.getObservations(count = 10) } throws IOException("DNS lookup failed")

        val repository = createRepository()
        val result = repository.fetchFhirObservations()

        assertTrue(result is NetworkResult.Error)
        assertEquals("Fallo al conectar con HAPI FHIR: DNS lookup failed", (result as NetworkResult.Error).message)
    }

    // =========================================================================
    // 6. Seed Database
    // =========================================================================

    @Test
    fun seedDatabaseIfNeeded_whenDatabaseAlreadyHasExams_skipsSeeding() = runTest(testDispatcher) {
        every { examDao.getAllExams() } returns flowOf(listOf(sampleExam()))

        val repository = createRepository()
        repository.seedDatabaseIfNeeded()

        coVerify(exactly = 0) { pacienteDao.insertPacientes(any()) }
        coVerify(exactly = 0) { consultaDao.insertConsultas(any()) }
        coVerify(exactly = 0) { examDao.insertExams(any()) }
        coVerify(exactly = 0) { documentoDao.insertDocumentos(any()) }
    }

    @Test
    fun seedDatabaseIfNeeded_whenDatabaseEmpty_insertsInitialClinicalRecords() = runTest(testDispatcher) {
        every { examDao.getAllExams() } returns flowOf(emptyList())

        val repository = createRepository()
        repository.seedDatabaseIfNeeded()

        coVerify(exactly = 1) { pacienteDao.insertPacientes(match { it.size == 4 }) }
        coVerify(exactly = 1) { consultaDao.insertConsultas(match { it.size == 4 }) }
        coVerify(exactly = 1) { examDao.insertExams(match { it.size == 4 }) }
        coVerify(exactly = 1) { documentoDao.insertDocumentos(match { it.size == 2 }) }
    }

    // =========================================================================
    // 7. Companion Factory (getInstance & fromDatabase) y Defaults de Interfaz
    // =========================================================================

    @Test
    fun getInstance_returnsSingletonInstance() {
        val first = OftAppRepositoryImpl.getInstance(
            examDao = examDao,
            pacienteDao = pacienteDao,
            consultaDao = consultaDao,
            documentoDao = documentoDao,
            ioDispatcher = testDispatcher
        )
        val second = OftAppRepositoryImpl.getInstance(
            examDao = examDao,
            pacienteDao = pacienteDao,
            consultaDao = consultaDao,
            documentoDao = documentoDao
        )

        assertSame(first, second)
    }

    @Test
    fun fromDatabase_withoutContext_createsRepositoryUsingDaosAndFhir() {
        val database = mockk<AppDatabase>()
        every { database.examDao() } returns examDao
        every { database.pacienteDao() } returns pacienteDao
        every { database.consultaDao() } returns consultaDao
        every { database.documentoDao() } returns documentoDao

        mockkObject(HapiFhirApiService.Companion)
        try {
            every { HapiFhirApiService.create() } returns hapiFhirApiService

            val repo = OftAppRepositoryImpl.fromDatabase(database = database)
            assertNotNull(repo)
            verify(exactly = 1) { HapiFhirApiService.create() }
            verify(exactly = 1) { database.examDao() }
            verify(exactly = 1) { database.pacienteDao() }
            verify(exactly = 1) { database.consultaDao() }
            verify(exactly = 1) { database.documentoDao() }
        } finally {
            unmockkObject(HapiFhirApiService.Companion)
        }
    }

    @Test
    fun fromDatabase_withContext_initializesNetworkAndSessionServices() {
        val database = mockk<AppDatabase>()
        val context = mockk<Context>(relaxed = true)
        every { database.examDao() } returns examDao
        every { database.pacienteDao() } returns pacienteDao
        every { database.consultaDao() } returns consultaDao
        every { database.documentoDao() } returns documentoDao

        mockkObject(SpringBootApiService.Companion)
        mockkObject(HapiFhirApiService.Companion)
        mockkObject(NetworkConnectivityObserver.Companion)
        mockkObject(EncryptedSessionManager.Companion)
        try {
            every { SpringBootApiService.create(context) } returns springBootApiService
            every { HapiFhirApiService.create() } returns hapiFhirApiService
            every { NetworkConnectivityObserver.getInstance(context) } returns connectivityObserver
            every { EncryptedSessionManager.getInstance(context) } returns sessionManager

            val repo = OftAppRepositoryImpl.fromDatabase(
                database = database,
                context = context,
                ioDispatcher = testDispatcher
            )
            assertNotNull(repo)
            verify(exactly = 1) { SpringBootApiService.create(context) }
            verify(exactly = 1) { NetworkConnectivityObserver.getInstance(context) }
            verify(exactly = 1) { EncryptedSessionManager.getInstance(context) }
        } finally {
            unmockkObject(SpringBootApiService.Companion)
            unmockkObject(HapiFhirApiService.Companion)
            unmockkObject(NetworkConnectivityObserver.Companion)
            unmockkObject(EncryptedSessionManager.Companion)
        }
    }

    @Test
    fun oftAppRepositoryInterfaceDefaults_returnExpectedFallbackValues() = runTest(testDispatcher) {
        val minimalRepo = object : OftAppRepository {
            override fun getAllExams(): Flow<List<ExamEntity>> = flowOf(emptyList())
            override fun searchExams(query: String): Flow<List<ExamEntity>> = flowOf(emptyList())
            override fun getExamById(id: String): Flow<ExamEntity?> = flowOf(null)
            override fun getExamsByPatient(patientName: String): Flow<List<ExamEntity>> = flowOf(emptyList())
            override suspend fun insertExam(exam: ExamEntity) {}
            override suspend fun insertPaciente(paciente: PacienteEntity) {}
            override suspend fun insertConsulta(consulta: ConsultaEntity) {}
            override suspend fun insertDocumento(documento: DocumentoEntity) {}
            override suspend fun seedDatabaseIfNeeded() {}
        }

        assertTrue(minimalRepo.isOnline.value)
        assertEquals(0, minimalRepo.getPendingExamsCount().first())
        val syncResult = minimalRepo.synchronizePendingExams()
        assertTrue(syncResult is NetworkResult.Success && syncResult.data == 0)
        val fhirResult = minimalRepo.fetchFhirObservations()
        assertTrue(fhirResult is NetworkResult.Success)
        minimalRepo.updateExamStatus("EX-1", "Validado")
        minimalRepo.updateExamStatus("EX-1", "Validado", "Nota")
    }
}
