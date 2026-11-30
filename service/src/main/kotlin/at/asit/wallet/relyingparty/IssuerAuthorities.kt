package at.asit.wallet.relyingparty

import at.asitplus.signum.indispensable.asn1.Asn1Primitive
import at.asitplus.signum.indispensable.asn1.Asn1String
import at.asitplus.signum.indispensable.pki.AttributeTypeAndValue
import at.asitplus.signum.indispensable.pki.X509Certificate
import at.asitplus.wallet.lib.etsi.isCertificateAuthority
import at.asitplus.wallet.lib.extensions.subjectKeyIdentifier
import at.asitplus.wallet.lib.validation.CredentialTrustAnchors
import at.asitplus.wallet.lib.validation.TrustPurpose
import io.github.aakira.napier.Napier
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.springframework.stereotype.Component

/**
 * A certificate authority this service trusts to certify issuers, which a request may name to accept only credentials
 * it certified: as DCQL `trusted_authorities` of type `aki` (OpenID4VP 1.0, 6.1.1) and as ISO `issuerIdentifiers`
 * (ISO/IEC DIS 18013-5:2026, 10.2.4), both by its subject key identifier.
 */
@Serializable
data class IssuerAuthority(
    /** The subject key identifier of the certificate, hex-encoded, which requests name it by. */
    val id: String,
    /** The country, organization and common name of the subject, e.g. `C=AT, O=Example, CN=PID Issuer CA`. */
    val subject: String,
    /** The credential types it certifies issuers of, by the identifiers of [CredentialCatalog]. */
    val credentialTypes: List<String>,
)

/** Resolves the IDs of [IssuerAuthority]s to their certificates, failing for an unknown one. */
fun interface IssuerAuthorityResolver {
    suspend fun resolve(ids: Collection<String>): Set<X509Certificate>

    companion object {
        /** Knows no authority, so it resolves only requests that name none. */
        val None = IssuerAuthorityResolver { ids ->
            require(ids.isEmpty()) { "Unknown issuer authorities $ids" }
            setOf()
        }
    }
}

/**
 * The certificate authorities of the issuance anchors of the credential types of [CredentialCatalog], as the
 * [CredentialTrustAnchors] of the credential validation trust them: those of the Lists of Trusted Entities of the
 * configured stages, and the A-SIT root. Listed issuer certificates that are no certificate authority, or that have no
 * subject key identifier, can not be requested by it, and are left out.
 */
@Component
class IssuerAuthorities(
    private val credentialTrustAnchors: CredentialTrustAnchors,
) : IssuerAuthorityResolver {

    suspend fun list(): List<IssuerAuthority> = authorities().map { (id, entry) ->
        IssuerAuthority(id = id, subject = entry.certificate.subject, credentialTypes = entry.credentialTypes)
    }.sortedBy { it.subject }

    override suspend fun resolve(ids: Collection<String>): Set<X509Certificate> {
        if (ids.isEmpty()) return setOf()
        val authorities = authorities()
        val unknown = ids.filterNot { it in authorities }
        require(unknown.isEmpty()) { "Unknown issuer authorities $unknown" }
        return ids.mapTo(linkedSetOf()) { authorities.getValue(it).certificate }
    }

    private class Entry(val certificate: X509Certificate, val credentialTypes: List<String>)

    /** The authorities by their IDs, each with the credential types it certifies issuers of. */
    private suspend fun authorities(): Map<String, Entry> = CredentialCatalog.entries.map { it.identifier }.distinct()
        .flatMap { identifier -> issuanceAnchors(identifier).map { it to identifier } }
        .filter { (certificate, _) -> certificate.isCertificateAuthority }
        .mapNotNull { (certificate, identifier) ->
            certificate.subjectKeyIdentifier?.let { Triple(it.toHexString(), certificate, identifier) }
        }
        .groupBy { it.first }
        .mapValues { (_, entries) -> Entry(entries.first().second, entries.map { it.third }.distinct()) }

    /** The issuance anchors of [identifier], or none if its trust list can not be loaded. */
    private suspend fun issuanceAnchors(identifier: String): Set<X509Certificate> = try {
        credentialTrustAnchors.resolve(identifier, TrustPurpose.ISSUANCE)?.certificates.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Napier.w("Can not load the issuance anchors of $identifier", e)
        setOf()
    }
}

/** The country (C), organization (O) and common name (CN) of the subject of this certificate, as `C=…, O=…, CN=…`. */
private val X509Certificate.subject: String
    get() = tbsCertificate.subjectName.flatMap { it.attrsAndValues }.mapNotNull { attribute ->
        val name = when (attribute) {
            is AttributeTypeAndValue.Country -> "C"
            is AttributeTypeAndValue.Organization -> "O"
            is AttributeTypeAndValue.CommonName -> "CN"
            else -> return@mapNotNull null
        }
        val value = (attribute.value as? Asn1Primitive)
            ?.let { runCatching { Asn1String.decodeFromTlv(it).value }.getOrNull() }
            ?: attribute.value.toString()
        name to value
    }.sortedBy { (name, _) -> SUBJECT_ORDER.indexOf(name) }.joinToString { (name, value) -> "$name=$value" }

private val SUBJECT_ORDER = listOf("C", "O", "CN")
