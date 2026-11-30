package at.asit.wallet.relyingparty

import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.openid.dcql.DCQLQuery
import at.asitplus.wallet.lib.ClaimSelection
import at.asitplus.wallet.lib.RequestedCredential
import at.asitplus.wallet.lib.data.AttributeIndex
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation
import at.asitplus.wallet.lib.data.CredentialScheme
import at.asitplus.wallet.lib.data.JsonClaimReference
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
    /**
     * The claims to request, as claims path pointers (OpenID4VP 1.0, 7.1): of an SD-JWT VC from the root of its
     * payload, e.g. `["address", "street_address"]`, of a VC-JWT from the root of the VC, e.g.
     * `["credentialSubject", "given_name"]`, and of an ISO mdoc as `[namespace, dataElementIdentifier]`.
     * Without any, the mandatory claims of the credential type are requested.
     */
    val attributes: List<DCQLClaimsPathPointer>? = null,
) {
    val format
        get() = CredentialRepresentation.entries.firstOrNull { it.name == representation }
            ?: CredentialRepresentation.SD_JWT

    /**
     * The credential to request with every claim of [attributes], or, without any, the mandatory claims of the
     * credential type: all known credentials are selectively disclosable (per their type metadata).
     */
    suspend fun toRequestedCredential(): RequestedCredential {
        val scheme = resolveCredentialType()
        val paths = attributes?.ifEmpty { null }?.toSet() ?: scheme.mandatoryClaimPaths()
        return when (format) {
            CredentialRepresentation.ISO_MDOC -> RequestedCredential.Mdoc(
                docType = requireNotNull(scheme.isoDocType) { "$identifier has no ISO docType" },
                claims = ClaimSelection.All(paths.mapTo(linkedSetOf()) { it.toMdocClaimReference() }),
            )

            CredentialRepresentation.SD_JWT -> RequestedCredential.SdJwt(
                vct = requireNotNull(scheme.sdJwtType) { "$identifier has no SD-JWT VC type" },
                claims = ClaimSelection.All(paths.mapTo(linkedSetOf()) { JsonClaimReference(it) }),
            )

            CredentialRepresentation.PLAIN_JWT -> RequestedCredential.VcJwt(
                type = requireNotNull(scheme.vcType) { "$identifier has no VC type" },
                claims = ClaimSelection.All(paths.mapTo(linkedSetOf()) { JsonClaimReference(it) }),
            )
        }
    }

    // EU PID (ISO) is the default credential when none is specified; its docType is the lookup identifier.
    private val identifier get() = credentialType ?: "eu.europa.ec.eudi.pid.1"

    private suspend fun resolveCredentialType(): CredentialScheme =
        AttributeIndex.resolveIdentifier(identifier, format)

    /**
     * The claims the type metadata describe as `mandatory`, e.g. `family_name`, `given_name`, `birthdate`, and
     * `nationalities` of the PID, without those required only within an optional claim, and without those within
     * another mandatory claim (`issuing_authority.id` within `issuing_authority`), which are requested with it.
     * None, i.e. no selectively disclosable claims, for a type without mandatory claims.
     */
    private fun CredentialScheme.mandatoryClaimPaths(): Set<DCQLClaimsPathPointer> {
        val paths = requiredClaims(identifier, format).claims
            .filter { it.condition == null }
            .map { it.path.toList() }
        return paths
            .filterNot { path -> paths.any { it.size < path.size && path.take(it.size) == it } }
            .mapTo(linkedSetOf()) { it.toDCQLClaimsPathPointer() }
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
