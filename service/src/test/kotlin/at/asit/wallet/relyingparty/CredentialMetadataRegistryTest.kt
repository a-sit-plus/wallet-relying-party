package at.asit.wallet.relyingparty

import at.asitplus.iso.ElementReference
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment
import at.asitplus.wallet.lib.ClaimSelection
import at.asitplus.wallet.lib.RequestedCredential
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation.ISO_MDOC
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation.SD_JWT
import at.asitplus.wallet.lib.ktor.openid.RemoteCredentialMetadataRegistry
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch

/**
 * Verifies that the registry works against the cached type metadata documents in `src/test/resources` (served by
 * [CachedTypeMetadataConfiguration]) — i.e. that the snapshot is complete, parses, and matches [CredentialCatalog].
 */
@SpringBootTest
@AutoConfigureMockMvc
class CredentialMetadataRegistryTest {

    @Autowired
    private lateinit var registry: RemoteCredentialMetadataRegistry

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `every catalog entry resolves from the cached documents`() = runTest {
        CredentialCatalog.entries.forEach { entry ->
            val resolved = registry.findEntry(entry.identifier, entry.representation)
            assertNotNull(resolved) { "${entry.identifier}: no cached document for ${entry.fileName}" }
            assertEquals(entry.vct, resolved!!.metadata.vct.string) { "${entry.fileName}: vct mismatch" }
        }
    }

    @Test
    fun `only mandatory claims of the PID are requested by default`() = runTest {
        requestedPaths("urn:eudi:pid:1", SD_JWT) shouldContainExactlyInAnyOrder listOf(
            listOf("family_name"),
            listOf("given_name"),
            listOf("birthdate"),
            listOf("nationalities"),
            listOf("date_of_expiry"),
            listOf("issuing_authority"),
            listOf("issuing_country"),
        )
        requestedPaths("eu.europa.ec.eudi.pid.1", ISO_MDOC) shouldContainExactlyInAnyOrder listOf(
            "family_name", "given_name", "birth_date", "nationality", "expiry_date", "issuing_authority", "issuing_country"
        ).map { listOf("eu.europa.ec.eudi.pid.1", it) }
    }

    @Test
    fun `only mandatory claims of other credentials are requested by default`() = runTest {
        requestedPaths("eu.europa.ec.av.1", ISO_MDOC) shouldContainExactlyInAnyOrder listOf(
            listOf("eu.europa.ec.av.1", "age_over_18"),
        )
        // Mandatory claims within mandatory objects are requested with their object
        requestedPaths("urn:eudi:ehic:1", SD_JWT) shouldContainExactlyInAnyOrder listOf(
            "issuing_country", "personal_administrative_number", "issuing_authority", "authentic_source",
            "document_number", "date_of_issuance", "date_of_expiry", "starting_date", "ending_date",
        ).map { listOf(it) }
    }

    @Test
    fun `selected claims are requested instead of the mandatory claims`() = runTest {
        requestedPaths(
            "urn:eudi:pid:1", SD_JWT, listOf(DCQLClaimsPathPointer("address", "street_address"))
        ) shouldContainExactlyInAnyOrder listOf(
            listOf("address", "street_address"),
        )
    }

    /** The requested claims as names: for an mdoc its name space and data element identifier. */
    private suspend fun requestedPaths(
        credentialType: String,
        representation: CredentialRepresentation,
        attributes: List<DCQLClaimsPathPointer>? = null,
    ): List<List<String>> {
        val credential = when (representation) {
            ISO_MDOC -> CredentialDto.Mdoc(
                id = "mdoc",
                docType = credentialType,
                claims = attributes?.let { paths ->
                    MdocClaimsDto.All(
                        paths.map { path -> path.toMdocClaimReference().let { ElementReference(it.namespace, it.claimName) } }
                    )
                },
            )

            else -> CredentialDto.SdJwt(
                id = "sd_jwt",
                vct = credentialType,
                claims = attributes?.let { JsonClaimsDto.All(it) },
            )
        }
        return when (val requested = credential.toRequestedCredential()) {
            is RequestedCredential.Mdoc -> (requested.claims as ClaimSelection.All).required
                .map { listOf(it.namespace, it.claimName) }

            is RequestedCredential.SdJwt -> (requested.claims as ClaimSelection.All).required
                .map { claim -> claim.path.map { (it as DCQLClaimsPathPointerSegment.NameSegment).name } }

            is RequestedCredential.VcJwt -> error("No VC-JWT in the catalog")
        }
    }

    @Test
    fun `login config is generated from the cached documents`() {
        val result = mockMvc.get("/js/login-config.js").andReturn()
        val body = (if (result.request.isAsyncStarted) mockMvc.perform(asyncDispatch(result)).andReturn() else result)
            .response.contentAsString
        CredentialCatalog.entries.forEach { entry ->
            assertTrue(body.contains("\"${entry.identifier}\"")) { "login config misses ${entry.identifier}" }
        }
        assertTrue(!body.contains("\"presentationMechanisms\"")) { "login config exposes a mechanism selector" }
    }

    @Test
    fun `login config lists claims by their claims path pointers`() {
        val result = mockMvc.get("/js/login-config.js").andReturn()
        val body = (if (result.request.isAsyncStarted) mockMvc.perform(asyncDispatch(result)).andReturn() else result)
            .response.contentAsString
        val config = Json.parseToJsonElement(body.removePrefix("export default ").removeSuffix(";")).jsonObject
        val attributes = config.getValue("schemeTypes").jsonArray.associate {
            it.jsonObject.getValue("value").jsonPrimitive.content to it.jsonObject.getValue("attributes").jsonArray
        }
        fun JsonArray.byPath(vararg path: String) = map { it.jsonObject }.single {
            it.getValue("path").jsonArray.map { segment -> segment.jsonPrimitive.content } == path.toList()
        }

        val streetAddress = attributes.getValue("urn:eudi:pid:1").byPath("address", "street_address")
        streetAddress.getValue("parent").jsonArray.map { it.jsonPrimitive.content } shouldBe listOf("address")
        assertTrue(streetAddress["value"] == null) { "a claim is not named by a dotted value: $streetAddress" }
        // the PID marks its claims as selectively disclosable ("allowed"), and mdoc data elements always are
        streetAddress.getValue("sd").jsonPrimitive.boolean shouldBe true
        val familyName = attributes.getValue("eu.europa.ec.eudi.pid.1")
            .byPath("eu.europa.ec.eudi.pid.1", "family_name")
        familyName.getValue("parent") shouldBe JsonNull
        familyName.getValue("sd").jsonPrimitive.boolean shouldBe true
    }
}
