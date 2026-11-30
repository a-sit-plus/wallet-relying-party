package at.asit.wallet.relyingparty

import at.asitplus.openid.dcql.DCQLQuery
import at.asitplus.wallet.lib.RequestedPresentation
import at.asitplus.wallet.lib.data.CredentialPresentationRequest.DCQLRequest
import at.asitplus.wallet.lib.openid.CredentialPresentationRequestBuilder
import at.asitplus.wallet.lib.openid.DcApiPresentationRequest
import kotlinx.serialization.Serializable

/**
 * Creates a transaction for the typed request [presentation], or for the raw [dcqlQuery], of which exactly one is set.
 */
@Serializable
data class TransactionRequest(
    val presentation: PresentationRequestDto? = null,
    val dcqlQuery: DCQLQuery? = null,
    val dcApiOrigin: String? = null,
    val selectedWrpacId: Int? = null,
    val selectedWrprcId: Int? = null,
    val profileName: String? = null,
) {
    /**
     * What the transaction requests, failing unless exactly one of [presentation] and [dcqlQuery] is set, with the
     * trusted authorities of [presentation] resolved by [authorities].
     */
    suspend fun toRequestSource(
        authorities: IssuerAuthorityResolver = IssuerAuthorityResolver.None,
    ): RequestSource {
        require((presentation == null) != (dcqlQuery == null)) {
            "Request either a presentation or a DCQL query"
        }
        return presentation?.let { RequestSource.Typed(it.toRequestedPresentation(authorities)) }
            ?: RequestSource.RawDcql(DCQLRequest(checkNotNull(dcqlQuery)))
    }
}

/** What a transaction requests, from which each exchange protocol gets its request. */
sealed interface RequestSource {
    /** The DCQL query, for OpenID4VP. */
    val dcqlRequest: DCQLRequest

    /** The request over the DC API, built for each offered exchange protocol, see [DcApiPresentationRequest]. */
    val dcApiPresentationRequest: DcApiPresentationRequest

    /** A typed request: its DCQL query for OpenID4VP, and its own ISO `DeviceRequest`, with use cases, for Annex C. */
    class Typed(val presentation: RequestedPresentation) : RequestSource {
        override val dcqlRequest = CredentialPresentationRequestBuilder(presentation).toDCQLRequest()
        override val dcApiPresentationRequest = DcApiPresentationRequest.Typed(presentation)
    }

    /** A raw DCQL query, converted by VC-K for Annex C, where it can be expressed. */
    class RawDcql(override val dcqlRequest: DCQLRequest) : RequestSource {
        override val dcApiPresentationRequest = DcApiPresentationRequest.Raw(dcqlRequest)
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
