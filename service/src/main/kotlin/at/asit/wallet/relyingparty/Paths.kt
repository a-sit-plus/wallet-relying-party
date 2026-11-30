package at.asit.wallet.relyingparty

/** These URLs are also defined in static Javascript files! */
object Paths {
    const val CustomerSuccessUrl = "/customer-success.html"
    const val LogsUrl = "/logs"

    object Api {
        const val ItemsUrl = "/api/items"
        const val SingleUrl = "/api/single"
        const val IssuerAuthoritiesUrl = "/api/trust/issuer-authorities"
    }

    object Transaction {
        const val CreateUrl = "/transaction/create"
        const val CreateRawUrl = "/transaction/createRaw"
        const val ResultUrl = "/transaction/result"
        const val GetUrl = "/transaction/get"
        const val GetDcApiUrl = "/transaction/get/dcapi"
    }

    object Schemes {
        const val Av = "av://"
        const val HaipVp = "haip-vp://"
        const val MdocOpenId4Vp = "mdoc-openid4vp://"
        const val OpenId4Vp = "openid4vp://"
        const val EuEaap = "eu-eaap://"
    }

    object Utilities {
        const val BuildCredentialQueriesUrl = "/utilities/buildCredentialQueries"
    }
}
