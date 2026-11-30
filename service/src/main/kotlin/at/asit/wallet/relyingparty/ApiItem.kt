package at.asit.wallet.relyingparty

import at.asitplus.wallet.lib.validation.ValidationDecision
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** This is the response to the website, displayed there as "successful authentication", see `result.js`. */
@Serializable
data class ApiItem(
    val imageDataBase64: String?,
    val timestamp: Long,
    /** Why the response of the wallet is not accepted, e.g. an error response, or a rejected validation. */
    val presentationError: String?,
    val credentials: Collection<ApiItemCredential>,
    /** Every check of the validation of the response of the wallet, `null` if it carried no presentation. */
    val validation: ValidationNodeView? = null,
    /** The credential sets of the request, with the option the response satisfies, `null` if it had none. */
    val credentialSets: List<ApiItemCredentialSet>? = null,
)

/**
 * A credential set of the request (OpenID4VP 1.0, 6.2, ISO/IEC DIS 18013-5:2026, 10.2.5), its [options] by the IDs of
 * their credential queries, with the first option all credentials of which are accepted, if any.
 */
@Serializable
data class ApiItemCredentialSet(
    val required: Boolean,
    /** Purpose codes of the set by the ID of the entity that defines them, sent over ISO only. */
    val purposeHints: Map<String, Int> = mapOf(),
    val options: List<List<String>>,
    /** The index of the first option of [options] whose credentials are all accepted, `null` if there is none. */
    val satisfiedOption: Int? = null,
)

/**
 * A credential the wallet presented: [allFields] holds its claims only if it is [ValidationDecision.ACCEPTED],
 * otherwise [error] tells why it is rejected.
 */
@Serializable
data class ApiItemCredential(
    /** The DCQL credential query the credential answers. */
    val queryId: String? = null,
    val allFields: JsonObject? = null,
    val credentialType: String? = null,
    val decision: ValidationDecision,
    val error: String? = null,
)
