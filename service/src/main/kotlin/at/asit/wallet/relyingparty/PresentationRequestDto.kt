package at.asit.wallet.relyingparty

import at.asitplus.iso.ElementReference
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.wallet.lib.ClaimSelection
import at.asitplus.wallet.lib.RequestedCredential
import at.asitplus.wallet.lib.RequestedCredentialSet
import at.asitplus.wallet.lib.RequestedPresentation
import at.asitplus.wallet.lib.data.AttributeIndex
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation
import at.asitplus.wallet.lib.data.JsonClaimReference
import at.asitplus.wallet.lib.data.MdocClaimReference
import at.asitplus.wallet.lib.validation.requiredClaims
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/** A data element of an ISO mdoc as `[namespace, dataElementIdentifier]` (ISO/IEC DIS 18013-5:2026, 10.2.4). */
typealias MdocElement = @Serializable(with = ElementReference.ArraySerializer::class) ElementReference

/**
 * The credentials a presentation request asks for, see [RequestedPresentation]: [credentials], each with an ID, and
 * the [sets] of alternative combinations of them, referencing them by their IDs, like a DCQL query (OpenID4VP 1.0, 6).
 * Without any set, every credential is required.
 */
@Serializable
data class PresentationRequestDto(
    val credentials: List<CredentialDto>,
    val sets: List<CredentialSetDto> = listOf(),
) {
    /**
     * The typed request, which VC-K builds the DCQL query and the ISO `DeviceRequest` from, with the trusted
     * authorities of each credential resolved by [authorities]. Fails for credentials sharing an ID, for a set
     * referencing an unknown credential, for a credential that no set requests, and for an unknown authority.
     */
    suspend fun toRequestedPresentation(
        authorities: IssuerAuthorityResolver = IssuerAuthorityResolver.None,
    ): RequestedPresentation {
        require(credentials.isNotEmpty()) { "At least one credential is required" }
        val sharedIds = credentials.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(sharedIds.isEmpty()) { "Credentials share the IDs $sharedIds" }
        val requested = credentials.map { it.toRequestedCredential(authorities) }
        if (sets.isEmpty()) return RequestedPresentation.allOf(*requested.toTypedArray())

        val byId = requested.associateBy { it.id }
        val unknown = sets.flatMap { it.options.flatten() }.toSet() - byId.keys
        require(unknown.isEmpty()) { "Credential sets reference unknown credentials $unknown" }
        val unreferenced = byId.keys - sets.flatMap { it.options.flatten() }.toSet()
        require(unreferenced.isEmpty()) { "No credential set requests the credentials $unreferenced" }
        return RequestedPresentation(
            sets.map { set ->
                RequestedCredentialSet(
                    options = set.options.map { option -> option.mapTo(linkedSetOf()) { byId.getValue(it) } },
                    required = set.required,
                    purposeHints = set.purposeHints,
                )
            }
        )
    }
}

/**
 * One requested credential, see [RequestedCredential], identified by its DCQL `format` (OpenID4VP 1.0, B).
 * Its claims are claims path pointers (OpenID4VP 1.0, 7.1); without [claims], the claims its type metadata describe
 * as mandatory are requested.
 */
@Serializable
@JsonClassDiscriminator("format")
sealed interface CredentialDto {
    /** ID of the DCQL Credential Query, referenced by the [PresentationRequestDto.sets]. */
    val id: String

    /** Whether several credentials may be presented, see [RequestedCredential.multiple]. */
    val multiple: Boolean

    /**
     * IDs of the [IssuerAuthority]s that certify the accepted issuers, or none to accept any issuer, see
     * [RequestedCredential.trustedAuthorities].
     */
    val trustedAuthorities: List<String>

    suspend fun toRequestedCredential(
        authorities: IssuerAuthorityResolver = IssuerAuthorityResolver.None,
    ): RequestedCredential

    /** An SD-JWT VC; the paths of its claims start at the root of the processed payload. */
    @Serializable
    @SerialName("dc+sd-jwt")
    data class SdJwt(
        override val id: String,
        val vct: String,
        val claims: JsonClaimsDto? = null,
        override val multiple: Boolean = false,
        override val trustedAuthorities: List<String> = listOf(),
    ) : CredentialDto {
        override suspend fun toRequestedCredential(authorities: IssuerAuthorityResolver) = RequestedCredential.SdJwt(
            vct = vct,
            claims = claims?.toClaimSelection()
                ?: ClaimSelection.All(mandatoryClaimPaths(vct, CredentialRepresentation.SD_JWT).toJsonClaims()),
            id = id,
            multiple = multiple,
            trustedAuthorities = authorities.resolve(trustedAuthorities),
        )
    }

    /** A VC-JWT; the paths of its claims start at the root of the VC, e.g. `["credentialSubject", "given_name"]`. */
    @Serializable
    @SerialName("jwt_vc_json")
    data class VcJwt(
        override val id: String,
        val type: String,
        val claims: JsonClaimsDto? = null,
        override val multiple: Boolean = false,
        override val trustedAuthorities: List<String> = listOf(),
    ) : CredentialDto {
        override suspend fun toRequestedCredential(authorities: IssuerAuthorityResolver) = RequestedCredential.VcJwt(
            type = type,
            claims = claims?.toClaimSelection()
                ?: ClaimSelection.All(mandatoryClaimPaths(type, CredentialRepresentation.PLAIN_JWT).toJsonClaims()),
            id = id,
            multiple = multiple,
            trustedAuthorities = authorities.resolve(trustedAuthorities),
        )
    }

    /** An ISO mdoc; its claims are data elements as `[namespace, dataElementIdentifier]`. */
    @Serializable
    @SerialName("mso_mdoc")
    data class Mdoc(
        override val id: String,
        val docType: String,
        val claims: MdocClaimsDto? = null,
        /** The requested data elements the verifier intends to retain, see [RequestedCredential.Mdoc.intentToRetain]. */
        val intentToRetain: List<MdocElement> = listOf(),
        override val multiple: Boolean = false,
        override val trustedAuthorities: List<String> = listOf(),
    ) : CredentialDto {
        override suspend fun toRequestedCredential(authorities: IssuerAuthorityResolver) = RequestedCredential.Mdoc(
            docType = docType,
            claims = claims?.toClaimSelection()
                ?: ClaimSelection.All(
                    mandatoryClaimPaths(docType, CredentialRepresentation.ISO_MDOC)
                        .mapTo(linkedSetOf()) { it.toMdocClaimReference() }
                ),
            intentToRetain = intentToRetain.toMdocClaims(),
            id = id,
            multiple = multiple,
            trustedAuthorities = authorities.resolve(trustedAuthorities),
        )
    }
}

/** Which claims of a JSON-based credential are requested, see [ClaimSelection]. */
@Serializable
@JsonClassDiscriminator("type")
sealed interface JsonClaimsDto {
    fun toClaimSelection(): ClaimSelection<JsonClaimReference>

    /** Every claim of [required], and the claims of [ifAvailable] if the credential contains them all. */
    @Serializable
    @SerialName("all")
    data class All(
        val required: List<DCQLClaimsPathPointer> = listOf(),
        val ifAvailable: List<DCQLClaimsPathPointer> = listOf(),
    ) : JsonClaimsDto {
        override fun toClaimSelection() = ClaimSelection.All(required.toJsonClaims(), ifAvailable.toJsonClaims())
    }

    /** The [common] claims and the first of the [options] the credential satisfies. */
    @Serializable
    @SerialName("alternatives")
    data class Alternatives(
        val options: List<List<DCQLClaimsPathPointer>>,
        val common: List<DCQLClaimsPathPointer> = listOf(),
    ) : JsonClaimsDto {
        override fun toClaimSelection() =
            ClaimSelection.Alternatives(options.map { it.toJsonClaims() }, common.toJsonClaims())
    }
}

/** Which data elements of an ISO mdoc are requested, see [ClaimSelection]. */
@Serializable
@JsonClassDiscriminator("type")
sealed interface MdocClaimsDto {
    fun toClaimSelection(): ClaimSelection<MdocClaimReference>

    /**
     * Every data element of [required], and those of [ifAvailable] if the mdoc contains them all, the latter over
     * OpenID4VP only, as ISO marks no data element as optional.
     */
    @Serializable
    @SerialName("all")
    data class All(
        val required: List<MdocElement> = listOf(),
        val ifAvailable: List<MdocElement> = listOf(),
    ) : MdocClaimsDto {
        override fun toClaimSelection() = ClaimSelection.All(required.toMdocClaims(), ifAvailable.toMdocClaims())
    }

    /** The [common] data elements and the first of the [options] the mdoc satisfies. */
    @Serializable
    @SerialName("alternatives")
    data class Alternatives(
        val options: List<List<MdocElement>>,
        val common: List<MdocElement> = listOf(),
    ) : MdocClaimsDto {
        override fun toClaimSelection() =
            ClaimSelection.Alternatives(options.map { it.toMdocClaims() }, common.toMdocClaims())
    }
}

/**
 * A set of alternative combinations of credentials, referenced by their IDs, see [RequestedCredentialSet]:
 * a Credential Set Query of DCQL, and a use case of ISO with its [purposeHints], which OpenID4VP can not carry.
 */
@Serializable
data class CredentialSetDto(
    val options: List<List<String>>,
    val required: Boolean = true,
    /** Purpose codes by the ID of the entity defining them, e.g. `{"org.iso.jtc1.sc17": 3}` for age verification. */
    val purposeHints: Map<String, Int> = mapOf(),
)

private fun List<DCQLClaimsPathPointer>.toJsonClaims(): Set<JsonClaimReference> =
    mapTo(linkedSetOf()) { JsonClaimReference(it) }

@JvmName("pathsToJsonClaims")
private fun Set<DCQLClaimsPathPointer>.toJsonClaims(): Set<JsonClaimReference> = toList().toJsonClaims()

private fun List<ElementReference>.toMdocClaims(): Set<MdocClaimReference> =
    mapTo(linkedSetOf()) { MdocClaimReference(it.namespace, it.dataElementIdentifier) }

/**
 * The claims the type metadata of [identifier] describe as `mandatory`, e.g. `family_name`, `given_name`,
 * `birthdate`, and `nationalities` of the PID, without those required only within an optional claim, and without those
 * within another mandatory claim (`issuing_authority.id` within `issuing_authority`), which are requested with it.
 * None, i.e. no selectively disclosable claims, for a type without mandatory claims.
 */
suspend fun mandatoryClaimPaths(
    identifier: String,
    representation: CredentialRepresentation,
): Set<DCQLClaimsPathPointer> {
    val paths = AttributeIndex.resolveIdentifier(identifier, representation)
        .requiredClaims(identifier, representation).claims
        .filter { it.condition == null }
        .map { it.path.toList() }
    return paths
        .filterNot { path -> paths.any { it.size < path.size && path.take(it.size) == it } }
        .mapTo(linkedSetOf()) { it.toDCQLClaimsPathPointer() }
}
