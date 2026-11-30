package at.asit.wallet.relyingparty

import at.asitplus.openid.dcql.DCQLQuery
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The requests a [PresentationRequestDto] becomes for each exchange protocol, or why it can not be requested over it:
 * the DCQL query for OpenID4VP, and the ISO `DeviceRequest` for ISO/IEC 18013-7 Annex C, as hex-encoded CBOR, without
 * the reader authentication and the WRPRC that are added when the request is created.
 */
@Serializable
data class TransactionRequestQueries(
    @SerialName(SerialNames.DCQL_QUERY)
    val dcqlQuery: DCQLQuery? = null,
    @SerialName(SerialNames.DCQL_QUERY_ERROR)
    val dcqlQueryError: String? = null,
    @SerialName(SerialNames.DEVICE_REQUEST)
    val deviceRequest: String? = null,
    @SerialName(SerialNames.DEVICE_REQUEST_ERROR)
    val deviceRequestError: String? = null,
) {
    object SerialNames {
        const val DCQL_QUERY = "dcqlQuery"
        const val DCQL_QUERY_ERROR = "dcqlQueryError"
        const val DEVICE_REQUEST = "deviceRequest"
        const val DEVICE_REQUEST_ERROR = "deviceRequestError"
    }
}
