package at.asit.wallet.relyingparty

import at.asitplus.dcapi.request.verifier.CredentialRequestOptions
import at.asitplus.dcapi.request.verifier.DigitalCredentialGetRequest
import at.asitplus.iso.ElementReference
import at.asitplus.iso.IssuerSignedItem
import at.asitplus.openid.AuthenticationRequestParameters
import at.asitplus.openid.OidcUserInfoExtended
import at.asitplus.openid.RequestParametersFrom
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.signum.indispensable.CryptoPublicKey
import at.asitplus.signum.indispensable.asn1.encodeToPEM
import at.asitplus.signum.indispensable.cosef.io.coseCompliantSerializer
import at.asitplus.signum.indispensable.josef.JwsCompact
import at.asitplus.signum.indispensable.josef.io.joseCompliantSerializer
import at.asitplus.signum.indispensable.pki.leaf
import at.asitplus.wallet.lib.RequestedCredential
import at.asitplus.wallet.lib.agent.ClaimToBeIssued
import at.asitplus.wallet.lib.agent.CredentialToBeIssued
import at.asitplus.wallet.lib.agent.EphemeralKeyWithSelfSignedCert
import at.asitplus.wallet.lib.agent.EphemeralKeyWithoutCert
import at.asitplus.wallet.lib.agent.HolderAgent
import at.asitplus.wallet.lib.agent.HolderKeyResolver
import at.asitplus.wallet.lib.agent.Issuer
import at.asitplus.wallet.lib.agent.StatusListAgent
import at.asitplus.wallet.lib.agent.toStoreCredentialInput
import at.asitplus.wallet.lib.agent.validation.relyingParty.ReaderAuthenticationVerifier
import at.asitplus.wallet.lib.cbor.SignCose
import at.asitplus.wallet.lib.data.ConstantIndex
import at.asitplus.wallet.lib.data.ConstantIndex.AtomicAttribute2023
import at.asitplus.wallet.lib.data.rfc.tokenStatusList.StatusListInfo
import at.asitplus.wallet.lib.openid.AuthenticationResponseResult
import at.asitplus.wallet.lib.openid.CredentialPresentationRequestBuilder
import at.asitplus.wallet.lib.openid.IsoMdocDcapiResponseBuilder
import at.asitplus.wallet.lib.openid.OpenId4VpSuccess
import at.asitplus.wallet.lib.openid.RelyingPartyRegistrationCertificate
import at.asitplus.wallet.lib.HttpExchange
import at.asitplus.wallet.lib.HttpStep
import at.asitplus.wallet.lib.ProtocolRequest
import at.asitplus.wallet.lib.ReceivedHttpResponse
import at.asitplus.wallet.lib.openid.OpenId4VpHolder
import at.asitplus.wallet.lib.openid.OpenId4VpProtocolClient
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import at.asitplus.wallet.lib.validation.ValidationDecision
import at.asitplus.wallet.lib.validation.StatusPolicy
import at.asitplus.wallet.lib.validation.TrustPolicy
import at.asitplus.wallet.lib.validation.ValidationPolicy
import com.benasher44.uuid.uuid4
import io.github.aakira.napier.Napier
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import java.net.URLDecoder
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@SpringBootTest
@AutoConfigureMockMvc
class ProcessTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var transactionStore: TransactionStore

    @Autowired
    private lateinit var configuration: AppConfigurationProperties

    @MockitoBean
    private lateinit var wrpCertificateStore: WrpCertificateStore

    companion object {
        @BeforeAll
        @JvmStatic
        fun beforeAll() {
            Napier.takeLogarithm()
            Napier.base(AntilogSlf4jAdapter)
        }
    }

    @Test
    fun `simple transaction roundtrip, DCQL`() = runTest {
        runProcess().assertAccepted(AtomicAttribute2023.sdJwtType)
    }

    @Test
    fun `selected WRPAC and WRPRC decrypt wallet response`() = runTest {
        val wrpacKey = EphemeralKeyWithSelfSignedCert()
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(0 to AccessCertificateData("Selected", wrpacKey, listOf(wrpacKey.getCertificate()!!)))
        )
        Mockito.`when`(wrpCertificateStore.registrationCertificates).thenReturn(
            mapOf(0 to RegistrationCertificateData("Selected", wrpacKey.getCertificate()!!.encodeToPEM().getOrThrow(), null))
        )
        runProcess(selectedWrpacId = 0, selectedWrprcId = 0, profileName = "HAIPd05")
            .assertAccepted(AtomicAttribute2023.sdJwtType)
    }

    @Test
    fun `credential query builder returns DCQL, and why ISO can not express an SD-JWT VC`() = runTest {
        val result = mockMvc.post(Paths.Utilities.BuildCredentialQueriesUrl) {
            content = Json.encodeToString(presentation(ConstantIndex.CredentialRepresentation.SD_JWT))
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()

        assertEquals(200, result.response.status)
        val queries = Json.decodeFromString<TransactionRequestQueries>(result.response.contentAsString)
        assertNotNull(queries.dcqlQuery)
        assertNull(queries.deviceRequest)
        assertNotNull(queries.deviceRequestError)
        assertFalse(result.response.contentAsString.contains("presentationDefinition"))
    }

    @Test
    fun `credential query builder returns the ISO DeviceRequest of mdocs`() = runTest {
        val result = mockMvc.post(Paths.Utilities.BuildCredentialQueriesUrl) {
            content = Json.encodeToString(presentation(ConstantIndex.CredentialRepresentation.ISO_MDOC))
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()

        val queries = Json.decodeFromString<TransactionRequestQueries>(result.response.contentAsString)
        assertNotNull(queries.dcqlQuery)
        assertNotNull(queries.deviceRequest, queries.deviceRequestError)
    }

    @Test
    fun `issuer authorities are listed with their credential types`() = runTest {
        val result = mockMvc.get(Paths.Api.IssuerAuthoritiesUrl).andReturn().awaitAsync()

        assertEquals(200, result.response.status)
        Json.decodeFromString<List<IssuerAuthority>>(result.response.contentAsString).forEach {
            assertTrue(it.id.matches(Regex("[0-9a-f]+")), it.id)
            assertTrue(it.credentialTypes.isNotEmpty(), it.toString())
        }
    }

    @Test
    fun `transaction creation rejects an unknown trusted authority`() = runTest {
        val result = mockMvc.post(Paths.Transaction.CreateUrl) {
            content = Json.encodeToString(
                TransactionRequest(
                    presentation = PresentationRequestDto(
                        listOf(
                            CredentialDto.SdJwt(
                                id = "atomic",
                                vct = AtomicAttribute2023.sdJwtType,
                                trustedAuthorities = listOf("00"),
                            )
                        )
                    )
                )
            )
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()

        assertEquals(400, result.response.status)
    }

    @Test
    fun `transaction creation requires a presentation or DCQL`() = runTest {
        val dcqlQuery = CredentialPresentationRequestBuilder(
            RequestedCredential.VcJwt(AtomicAttribute2023)
        ).toDCQLRequest().dcqlQuery

        val missingDcql = mockMvc.post(Paths.Transaction.CreateUrl) {
            content = "{}"
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()
        assertEquals(400, missingDcql.response.status)

        val dcqlOnly = mockMvc.post(Paths.Transaction.CreateUrl) {
            content = Json.encodeToString(TransactionRequest(dcqlQuery = dcqlQuery))
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()
        assertEquals(200, dcqlOnly.response.status)

        val presentationOnly = mockMvc.post(Paths.Transaction.CreateUrl) {
            content = Json.encodeToString(
                TransactionRequest(presentation = presentation(ConstantIndex.CredentialRepresentation.SD_JWT))
            )
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()
        assertEquals(200, presentationOnly.response.status)
    }

    @Test
    fun `mdoc transaction roundtrip, DCQL`() = runTest {
        runProcess(
            representation = ConstantIndex.CredentialRepresentation.ISO_MDOC,
            profileName = "MDOC10",
        ).assertAccepted(AtomicAttribute2023.isoDocType)
    }

    @Test
    fun `mdoc from an issuer outside the trust lists is rejected without claims`() = runTest {
        val result = runProcess(
            representation = ConstantIndex.CredentialRepresentation.ISO_MDOC,
            profileName = "MDOC10",
            issuerKey = TestTrust.certificateAuthorityKey(),
        )

        val credentialNode = result.assertRejected(AtomicAttribute2023.isoDocType)
        val issuerTrust = credentialNode.check("issuerTrust")
        assertEquals(OutcomeView.FAILED, issuerTrust.outcome)
        assertFalse(issuerTrust.satisfied)
        assertTrue(issuerTrust.subject!!.contains(TestTrust.SOURCE), issuerTrust.subject)
        assertNotNull(issuerTrust.detail)
    }

    @Test
    fun `revoked credential is rejected with the status of its status list`() = runTest {
        val result = runProcess(revoke = true)

        val credentialNode = result.assertRejected(AtomicAttribute2023.sdJwtType)
        val mechanism = credentialNode.check("status.mechanisms[0]")
        assertEquals(OutcomeView.FAILED, mechanism.outcome)
        assertEquals("Status is INVALID", mechanism.detail)
        assertTrue(mechanism.subject!!.contains("observed INVALID"), mechanism.subject)
        val statusListToken = credentialNode.children.single()
        assertEquals("statusListToken", statusListToken.kind)
        assertEquals(ValidationDecision.ACCEPTED, statusListToken.decision)
        assertTrue(statusListToken.checks.all { it.outcome == OutcomeView.PASSED }, statusListToken.toString())
    }

    @Test
    fun `expired credential is rejected by the strict policy`() = runTest {
        val result = runProcess(expiration = Clock.System.now() - 10.minutes)

        val timeliness = result.assertRejected(AtomicAttribute2023.sdJwtType).check("timeliness")
        assertEquals(OutcomeView.FAILED, timeliness.outcome)
        assertTrue(timeliness.detail!!.startsWith("Expired at"), timeliness.detail)
    }

    @Test
    fun `AV transaction roundtrip uses transaction scoped redirect uri`() = runTest {
        val transactionResult = mockMvc.post("/transaction/create") {
            content = Json.encodeToString(
                TransactionRequest(
                    presentation = presentation(ConstantIndex.CredentialRepresentation.SD_JWT),
                )
            )
            contentType = MediaType.APPLICATION_JSON
            accept = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()

        val transactionResponse =
            Json.decodeFromString<TransactionResponse>(transactionResult.response.contentAsString)
        val avProfile = transactionResponse.profiles.first { it.name == "AV" }
        val decodedQrUrl = URLDecoder.decode(avProfile.url, Charsets.UTF_8)
        assertTrue(decodedQrUrl.startsWith("av://?"))
        assertTrue(!decodedQrUrl.startsWith("av://localhost"))
        assertTrue(decodedQrUrl.contains("dcql_query="))
        assertFalse(decodedQrUrl.contains("presentation_definition="))
        assertTrue(decodedQrUrl.contains("response_mode=direct_post"))
        assertTrue(decodedQrUrl.contains("nonce="))
        assertTrue(decodedQrUrl.contains("state=${avProfile.id}"))
        val resultUrl = configuration.publicContext.appendPath("${Paths.Transaction.ResultUrl}/${avProfile.id}")
        assertTrue(decodedQrUrl.contains("response_uri=$resultUrl"))
        assertTrue(decodedQrUrl.contains("client_id=redirect_uri:$resultUrl"))
        assertTrue(decodedQrUrl.contains("/transaction/result/${avProfile.id}"))
        assertTrue(!decodedQrUrl.contains("client_metadata="))
        assertTrue(!decodedQrUrl.contains("request_uri="))

        val authnRequest = mockMvc.get("/transaction/get/${avProfile.id}") {
            accept = MediaType.ALL
        }.andReturn().awaitAsync().response.contentAsString

        val decodedAuthnRequest = URLDecoder.decode(authnRequest, Charsets.UTF_8)
        assertTrue(decodedAuthnRequest.contains("/transaction/result/${avProfile.id}"))
    }

    @Test
    fun `wallet URLs of all profiles have no localhost host`() = runTest {
        val response = createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT)
        response.profiles.forEach {
            val scheme = it.url.substringBefore("://")
            assertTrue(it.url.startsWith("$scheme://?"), "profile ${it.name}: ${it.url}")
        }
    }

    @Test
    fun `DC API is offered for every profile with a dcApiUrl`() = runTest {
        val response = createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT)
        assertEquals(
            setOf("HAIPd05", "AV", "MDOC10", "EUDIW"),
            response.profiles.map { it.name }.toSet(),
        )
        response.profiles.forEach {
            assertTrue(it.supportedOptions.contains(SupportedOptions.DC_API), "profile ${it.name} missing DC_API")
            assertNotNull(it.dcApiUrl, "profile ${it.name} missing dcApiUrl")
        }
    }

    @Test
    fun `2026 redirect case selects only eu-eaap profile`() = runTest {
        val response = createTransaction(
            ConstantIndex.CredentialRepresentation.SD_JWT,
            profileName = "EUDIW2026",
        )
        assertEquals(1, response.profiles.size)
        val profile = response.profiles.single()
        assertEquals("EUDIW2026", profile.name)
        assertTrue(profile.url.startsWith("eu-eaap://?"), profile.url)
        assertFalse(profile.url.startsWith("eu-eaap://localhost"), profile.url)
        val requestObject = mockMvc.get("/transaction/get/${profile.id}") {
            accept = MediaType.ALL
        }.andReturn().awaitAsync().response.contentAsString
        val payload = JwsCompact(requestObject).getPayload<kotlinx.serialization.json.JsonObject>().getOrThrow()
        assertTrue(payload.toString().contains("direct_post.jwt"), payload.toString())
    }

    @Test
    fun `DC API signed OpenID4VP works for a formerly device-only profile`() = runTest {
        // EUDIW previously had no DC API at all; universal DC API must now produce a signed request for it.
        val eudiw =
            createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT).profiles.first { it.name == "EUDIW" }
        val body = dcApiBody(eudiw.id, "?oid4vpMode=SIGNED&isoMdoc=false&encrypt=true")
        assertTrue(body.contains("openid4vp-v1-signed"), body)
    }

    @Test
    fun `DC API unsigned OpenID4VP is plaintext when encrypt is off, encrypted when on`() = runTest {
        // Unsigned exercises the x509_san_dns scheme (EUDIW), where the request body is inspectable (not a JWS).
        val eudiw =
            createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT).profiles.first { it.name == "EUDIW" }

        val plaintext = dcApiBody(eudiw.id, "?oid4vpMode=UNSIGNED&isoMdoc=false&encrypt=false")
        assertTrue(plaintext.contains("openid4vp-v1-unsigned"), plaintext)
        assertTrue(plaintext.contains("dcql_query"), plaintext)
        assertFalse(plaintext.contains("presentation_definition"), plaintext)
        assertTrue(plaintext.contains("expected_origins"), plaintext)
        assertTrue(plaintext.contains("\"dc_api\""), plaintext)
        assertFalse(plaintext.contains("dc_api.jwt"), plaintext)

        val encrypted = dcApiBody(eudiw.id, "?oid4vpMode=UNSIGNED&isoMdoc=false&encrypt=true")
        assertTrue(encrypted.contains("dc_api.jwt"), encrypted)
    }

    @Test
    fun `DC API offers ISO Annex C, with and without OpenID4VP encryption`() = runTest {
        val mdoc =
            createTransaction(ConstantIndex.CredentialRepresentation.ISO_MDOC).profiles.first { it.name == "MDOC10" }

        // ISO alone, encrypt off (R1: ISO is HPKE-encrypted internally regardless of responseMode).
        assertTrue(dcApiBody(mdoc.id, "?oid4vpMode=NONE&isoMdoc=true&encrypt=false").contains("org-iso-mdoc"))

        // Signed OpenID4VP + ISO in one call (the safe multi-protocol combination).
        val combined = dcApiBody(mdoc.id, "?oid4vpMode=SIGNED&isoMdoc=true&encrypt=true")
        assertTrue(combined.contains("openid4vp-v1-signed"), combined)
        assertTrue(combined.contains("org-iso-mdoc"), combined)
    }

    @Test
    fun `DC API rejects an empty selection`() = runTest {
        val p = createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT).profiles.first()
        assertEquals(400, dcApiResult(p.id, "?oid4vpMode=NONE&isoMdoc=false").response.status)
    }

    @Test
    fun `DC API rejects an unknown OpenID4VP mode`() = runTest {
        val p = createTransaction(ConstantIndex.CredentialRepresentation.SD_JWT).profiles.first()
        assertEquals(400, dcApiResult(p.id, "?oid4vpMode=BOGUS").response.status)
    }

    @Test
    fun `DC API request uses the Android app origin supplied at transaction creation`() = runTest {
        val origin = "android:apk-key-hash:0123456789012345678901234567890123456789012"
        val eudiw = createTransaction(
            ConstantIndex.CredentialRepresentation.SD_JWT,
            dcApiOrigin = origin,
        ).profiles.first { it.name == "EUDIW" }

        val body = dcApiBody(eudiw.id, "?oid4vpMode=UNSIGNED&isoMdoc=false&encrypt=false")
        assertTrue(body.contains(origin), body)
    }

    @Test
    fun `transaction creation rejects malformed Android app origin`() = runTest {
        val dcqlQuery = CredentialPresentationRequestBuilder(
            RequestedCredential.VcJwt(AtomicAttribute2023)
        ).toDCQLRequest().dcqlQuery
        val result = mockMvc.post("/transaction/create") {
            content = Json.encodeToString(
                TransactionRequest(dcqlQuery = dcqlQuery, dcApiOrigin = "https://attacker.example")
            )
            contentType = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()

        assertEquals(400, result.response.status)
    }

    @Test
    fun `QR URL and fetched request object have the same client identifier`() = runTest {
        val first = EphemeralKeyWithSelfSignedCert()
        val second = EphemeralKeyWithSelfSignedCert()
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(
                0 to AccessCertificateData("First", first, listOf(first.getCertificate()!!)),
                1 to AccessCertificateData("Second", second, listOf(second.getCertificate()!!)),
            )
        )
        for (selectedWrpacId in listOf(null, 0, 1)) {
            for (profileName in listOf("EUDIW2026", "HAIPd05", "MDOC10", "EUDIW")) {
                val profile = createTransaction(
                    ConstantIndex.CredentialRepresentation.SD_JWT,
                    selectedWrpacId = selectedWrpacId,
                    profileName = profileName,
                ).profiles.single()
                val parameters = Url(profile.url).parameters
                val clientId = checkNotNull(parameters["client_id"])
                val requestUri = checkNotNull(parameters["request_uri"])
                // Follow the URI actually encoded in the QR URL, rather than reconstructing it.
                repeat(2) {
                    val response = mockMvc.get(requestUri).andReturn().awaitAsync().response
                    assertEquals(200, response.status, response.contentAsString)
                    assertEquals("application/oauth-authz-req+jwt", response.contentType)
                    val payload = JwsCompact(response.contentAsString).getPayload<JsonObject>().getOrThrow()
                    assertEquals(
                        clientId, payload.getValue("client_id").jsonPrimitive.content,
                        "$profileName, WRPAC=$selectedWrpacId",
                    )
                }
            }
        }
    }

    @Test
    fun `selected WRPAC determines device and DC API request signing certificate`() = runTest {
        val first = EphemeralKeyWithSelfSignedCert()
        val second = EphemeralKeyWithSelfSignedCert()
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(
                0 to AccessCertificateData("First", first, listOf(first.getCertificate()!!)),
                1 to AccessCertificateData("Second", second, listOf(second.getCertificate()!!)),
            )
        )
        val profile = createTransaction(
            ConstantIndex.CredentialRepresentation.SD_JWT,
            selectedWrpacId = 1,
        ).profiles.first { it.name == "HAIPd05" }
        val body = mockMvc.get("/transaction/get/${profile.id}") {
            accept = MediaType.ALL
        }.andReturn().awaitAsync().response.contentAsString

        assertEquals(second.getCertificate(), JwsCompact(body).jwsHeader.certificateChain?.leaf)

        val dcApiRequest = joseCompliantSerializer.decodeFromString<CredentialRequestOptions>(
            dcApiBody(profile.id, "?oid4vpMode=SIGNED&isoMdoc=false&encrypt=true")
        ).digital.requests.single() as DigitalCredentialGetRequest.OpenId4VpSigned
        assertEquals(second.getCertificate(), dcApiRequest.data.request.jwsHeader.certificateChain?.leaf)
    }

    @Test
    fun `DC API request carries the JWT WRPRC in verifier_info and its CWT in euWrprc`() = runTest {
        val wrpac = EphemeralKeyWithSelfSignedCert()
        val jwt = wrpac.getCertificate()!!.encodeToPEM().getOrThrow()
        val euWrprc = coseCompliantSerializer.encodeToByteArray(
            SignCose<ByteArray>(wrpac)(null, null, byteArrayOf(1, 2, 3), ByteArraySerializer()).getOrThrow()
        )
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(0 to AccessCertificateData("Selected", wrpac, listOf(wrpac.getCertificate()!!)))
        )
        Mockito.`when`(wrpCertificateStore.registrationCertificates).thenReturn(
            mapOf(0 to RegistrationCertificateData("Selected", jwt, euWrprc))
        )
        val profile = createTransaction(
            ConstantIndex.CredentialRepresentation.ISO_MDOC,
            selectedWrpacId = 0,
            selectedWrprcId = 0,
            profileName = "EUDIW2026",
        ).profiles.single()

        val requests = joseCompliantSerializer.decodeFromString<CredentialRequestOptions>(
            dcApiBody(profile.id, "?oid4vpMode=SIGNED&isoMdoc=true&encrypt=true")
        ).digital.requests
        val openId4VpRequest = requests.filterIsInstance<DigitalCredentialGetRequest.OpenId4VpSigned>().single()
        val verifierInfo = openId4VpRequest.data.request
            .getPayload<AuthenticationRequestParameters>().getOrThrow().verifierInfo
        // The JWT is sent base64url-encoded (ETSI TS 119 472-2 V1.3.1, OIDFVP-HAIP-COMMON-REQ-RO-16)
        assertEquals(RelyingPartyRegistrationCertificate(jwt = jwt).verifierInfo?.data, verifierInfo?.single()?.data)
        requests.filterIsInstance<DigitalCredentialGetRequest.IsoMdoc>().single().data
            .deviceRequest.docRequests.forEach {
                assertArrayEquals(euWrprc, it.itemsRequest.value.requestInfo?.euWrprc)
            }
    }

    @Test
    fun `DC API Annex C request carries readerAuth of the selected WRPAC and the CWT WRPRC`() = runTest {
        val wrpac = EphemeralKeyWithSelfSignedCert()
        val euWrprc = coseCompliantSerializer.encodeToByteArray(
            SignCose<ByteArray>(wrpac)(null, null, byteArrayOf(1, 2, 3), ByteArraySerializer()).getOrThrow()
        )
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(0 to AccessCertificateData("Selected", wrpac, listOf(wrpac.getCertificate()!!)))
        )
        Mockito.`when`(wrpCertificateStore.registrationCertificates).thenReturn(
            mapOf(0 to RegistrationCertificateData("Selected", null, euWrprc))
        )
        val profile = createTransaction(
            ConstantIndex.CredentialRepresentation.ISO_MDOC,
            selectedWrpacId = 0,
            selectedWrprcId = 0,
            profileName = "EUDIW2026",
        ).profiles.single()

        val requests = joseCompliantSerializer.decodeFromString<CredentialRequestOptions>(
            dcApiBody(profile.id, "?oid4vpMode=NONE&isoMdoc=true&encrypt=true")
        ).digital.requests
        val isoMdocRequest = requests.filterIsInstance<DigitalCredentialGetRequest.IsoMdoc>().single().data
        isoMdocRequest.deviceRequest.docRequests.forEach {
            assertArrayEquals(euWrprc, it.itemsRequest.value.requestInfo?.euWrprc)
        }
        val transcript = IsoMdocDcapiResponseBuilder.sessionTranscriptFor(
            RequestParametersFrom.IsoMdocDcApi(
                parameters = RequestParametersFrom.IsoMdocDcApi.IsoMdocRequestWrapper(isoMdocRequest),
                jsonString = "",
                callingOrigin = configuration.publicContext.toString(),
            )
        )
        val reader = ReaderAuthenticationVerifier().authenticate(isoMdocRequest.deviceRequest, transcript).getOrThrow()
        assertTrue(reader.unauthenticatedDocRequests.isEmpty(), "Every document request is reader authenticated")
        assertEquals(wrpac.getCertificate(), reader.chains.single().leaf)
    }

    @Test
    fun `DC API rejects offering a protocol the selected WRPRC has no encoding for`() = runTest {
        val wrpac = EphemeralKeyWithSelfSignedCert()
        val euWrprc = coseCompliantSerializer.encodeToByteArray(
            SignCose<ByteArray>(wrpac)(null, null, byteArrayOf(1, 2, 3), ByteArraySerializer()).getOrThrow()
        )
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(0 to AccessCertificateData("Selected", wrpac, listOf(wrpac.getCertificate()!!)))
        )
        Mockito.`when`(wrpCertificateStore.registrationCertificates).thenReturn(
            mapOf(0 to RegistrationCertificateData("Selected", null, euWrprc))
        )
        val profile = createTransaction(
            ConstantIndex.CredentialRepresentation.ISO_MDOC,
            selectedWrpacId = 0,
            selectedWrprcId = 0,
            profileName = "EUDIW2026",
        ).profiles.single()

        val response = dcApiResult(profile.id, "?oid4vpMode=SIGNED&isoMdoc=true&encrypt=true").response
        assertEquals(400, response.status)
        assertTrue(response.errorMessage!!.contains("JWT of the WRPRC"), response.errorMessage)
    }

    @Test
    fun `device flow request omits a WRPRC without a JWT`() = runTest {
        val wrpac = EphemeralKeyWithSelfSignedCert()
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(
            mapOf(0 to AccessCertificateData("Selected", wrpac, listOf(wrpac.getCertificate()!!)))
        )
        Mockito.`when`(wrpCertificateStore.registrationCertificates).thenReturn(
            mapOf(0 to RegistrationCertificateData("Selected", null, byteArrayOf(1, 2, 3)))
        )
        val profile = createTransaction(
            ConstantIndex.CredentialRepresentation.SD_JWT,
            selectedWrpacId = 0,
            selectedWrprcId = 0,
            profileName = "HAIPd05",
        ).profiles.single()

        val requestObject = mockMvc.get("/transaction/get/${profile.id}") {
            accept = MediaType.ALL
        }.andReturn().awaitAsync().response.contentAsString
        assertNull(JwsCompact(requestObject).getPayload<AuthenticationRequestParameters>().getOrThrow().verifierInfo)
    }

    @Test
    fun `unknown WRPAC selection is rejected before publishing a wallet URL`() = runTest {
        Mockito.`when`(wrpCertificateStore.accessCertificates).thenReturn(emptyMap())

        val response = createTransaction(
            ConstantIndex.CredentialRepresentation.SD_JWT,
            selectedWrpacId = 42,
            profileName = "HAIPd05",
        )

        assertTrue(response.profiles.isEmpty())
    }

    /** Requests the given name of an [AtomicAttribute2023] credential of [representation]. */
    private fun presentation(representation: ConstantIndex.CredentialRepresentation) = PresentationRequestDto(
        listOf(
            when (representation) {
                ConstantIndex.CredentialRepresentation.ISO_MDOC -> CredentialDto.Mdoc(
                    id = "atomic",
                    docType = AtomicAttribute2023.isoDocType,
                    claims = MdocClaimsDto.All(
                        listOf(ElementReference(AtomicAttribute2023.isoNamespace, AtomicAttribute2023.CLAIM_GIVEN_NAME))
                    ),
                )

                ConstantIndex.CredentialRepresentation.SD_JWT -> CredentialDto.SdJwt(
                    id = "atomic",
                    vct = AtomicAttribute2023.sdJwtType,
                    claims = JsonClaimsDto.All(listOf(DCQLClaimsPathPointer(AtomicAttribute2023.CLAIM_GIVEN_NAME))),
                )

                ConstantIndex.CredentialRepresentation.PLAIN_JWT -> error("Not requested in these tests")
            }
        )
    )

    private suspend fun createTransaction(
        representation: ConstantIndex.CredentialRepresentation,
        dcApiOrigin: String? = null,
        selectedWrpacId: Int? = null,
        selectedWrprcId: Int? = null,
        profileName: String? = null,
    ): TransactionResponse {
        val result = mockMvc.post("/transaction/create") {
            content = Json.encodeToString(
                TransactionRequest(
                    presentation = presentation(representation),
                    dcApiOrigin = dcApiOrigin,
                    selectedWrpacId = selectedWrpacId,
                    selectedWrprcId = selectedWrprcId,
                    profileName = profileName,
                )
            )
            contentType = MediaType.APPLICATION_JSON
            accept = MediaType.APPLICATION_JSON
        }.andReturn().awaitAsync()
        return Json.decodeFromString(result.response.contentAsString)
    }

    private fun dcApiResult(id: String, query: String): MvcResult =
        mockMvc.get("/transaction/get/dcapi/$id$query") { accept = MediaType.ALL }.andReturn().awaitAsync()

    private fun dcApiBody(id: String, query: String): String = dcApiResult(id, query).let {
        assertEquals(200, it.response.status, it.response.contentAsString)
        it.response.contentAsString
    }

    private suspend fun runProcess(
        representation: ConstantIndex.CredentialRepresentation = ConstantIndex.CredentialRepresentation.SD_JWT,
        profileName: String? = null,
        selectedWrpacId: Int? = null,
        selectedWrprcId: Int? = null,
        issuerKey: EphemeralKeyWithSelfSignedCert = TestTrust.issuerKey,
        expiration: Instant = Clock.System.now() + 1.minutes,
        revoke: Boolean = false,
    ): ProcessResult {
        val givenName = uuid4().toString()
        val transactionResponse = createTransaction(
            representation,
            selectedWrpacId = selectedWrpacId,
            selectedWrprcId = selectedWrprcId,
        )

        val holderKey = EphemeralKeyWithoutCert()
        val holder = HolderAgent(holderKeyResolver = HolderKeyResolver.single(holderKey))
        val (issuer, statusListAgent) = TestTrust.issuer(issuerKey)
        val issued = issuer.issueCredential(
            credentialToBeIssued(representation, givenName, holderKey.publicKey, expiration)
        ).getOrThrow()
        if (revoke) statusListAgent.revoke(issued)
        // The wallet stores what the verifier is to reject, e.g. an expired, revoked or untrusted credential
        val stored = holder.storeCredentialBoundTo(
            credential = issued.toStoreCredentialInput(),
            policy = ValidationPolicy(
                trust = TrustPolicy.IntegrityOnly,
                status = StatusPolicy.Skip,
                timeLeeway = 5.minutes,
                requireTimeliness = false,
            ),
            expectedHolderKeys = setOf(holderKey.publicKey),
        ).getOrThrow()
        checkNotNull(stored.storedEntry) { "The wallet did not store the credential: ${stored.validation}" }
        val wallet = OpenId4VpProtocolClient(OpenId4VpHolder(holder = holder))
        val selectedProfile = profileName?.let { expectedProfileName ->
            transactionResponse.profiles.first { it.name == expectedProfileName }
        } ?: transactionResponse.profiles.first()
        val preparationState = wallet.prepareAuthorizationResponse(selectedProfile.url).sendWithMockMvc()
        val authenticationResponseResult = wallet.openId4VpHolder
            .finalizeAuthorizationResponse(preparationState).getOrThrow()

        authenticationResponseResult as AuthenticationResponseResult.Post
        val acknowledgement = mockMvc.post(authenticationResponseResult.url) {
            contentType = MediaType.APPLICATION_FORM_URLENCODED
            authenticationResponseResult.params.forEach {
                param(it.key, it.value)
            }
        }.andReturn().awaitAsync()

        assertEquals(200, acknowledgement.response.status)
        assertEquals("application/json", acknowledgement.response.contentType)
        assertEquals("no-store", acknowledgement.response.getHeader("Cache-Control"))
        val success = joseCompliantSerializer.decodeFromString<OpenId4VpSuccess>(acknowledgement.response.contentAsString)
        assertEquals(
            configuration.publicContext.appendPath(Paths.CustomerSuccessUrl) + "?id=${selectedProfile.id}",
            success.redirectUri,
        )

        return ProcessResult(checkNotNull(transactionStore.getApiItem(selectedProfile.id)), givenName)
    }

    /** Sends the requests of this exchange, i.e. fetches request objects, to the relying party. */
    private suspend fun <T> HttpExchange<T>.sendWithMockMvc(): T {
        var step = next().getOrThrow()
        while (step is HttpStep.Send) {
            val request = step.request
            assertTrue(request is ProtocolRequest.RequestObject, request.toString())
            assertEquals(HttpMethod.Get, request.http.method)
            val response = mockMvc.get(request.http.url).andReturn().awaitAsync().response
            assertEquals(200, response.status)
            assertEquals("application/oauth-authz-req+jwt", response.contentType)
            step = next(
                ReceivedHttpResponse(
                    status = HttpStatusCode.fromValue(response.status),
                    headers = headersOf(HttpHeaders.ContentType, response.contentType!!),
                    body = response.contentAsString,
                )
            ).getOrThrow()
        }
        return (step as HttpStep.Done).value
    }

    private data class ProcessResult(val apiItem: ApiItem, val givenName: String)

    /** The response, its presentation, and its credential are accepted, and the claims shown. */
    private fun ProcessResult.assertAccepted(credentialType: String) {
        assertNull(apiItem.presentationError, apiItem.presentationError)
        val credential = apiItem.credentials.single()
        assertEquals(ValidationDecision.ACCEPTED, credential.decision, credential.error)
        assertEquals(credentialType, credential.credentialType)
        assertEquals(givenName, credential.getClaim(AtomicAttribute2023.CLAIM_GIVEN_NAME))
        assertNull(credential.error)

        val response = checkNotNull(apiItem.validation)
        assertEquals("protocolResponse", response.kind)
        assertEquals(ValidationDecision.ACCEPTED, response.decision)
        val presentation = response.children.single()
        assertEquals("presentation", presentation.kind)
        assertTrue(presentation.title.startsWith("Presentation for query"), presentation.title)
        assertEquals(ValidationDecision.ACCEPTED, presentation.decision)
        val credentialNode = presentation.children.single()
        assertEquals("credential", credentialNode.kind)
        assertEquals("Credential $credentialType", credentialNode.title)
        assertEquals(ValidationDecision.ACCEPTED, credentialNode.decision)
        assertTrue(credentialNode.checks.all { it.satisfied }, credentialNode.toString())
        assertTrue(credentialNode.check("issuerTrust").subject!!.contains(TestTrust.SOURCE))
        assertEquals(OutcomeView.PASSED, credentialNode.check("status.mechanisms[0]").outcome)
    }

    /**
     * The credential is rejected, so neither claims are shown nor the response is accepted, as the request can not be
     * satisfied without it; returns the report of the credential.
     */
    private fun ProcessResult.assertRejected(credentialType: String): ValidationNodeView {
        val credential = apiItem.credentials.single()
        assertEquals(ValidationDecision.REJECTED, credential.decision)
        assertEquals(credentialType, credential.credentialType)
        assertNull(credential.allFields)
        assertNotNull(credential.error)
        assertNull(credential.getClaim(AtomicAttribute2023.CLAIM_GIVEN_NAME))

        val response = checkNotNull(apiItem.validation)
        assertEquals(ValidationDecision.REJECTED, response.decision)
        assertEquals(OutcomeView.FAILED, response.check("submissionRequirements").outcome)
        assertNotNull(apiItem.presentationError)
        val presentation = response.children.single()
        assertEquals(ValidationDecision.REJECTED, presentation.decision)
        return presentation.children.single().also {
            assertEquals(ValidationDecision.REJECTED, it.decision)
            assertTrue(it.checks.any { check -> !check.satisfied }, it.toString())
        }
    }

    private fun ValidationNodeView.check(name: String) = checks.single { it.name == name }

    private fun StatusListAgent.revoke(issued: Issuer.IssuedCredential) {
        val reference = when (issued) {
            is Issuer.IssuedCredential.Iso -> issued.issuerSigned.issuerAuth.payload?.status
            is Issuer.IssuedCredential.VcSdJwt -> issued.sdJwtVc.statusElement
            else -> null
        } as StatusListInfo
        assertTrue(revokeCredentialByIndex(reference.uri.string.substringAfterLast('/').toInt(), reference.index))
    }

    private fun credentialToBeIssued(
        representation: ConstantIndex.CredentialRepresentation,
        givenName: String,
        subjectPublicKey: CryptoPublicKey,
        expiration: Instant,
    ): CredentialToBeIssued = when (representation) {
        ConstantIndex.CredentialRepresentation.ISO_MDOC -> CredentialToBeIssued.Iso(
            issuerSignedItems = listOf(
                IssuerSignedItem(
                    digestId = 0U,
                    random = Random.nextBytes(16),
                    elementIdentifier = AtomicAttribute2023.CLAIM_GIVEN_NAME,
                    elementValue = givenName,
                )
            ),
            expiration = expiration,
            scheme = AtomicAttribute2023,
            subjectPublicKey = subjectPublicKey,
            userInfo = dummyUserInfo(),
        )

        else -> CredentialToBeIssued.VcSd(
            claims = listOf(ClaimToBeIssued(AtomicAttribute2023.CLAIM_GIVEN_NAME, givenName)),
            expiration = expiration,
            scheme = AtomicAttribute2023,
            subjectPublicKey = subjectPublicKey,
            userInfo = dummyUserInfo(),
        )
    }

    private fun dummyUserInfo() =
        OidcUserInfoExtended.fromJsonObject(buildJsonObject { put("sub", "foo") }).getOrThrow()

    private fun MvcResult.awaitAsync(): MvcResult =
        if (request.isAsyncStarted) mockMvc.perform(asyncDispatch(this)).andReturn() else this
}
