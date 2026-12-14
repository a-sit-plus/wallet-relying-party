package at.asit.wallet.relyingparty

import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import at.asitplus.openid.dcql.DCQLClaimsPathPointerSegment.NameSegment
import at.asitplus.wallet.lib.data.ConstantIndex.CredentialRepresentation.ISO_MDOC
import at.asitplus.wallet.lib.ktor.openid.RemoteCredentialMetadataRegistry
import at.asitplus.wallet.sdjwt.SdJwtTypeMetadata
import at.asitplus.wallet.sdjwt.SdJwtTypeMetadataClaimInformation
import at.asitplus.wallet.sdjwt.SelectiveDisclosureConstraints.NEVER
import io.github.aakira.napier.Napier
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.bind.annotation.RestController

/**
 * Serves the verifier UI's credential/attribute picker as an ES module, generated from the SD-JWT Type Metadata
 * documents (see [CredentialCatalog]) instead of a hand-maintained static file. Served at the same path the
 * `importmap` already points to. Claims are listed by their claims path pointers, never by names joined with dots.
 */
@RestController
class LoginConfigController(
    private val registry: RemoteCredentialMetadataRegistry,
) {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    @GetMapping("/js/login-config.js", produces = ["application/javascript"])
    @ResponseBody
    suspend fun loginConfig(): String {
        val schemeTypes = coroutineScope {
            CredentialCatalog.entries
                .map { entry -> async { entry to registry.findEntry(entry.identifier, entry.representation)?.metadata } }
                .awaitAll()
        }.mapNotNull { (entry, metadata) ->
            if (metadata == null) {
                Napier.w("No type metadata for ${entry.identifier} (${entry.url}); omitting from login config")
                null
            } else entry.toUiSchemeType(metadata)
        }
        return "export default ${json.encodeToString(LoginConfig(schemeTypes))};"
    }

    private fun CredentialCatalog.Entry.toUiSchemeType(metadata: SdJwtTypeMetadata): UiSchemeType {
        val attributes = metadata.claims?.map { it.toUiAttribute(isIso = representation == ISO_MDOC) } ?: emptyList()
        return UiSchemeType(
            label = metadata.display?.firstEnglishOrFirst { it.locale.string }?.name ?: metadata.name ?: vct,
            value = identifier,
            sd = attributes.isEmpty() || attributes.any { it.sd },
            validRepresentations = listOf(representation.name),
            attributes = attributes.map { attribute ->
                attribute.copy(parent = attributes.map { it.path }.parentOf(attribute.path))
            },
        )
    }

    /**
     * The claim as the claims path pointer DCQL requests it with (OpenID4VP 1.0, 7.1), which for an ISO mdoc is
     * `[namespace, dataElementIdentifier]` (ibid., B.2.4), as its type metadata lists it. It is selectively
     * disclosable unless its type metadata say `never`, and always for an ISO mdoc, whose data elements are released
     * one by one (ISO/IEC 18013-5:2021, 8.3.2.1.2).
     */
    private fun SdJwtTypeMetadataClaimInformation.toUiAttribute(isIso: Boolean): UiAttribute {
        val path = path.toList().toDCQLClaimsPathPointer()
        return UiAttribute(
            label = display?.firstEnglishOrFirst { it.locale.string }?.label
                ?: (path.last() as? NameSegment)?.name ?: path.toString(),
            path = path,
            isSelected = isMandatory == true,
            sd = isIso || selectiveDisclosureConstraints != NEVER,
        )
    }
}

/** The longest other path of this list that [path] is nested in, if any. */
private fun List<DCQLClaimsPathPointer>.parentOf(path: DCQLClaimsPathPointer): DCQLClaimsPathPointer? =
    filter { it.size < path.size && path.subList(0, it.size) == it.toList() }.maxByOrNull { it.size }

private inline fun <T> Iterable<T>.firstEnglishOrFirst(locale: (T) -> String): T? =
    firstOrNull { locale(it).startsWith("en", ignoreCase = true) } ?: firstOrNull()

// --- UI model, shaped to match the former static login-config.js ---

@Serializable
private data class LoginConfig(
    val schemeTypes: List<UiSchemeType>,
    val representation: List<UiLabelValue> = listOf(
        UiLabelValue("SD-JWT", "SD_JWT"),
        UiLabelValue("ISO mDoc", "ISO_MDOC"),
    ),
    val profiles: List<UiProfile> = listOf(
        UiProfile("Custom", listOf(UiProfileCredential())),
    ),
)

/** A credential type, which is selectively disclosable ([sd]) if any of its [attributes] is. */
@Serializable
private data class UiSchemeType(
    val label: String,
    val value: String,
    val sd: Boolean,
    val validRepresentations: List<String>,
    val attributes: List<UiAttribute>,
)

/**
 * A claim of a credential type: [path] is its claims path pointer, [parent] the path of the listed claim it is nested
 * in, [isSelected] whether it is requested by default, i.e. mandatory, and [sd] whether it is selectively disclosable,
 * i.e. may be requested on its own; a claim that is not is presented with every presentation of the credential.
 */
@Serializable
private data class UiAttribute(
    val label: String,
    val path: DCQLClaimsPathPointer,
    val parent: DCQLClaimsPathPointer? = null,
    val isSelected: Boolean = false,
    val sd: Boolean = true,
)

@Serializable
private data class UiLabelValue(val label: String, val value: String)

@Serializable
private data class UiProfile(val label: String, val credentials: List<UiProfileCredential>)

@Serializable
private data class UiProfileCredential(
    val schemeType: String? = null,
    val representation: String? = null,
    val sd: Boolean = true,
    val attributes: List<UiAttribute> = emptyList(),
)
