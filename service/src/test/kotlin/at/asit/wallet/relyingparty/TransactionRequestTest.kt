package at.asit.wallet.relyingparty

import at.asitplus.data.NonEmptyList.Companion.nonEmptyListOf
import at.asitplus.iso.ElementReference
import at.asitplus.signum.indispensable.asn1.Asn1EncapsulatingOctetString
import at.asitplus.signum.indispensable.asn1.KnownOIDs
import at.asitplus.signum.indispensable.asn1.encoding.Asn1
import at.asitplus.signum.indispensable.asn1.subjectKeyIdentifier
import at.asitplus.signum.indispensable.io.Base64UrlStrict
import at.asitplus.signum.indispensable.pki.X509CertificateExtension
import at.asitplus.wallet.lib.agent.EphemeralKeyWithSelfSignedCert
import io.kotest.matchers.string.shouldContain
import io.matthewnelson.encoding.core.Encoder.Companion.encodeToString
import kotlin.random.Random
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.IndexSegment
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.NameSegment
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.NullSegment
import at.asitplus.openid.dcql.DCQLCredentialQueryIdentifier
import at.asitplus.openid.dcql.DCQLCredentialQueryList
import at.asitplus.openid.dcql.DCQLJwtVcCredentialMetadataAndValidityConstraints
import at.asitplus.openid.dcql.DCQLJwtVcCredentialQuery
import at.asitplus.openid.dcql.DCQLQuery
import at.asitplus.wallet.lib.ClaimSelection
import at.asitplus.wallet.lib.RequestedCredential
import at.asitplus.wallet.lib.data.ConstantIndex
import at.asitplus.wallet.lib.data.MdocClaimReference
import at.asitplus.wallet.lib.openid.CredentialPresentationRequestBuilder
import com.benasher44.uuid.uuid4
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class TransactionRequestTest {
    @Test
    fun `WRPAC selection zero is serialized and deserialized`() {
        val encoded = Json.encodeToJsonElement(
            TransactionRequest.serializer(),
            TransactionRequest(
                selectedWrpacId = 0, dcqlQuery = DCQLQuery(
                    credentials = DCQLCredentialQueryList(
                        DCQLJwtVcCredentialQuery(
                            id = DCQLCredentialQueryIdentifier(uuid4().toString()),
                            meta = DCQLJwtVcCredentialMetadataAndValidityConstraints(
                                typeValues = nonEmptyListOf(listOfNotNull(ConstantIndex.AtomicAttribute2023.vcType))
                            ),
                        )
                    )
                )
            ),
        ).jsonObject

        encoded.getValue("selectedWrpacId").jsonPrimitive.content shouldBe "0"
        Json.decodeFromJsonElement(TransactionRequest.serializer(), encoded).selectedWrpacId shouldBe 0
    }

    @Test
    fun `claims are requested by their claims path pointers`() = runTest {
        // No metadata registry is registered here, so resolution falls back to a generic SD-JWT scheme; this test only
        // exercises how the selected claims are turned into the claims of the DCQL query.
        val paths = sdJwtQueryPaths(
            """[["family_name"], ["address", "street_address"], ["nationalities", null], ["degrees", 0, "type"]]"""
        )

        paths shouldContainExactly listOf(
            listOf(NameSegment("family_name")),
            listOf(NameSegment("address"), NameSegment("street_address")),
            listOf(NameSegment("nationalities"), NullSegment),
            listOf(NameSegment("degrees"), IndexSegment(0u), NameSegment("type")),
        )
    }

    @Test
    fun `a claim name with a dot is one name`() = runTest {
        sdJwtQueryPaths("""[["address.street_address"]]""") shouldContainExactly listOf(
            listOf(NameSegment("address.street_address")),
        )
    }

    @Test
    fun `mdoc data elements are requested in their name space`() = runTest {
        val mdoc = Json.decodeFromString<CredentialDto>(
            """{
              "format": "mso_mdoc",
              "id": "mdl",
              "docType": "org.iso.18013.5.1.mDL",
              "claims": {
                "type": "all",
                "required": [["org.iso.18013.5.1", "family_name"], ["org.iso.18013.5.1.aamva", "DHS_compliance"]]
              }
            }"""
        ).toRequestedCredential() as RequestedCredential.Mdoc

        (mdoc.claims as ClaimSelection.All).required shouldContainExactly setOf(
            MdocClaimReference("org.iso.18013.5.1", "family_name"),
            MdocClaimReference("org.iso.18013.5.1.aamva", "DHS_compliance"),
        )
    }

    @Test
    fun `an mdoc data element without its name space is rejected`() {
        shouldThrow<IllegalArgumentException> {
            Json.decodeFromString<CredentialDto>(
                """{"format": "mso_mdoc", "id": "mdl", "docType": "org.iso.18013.5.1.mDL",
                   "claims": {"type": "all", "required": [["family_name"]]}}"""
            )
        }
    }

    @Test
    fun `claims as dotted strings are rejected`() {
        shouldThrow<SerializationException> {
            Json.decodeFromString<CredentialDto>(
                """{"format": "dc+sd-jwt", "id": "pid", "vct": "urn:eudi:pid:1",
                   "claims": {"type": "all", "required": ["address.street_address"]}}"""
            )
        }
    }

    private suspend fun sdJwtQueryPaths(required: String) = CredentialPresentationRequestBuilder(
        Json.decodeFromString<CredentialDto>(
            """{"format": "dc+sd-jwt", "id": "pid", "vct": "urn:eudi:pid:1",
               "claims": {"type": "all", "required": $required}}"""
        ).toRequestedCredential()
    ).toDCQLRequest().dcqlQuery.credentials.first().claims.shouldNotBeNull().map { it.path.toList() }

    @Test
    fun `trusted authorities are requested by their subject key identifiers over DCQL and ISO`() = runTest {
        val keyIdentifier = Random.nextBytes(20)
        val authority = EphemeralKeyWithSelfSignedCert(
            extensions = listOf(
                X509CertificateExtension(
                    oid = KnownOIDs.subjectKeyIdentifier,
                    value = Asn1EncapsulatingOctetString(listOf(Asn1.OctetString(keyIdentifier))),
                )
            )
        ).getCertificate().shouldNotBeNull()
        val presentation = PresentationRequestDto(
            listOf(
                CredentialDto.Mdoc(
                    id = "pid",
                    docType = "eu.europa.ec.eudi.pid.1",
                    claims = MdocClaimsDto.All(listOf(ElementReference("eu.europa.ec.eudi.pid.1", "family_name"))),
                    trustedAuthorities = listOf("authority"),
                )
            )
        ).toRequestedPresentation { ids ->
            ids shouldContainExactly listOf("authority")
            setOf(authority)
        }

        val dcqlQuery = CredentialPresentationRequestBuilder(presentation).toDCQLRequest().dcqlQuery
        Json.encodeToString(dcqlQuery) shouldContain keyIdentifier.encodeToString(Base64UrlStrict)
        presentation.toDeviceRequest().docRequests.single().itemsRequest.value.requestInfo
            .shouldNotBeNull().issuerIdentifiers.shouldNotBeNull().single() shouldBe keyIdentifier
    }

    @Test
    fun `unknown trusted authorities are rejected`() = runTest {
        shouldThrow<IllegalArgumentException> {
            PresentationRequestDto(
                listOf(CredentialDto.SdJwt(id = "pid", vct = "urn:eudi:pid:1", trustedAuthorities = listOf("unknown")))
            ).toRequestedPresentation()
        }
    }

    @Test
    fun deserializationWorks() {
        val tmp = """{
          "dcqlQuery": {
          "credentials": [
            {
              "id": "41f55fc2-c938-4c0b-90c6-df7416f98e24",
              "meta": {
                "vct_values": [
                  "urn:eudi:pid:1"
                ]
              },
              "claims": [
                {
                  "path": [
                    "family_name"
                  ]
                },
                {
                  "path": [
                    "given_name"
                  ]
                },
                {
                  "path": [
                    "birthdate"
                  ]
                },
                {
                  "path": [
                    "nationalities"
                  ]
                },
                {
                  "path": [
                    "date_of_expiry"
                  ]
                },
                {
                  "path": [
                    "issuing_authority"
                  ]
                },
                {
                  "path": [
                    "issuing_country"
                  ]
                }
              ],
              "format": "dc+sd-jwt"
            },
            {
              "id": "732064b3-fed2-4d74-9fff-f7e7fef62ad3",
              "meta": {
                "doctype_value": "eu.europa.ec.eudi.pid.1"
              },
              "claims": [
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "family_name"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "given_name"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "birth_date"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "nationality"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "expiry_date"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "issuing_authority"
                  ]
                },
                {
                  "path": [
                    "eu.europa.ec.eudi.pid.1",
                    "issuing_country"
                  ]
                }
              ],
              "format": "mso_mdoc"
            }
          ],
          "credential_sets": [
            {
              "options": [
                ["41f55fc2-c938-4c0b-90c6-df7416f98e24"],
                ["732064b3-fed2-4d74-9fff-f7e7fef62ad3"]
              ]
            }
          ]
        }
        }"""
        val dcqlQuery = Json.decodeFromString<TransactionRequest>(tmp).dcqlQuery.shouldNotBeNull()
        dcqlQuery.credentials shouldHaveSize 2
        dcqlQuery.credentialSets.shouldNotBeNull() shouldHaveSize 1
        dcqlQuery.credentialSets.shouldNotBeNull().first().options shouldHaveSize 2
        dcqlQuery.credentialSets.shouldNotBeNull().first().options.forEach {
            it shouldHaveSize 1
        }
    }

    @Test
    fun `a transaction requests either a presentation or a DCQL query`() = runTest {
        shouldThrow<IllegalArgumentException> {
            Json.decodeFromString<TransactionRequest>("{}").toRequestSource()
        }
        shouldThrow<IllegalArgumentException> {
            TransactionRequest(
                presentation = PresentationRequestDto(listOf(CredentialDto.SdJwt(id = "pid", vct = "urn:eudi:pid:1"))),
                dcqlQuery = DCQLQuery(
                    credentials = DCQLCredentialQueryList(
                        DCQLJwtVcCredentialQuery(
                            id = DCQLCredentialQueryIdentifier("vc"),
                            meta = DCQLJwtVcCredentialMetadataAndValidityConstraints(
                                typeValues = nonEmptyListOf(listOfNotNull(ConstantIndex.AtomicAttribute2023.vcType))
                            ),
                        )
                    )
                ),
            ).toRequestSource()
        }
    }
}
