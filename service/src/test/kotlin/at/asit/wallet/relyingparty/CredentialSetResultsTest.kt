package at.asit.wallet.relyingparty

import at.asitplus.iso.ElementReference
import at.asitplus.openid.dcql.DCQLClaimsPathPointer
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class CredentialSetResultsTest {

    private val pid = CredentialDto.Mdoc(
        id = "pid",
        docType = "eu.europa.ec.eudi.pid.1",
        claims = MdocClaimsDto.All(listOf(ElementReference("eu.europa.ec.eudi.pid.1", "family_name"))),
    )
    private val mdl = CredentialDto.Mdoc(
        id = "mdl",
        docType = "org.iso.18013.5.1.mDL",
        claims = MdocClaimsDto.All(listOf(ElementReference("org.iso.18013.5.1", "portrait"))),
    )

    private suspend fun source(vararg sets: CredentialSetDto, credentials: List<CredentialDto> = listOf(pid, mdl)) =
        TransactionRequest(presentation = PresentationRequestDto(credentials, sets.toList())).toRequestSource()

    @Test
    fun `a request of every credential without purpose has no credential sets`() = runTest {
        source().credentialSets().shouldBeNull()
    }

    @Test
    fun `credential sets are reported with their purposes and the option the accepted queries satisfy`() = runTest {
        val sets = source(
            CredentialSetDto(
                options = listOf(listOf("pid"), listOf("mdl")),
                purposeHints = mapOf("org.iso.jtc1.sc17" to 1),
            ),
            CredentialSetDto(options = listOf(listOf("mdl")), required = false),
        ).credentialSets().shouldNotBeNull()

        sets.satisfiedBy(setOf("mdl")) shouldBe listOf(
            ApiItemCredentialSet(true, mapOf("org.iso.jtc1.sc17" to 1), listOf(listOf("pid"), listOf("mdl")), 1),
            ApiItemCredentialSet(false, mapOf(), listOf(listOf("mdl")), 0),
        )
        sets.satisfiedBy(setOf("pid")).map { it.satisfiedOption } shouldBe listOf(0, null)
    }

    @Test
    fun `a single required set with a purpose is reported`() = runTest {
        source(
            CredentialSetDto(options = listOf(listOf("pid")), purposeHints = mapOf("org.iso.jtc1.sc17" to 3)),
            credentials = listOf(pid),
        ).credentialSets().shouldNotBeNull().single().purposeHints shouldBe mapOf("org.iso.jtc1.sc17" to 3)
    }

    @Test
    fun `mdoc queries are found by their docType, if only one query requests it`() = runTest {
        val sdJwt = CredentialDto.SdJwt(
            id = "pid_sd",
            vct = "urn:eudi:pid:1",
            claims = JsonClaimsDto.All(listOf(DCQLClaimsPathPointer("family_name"))),
        )
        val secondMdl = mdl.copy(id = "mdl_2")

        source(credentials = listOf(pid, mdl, secondMdl, sdJwt)).mdocQueryIds() shouldBe mapOf(
            "eu.europa.ec.eudi.pid.1" to "pid",
        )
    }
}
