package at.asit.wallet.relyingparty

import at.asitplus.openid.OpenId4VciClaimsPathPointerSegment
import at.asitplus.openid.OpenId4VciClaimsPathPointerSegmentIndex
import at.asitplus.openid.OpenId4VciClaimsPathPointerSegmentString
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment
import at.asitplus.openid.dcql.DCQLQuery
import at.asitplus.wallet.lib.RequestOptionsCredential
import at.asitplus.wallet.lib.data.AttributeIndex
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation
import at.asitplus.wallet.lib.data.CredentialScheme
import at.asitplus.wallet.lib.validation.requiredClaims
import kotlinx.serialization.Serializable

@Serializable
data class TransactionRequest(
    val dcqlQuery: DCQLQuery,
    val dcApiOrigin: String? = null,
    val selectedWrpacId: Int? = null,
    val selectedWrprcId: Int? = null,
    val profileName: String? = null,
)

@Serializable
data class TransactionRequestCredential(
    val credentialType: String? = null,
    val representation: String? = null,
    val attributes: List<String>? = null,
) {
    val format
        get() = CredentialRepresentation.entries.firstOrNull { it.name == representation }
            ?: CredentialRepresentation.SD_JWT

    suspend fun toRequestOptionsCredential(): RequestOptionsCredential {
        val scheme = resolveCredentialType()
        return RequestOptionsCredential(
            credentialScheme = scheme,
            representation = format,
            optionalAttributePaths = null,
            // All known credentials are selectively disclosable (per their type metadata), so request exactly what the
            // user selected, or only the mandatory claims of the credential type if nothing is selected.
            attributePaths = attributes?.ifEmpty { null }?.map { it.toClaimPath(format) }?.toSet()
                ?: scheme.mandatoryClaimPaths(),
        )
    }

    // EU PID (ISO) is the default credential when none is specified; its docType is the lookup identifier.
    private val identifier get() = credentialType ?: "eu.europa.ec.eudi.pid.1"

    private suspend fun resolveCredentialType(): CredentialScheme =
        AttributeIndex.resolveIdentifier(identifier, format)

    /**
     * The claims the type metadata describe as `mandatory`, e.g. `family_name`, `given_name`, `birthdate`, and
     * `nationalities` of the PID, without those required only within an optional claim, and without those within
     * another mandatory claim (`issuing_authority.id` within `issuing_authority`), which are requested with it.
     * `null`, i.e. no restrictions, for a type without mandatory claims.
     */
    private fun CredentialScheme.mandatoryClaimPaths(): Set<DCQLClaimsPathPointer>? {
        val paths = requiredClaims(identifier, format).claims
            .filter { it.condition == null }
            .map { it.path.toList() }
        return paths
            .filterNot { path -> paths.any { it.size < path.size && path.take(it.size) == it } }
            .map { it.toDCQLClaimsPathPointer() }
            .toSet()
            .ifEmpty { null }
    }

    private fun List<OpenId4VciClaimsPathPointerSegment?>.toDCQLClaimsPathPointer() = DCQLClaimsPathPointer(
        *map {
            when (it) {
                is OpenId4VciClaimsPathPointerSegmentString -> DCQLClaimsPathPointerSegment.NameSegment(it.string)
                is OpenId4VciClaimsPathPointerSegmentIndex -> DCQLClaimsPathPointerSegment.IndexSegment(it.uint)
                null -> DCQLClaimsPathPointerSegment.NullSegment
            }
        }.toTypedArray()
    )

    private fun String.toClaimPath(representation: CredentialRepresentation): DCQLClaimsPathPointer =
        when (representation) {
            // ISO mdoc data element identifiers are literal names;
            // single-segment paths are prefixed with the scheme's isoNamespace by VC-K
            CredentialRepresentation.ISO_MDOC -> DCQLClaimsPathPointer(this)
            // JSON-based credentials use dots as nested-claim shorthand, e.g. "address.formatted"
            else -> split(".").let { DCQLClaimsPathPointer(it.first(), *it.drop(1).toTypedArray()) }
        }
}

@Serializable
data class TransactionResponse(
    val profiles: Collection<TransactionProfile>,
)

@Serializable
data class TransactionProfile(
    val id: String,
    val name: String,
    val description: String,
    val label: String,
    val prefix: String,
    val png: String,
    val url: String,
    val dcApiUrl: String? = null,
    val supportedOptions: Set<SupportedOptions>,
) {
    override fun toString(): String {
        return "TransactionProfile(id='$id'," +
                " name='$name'," +
                " label='$label'," +
                " description='$description'," +
                " prefix='$prefix'," +
                " png='${png.take(16)}...'," +
                " url='$url'," +
                " dcApiUrl='$dcApiUrl'," +
                " supportedOptions='$supportedOptions')"
    }
}
