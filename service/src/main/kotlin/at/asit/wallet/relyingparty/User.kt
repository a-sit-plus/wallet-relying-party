package at.asit.wallet.relyingparty

import at.asitplus.openid.dcql.DCQLIsoMdocCredentialQuery
import at.asitplus.wallet.eupid.EuPidDataElements
import at.asitplus.wallet.eupidsdjwt.EuPidSdJwtDataElements
import at.asitplus.wallet.lib.data.CredentialToJsonConverter
import at.asitplus.wallet.lib.openid.AuthnResponseResult
import at.asitplus.wallet.lib.openid.DcApiResponseResult
import at.asitplus.wallet.lib.openid.Iso180137AnnexCError
import at.asitplus.wallet.lib.openid.Iso180137AnnexCWrapper
import at.asitplus.wallet.lib.validation.CredentialChecks
import at.asitplus.wallet.lib.validation.PresentationValidationResult
import at.asitplus.wallet.lib.validation.ValidatedCredential
import at.asitplus.wallet.lib.data.VcDataModelConstants
import at.asitplus.wallet.lib.validation.ValidationDecision
import at.asitplus.wallet.mdl.MobileDrivingLicenceDataElements
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.springframework.security.core.AuthenticatedPrincipal
import java.time.Instant

@Serializable
data class User(
    val credentials: Collection<ApiItemCredential>?,
    val presentationError: String?,
    val validation: ValidationNodeView? = null,
    val credentialSets: List<ApiItemCredentialSet>? = null,
) : AuthenticatedPrincipal {
    @Transient
    val apiItem = ApiItem(
        imageDataBase64 = credentials?.firstNotNullOfOrNull { it.getPortrait() }?.toImage(),
        timestamp = Instant.now().toEpochMilli(),
        presentationError = presentationError,
        credentials = credentials ?: listOf(),
        validation = validation,
        credentialSets = credentialSets,
    )

    override fun getName(): String =
        listOfNotNull(
            credentials?.firstNotNullOfOrNull { it.getGivenName() },
            credentials?.firstNotNullOfOrNull { it.getFamilyName() },
        ).joinToString(" ")

    override fun toString(): String = "User(apiItem=$apiItem)"
}

private fun String?.toImage() = this?.let { "data:image;base64,${it.replace("-", "+").replace("_", "/")}" }

private fun ApiItemCredential.getPortrait() = getClaim(EuPidDataElements.PORTRAIT)
    ?: getClaim(EuPidSdJwtDataElements.PORTRAIT)
    ?: getClaim(MobileDrivingLicenceDataElements.PORTRAIT)

private fun ApiItemCredential.getFamilyName() = getClaim(EuPidDataElements.FAMILY_NAME)
    ?: getClaim(EuPidSdJwtDataElements.FAMILY_NAME)
    ?: getClaim(MobileDrivingLicenceDataElements.FAMILY_NAME)

private fun ApiItemCredential.getGivenName() = getClaim(EuPidDataElements.GIVEN_NAME)
    ?: getClaim(EuPidSdJwtDataElements.GIVEN_NAME)
    ?: getClaim(MobileDrivingLicenceDataElements.GIVEN_NAME)

fun ApiItemCredential.getClaim(claim: String) = allFields?.entries
    ?.firstOrNull { it.key == claim }?.value
    ?.let {
        when (it) {
            is JsonPrimitive -> it.content
            else -> it.toString()
        }
    }

/**
 * The result of the wallet's response to the request of [source]: the claims of every accepted presentation, the
 * reason of every rejected one, the report with every check, as decided under the policy of the verifier, and the
 * credential sets of the request with the option it satisfies.
 */
fun DcApiResponseResult.convertToUser(source: RequestSource): User = when (this) {
    is AuthnResponseResult.Success -> presentationValidations.flatMap { (queryId, validations) ->
        validations.flatMap { it.toApiItemCredentials(queryId.string) }
    }.let { credentials ->
        User(
            credentials = credentials,
            presentationError = validationReport.rejectionSummary(),
            validation = validationReport.toView(
                childTitles = presentationValidations.flatMap { (queryId, validations) ->
                    validations.map { "Presentation for query '${queryId.string}'" }
                },
            ),
            credentialSets = source.credentialSets()?.satisfiedBy(credentials.acceptedQueryIds()),
        )
    }

    // Wallet-controlled text, escaped by the frontend when displaying it
    is AuthnResponseResult.Error -> User(
        credentials = null,
        presentationError = listOfNotNull("Wallet error: ${error.error}", error.errorDescription).joinToString(", "),
    )

    // The documents do not tell which document request they answer, so each gets the query of its docType, if only
    // one query requests it
    is Iso180137AnnexCWrapper -> source.mdocQueryIds().let { queryIds ->
        val documents = presentationValidations.map { validation ->
            validation.toApiItemCredentials(queryId = null).map { it.copy(queryId = queryIds[it.credentialType]) }
        }
        val credentials = documents.flatten()
        User(
            credentials = credentials,
            presentationError = validationReport.rejectionSummary(),
            validation = validationReport.toView(
                childTitles = documents.mapIndexed { index, document ->
                    "Document ${index + 1}" + (document.firstOrNull()?.queryId?.let { " for query '$it'" } ?: "")
                },
            ),
            credentialSets = source.credentialSets()?.satisfiedBy(credentials.acceptedQueryIds()),
        )
    }

    is Iso180137AnnexCError -> User(
        credentials = null,
        presentationError = "Wallet error: device response status $status",
    )
}

/**
 * The credential sets [source] requested, `null` if it requested every credential without a purpose: those of a typed
 * request, with their purposes, and the DCQL credential sets of a raw query.
 */
internal fun RequestSource.credentialSets(): List<ApiItemCredentialSet>? = when (this) {
    is RequestSource.Typed -> presentation.sets
        .takeIf { dcqlRequest.dcqlQuery.credentialSets != null || it.any { set -> set.purposeHints.isNotEmpty() } }
        ?.map { set ->
            ApiItemCredentialSet(
                required = set.required,
                purposeHints = set.purposeHints,
                options = set.options.map { option -> option.map { it.id } },
            )
        }

    is RequestSource.RawDcql -> dcqlRequest.dcqlQuery.credentialSets?.map { set ->
        ApiItemCredentialSet(required = set.required, options = set.options.map { option -> option.map { it.string } })
    }
}

/** These sets, each with the first option all credentials of which are among the [accepted] queries. */
internal fun List<ApiItemCredentialSet>.satisfiedBy(accepted: Set<String>): List<ApiItemCredentialSet> = map { set ->
    set.copy(satisfiedOption = set.options.indexOfFirst { accepted.containsAll(it) }.takeIf { it >= 0 })
}

/** The IDs of the queries [ValidationDecision.ACCEPTED] credentials answer. */
private fun List<ApiItemCredential>.acceptedQueryIds(): Set<String> =
    filter { it.decision == ValidationDecision.ACCEPTED }.mapNotNullTo(mutableSetOf()) { it.queryId }

/** The IDs of the mdoc credential queries [source] requested by their docType, of docTypes only one query requests. */
internal fun RequestSource.mdocQueryIds(): Map<String, String> = dcqlRequest.dcqlQuery.credentials
    .filterIsInstance<DCQLIsoMdocCredentialQuery>()
    .groupBy { it.meta.doctypeValue }
    .filterValues { it.size == 1 }
    .mapValues { (_, queries) -> queries.single().id.string }

/**
 * The credentials of an accepted presentation with their claims, or for a rejected one a single entry telling why,
 * typed by the credential type its first credential report names, if any.
 */
private fun PresentationValidationResult.toApiItemCredentials(
    queryId: String?,
): List<ApiItemCredential> = presentation?.credentials?.map {
    ApiItemCredential(
        queryId = queryId,
        allFields = it.claims(),
        credentialType = it.credentialIdentifier,
        decision = ValidationDecision.ACCEPTED,
    )
} ?: listOf(
    ApiItemCredential(
        queryId = queryId,
        credentialType = report.children.firstNotNullOfOrNull {
            (it.checks as? CredentialChecks)?.issuerTrust?.credentialIdentifier
        },
        decision = ValidationDecision.REJECTED,
        error = rejection()?.describe(),
    )
)

/**
 * The signed type of this credential: the `vct` of an SD-JWT VC, the `docType` of an ISO mdoc, or the only type of a
 * VC-JWT other than `VerifiableCredential`, `null` if it has several.
 */
private val ValidatedCredential.credentialIdentifier: String?
    get() = when (this) {
        is ValidatedCredential.SdJwtVc -> credential.verifiableCredentialType
        is ValidatedCredential.IsoMdoc -> issuerSigned.issuerAuth.payload?.docType
        is ValidatedCredential.VcJwt -> credential.vc.type
            .filter { it != VcDataModelConstants.VERIFIABLE_CREDENTIAL }
            .singleOrNull()
    }

/**
 * Claims to display: the elements of all namespaces of an mdoc in one object, as type metadata lists them, and the
 * claims about the subject of a VC-JWT, whose JSON is the whole VC (OpenID4VP 1.0, B.1.2).
 */
private fun ValidatedCredential.claims(): JsonObject = CredentialToJsonConverter.toJsonElement(this).let { claims ->
    when (this) {
        is ValidatedCredential.IsoMdoc -> buildJsonObject {
            claims.values.forEach { namespace -> namespace.jsonObject.forEach { put(it.key, it.value) } }
        }

        is ValidatedCredential.VcJwt -> claims[VcDataModelConstants.CREDENTIAL_SUBJECT] as? JsonObject ?: claims
        is ValidatedCredential.SdJwtVc -> claims
    }
}
