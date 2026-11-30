package at.asit.wallet.relyingparty

import at.asitplus.openid.OpenId4VciClaimsPathPointerSegment
import at.asitplus.openid.OpenId4VciClaimsPathPointerSegmentIndex
import at.asitplus.openid.OpenId4VciClaimsPathPointerSegmentString
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.IndexSegment
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.NameSegment
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.NullSegment
import at.asitplus.wallet.lib.data.MdocClaimReference
import at.asitplus.wallet.sdjwt.SdJwtTypeMetadataClaimInformationPathSegment
import at.asitplus.wallet.sdjwt.SdJwtTypeMetadataClaimInformationPathSegmentIndex
import at.asitplus.wallet.sdjwt.SdJwtTypeMetadataClaimInformationPathSegmentName

/**
 * The claims path pointer (OpenID4VP 1.0, 7.1) of a claim path of credential issuer metadata or of a required claim
 * (OpenID4VCI 1.0, C), which have the same segments: a name, an index, or `null` for all elements of an array.
 */
@JvmName("openId4VciToDCQLClaimsPathPointer")
fun List<OpenId4VciClaimsPathPointerSegment?>.toDCQLClaimsPathPointer() = DCQLClaimsPathPointer(
    *map {
        when (it) {
            is OpenId4VciClaimsPathPointerSegmentString -> NameSegment(it.string)
            is OpenId4VciClaimsPathPointerSegmentIndex -> IndexSegment(it.uint)
            null -> NullSegment
        }
    }.toTypedArray()
)

/** The claims path pointer (OpenID4VP 1.0, 7.1) of a claim path of SD-JWT VC Type Metadata. */
@JvmName("typeMetadataToDCQLClaimsPathPointer")
fun List<SdJwtTypeMetadataClaimInformationPathSegment?>.toDCQLClaimsPathPointer() = DCQLClaimsPathPointer(
    *map {
        when (it) {
            is SdJwtTypeMetadataClaimInformationPathSegmentName -> NameSegment(it.string)
            is SdJwtTypeMetadataClaimInformationPathSegmentIndex -> IndexSegment(it.ulong.toUInt())
            null -> NullSegment
        }
    }.toTypedArray()
)

/**
 * The data element of an ISO mdoc this claims path pointer selects: an mdoc claim is the name space and the data
 * element identifier, as the claims path pointer of DCQL addresses it (OpenID4VP 1.0, B.2.4).
 */
fun DCQLClaimsPathPointer.toMdocClaimReference(): MdocClaimReference {
    val names = filterIsInstance<NameSegment>().map { it.name }
    require(size == 2 && names.size == 2) {
        "An mdoc data element is requested as [namespace, dataElementIdentifier], but not as $this"
    }
    return MdocClaimReference(namespace = names[0], claimName = names[1])
}
