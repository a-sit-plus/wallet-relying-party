# Changelog

Version 10.0.0 (unreleased):
 - Update to VC-K 10.0.0
 - Request only the claims the type metadata of a credential describe as `mandatory`, if no attributes are selected for it, e.g. in `POST /utilities/buildCredentialQueries`, instead of the whole credential
 - Show the claims about the subject of a VC-JWT on the result page, as VC-K 10 converts the whole VC
 - Give the WRPRC as VC-K's `RelyingPartyRegistrationCertificate`, and create DC API requests with `DcApiRequestOptions`
 - DC API: Reject offering a protocol the selected WRPRC has no encoding for, the JWT for OpenID4VP or the CWT for ISO 18013-7 Annex C, with a 400 naming it, instead of sending that request without the WRPRC; device flows still send OpenID4VP requests without a WRPRC that has only a CWT
 - DC API: Report what the offered protocols can not express, e.g. a DCQL query ISO 18013-7 Annex C can not express, with a 400 naming it
 - The WRPRC JWT is sent base64url-encoded in `verifier_info` (ETSI TS 119 472-2 V1.3.1, OIDFVP-HAIP-COMMON-REQ-RO-16)
 - BREAKING: Name claims by their claims path pointers (OpenID4VP 1.0, 7.1) instead of names joined with dots, and request them as VC-K `RequestedCredential`s: the `attributes` of `POST /utilities/buildCredentialQueries` are arrays, e.g. `["address", "street_address"]`, `["nationalities", null]`, and for an ISO mdoc `[namespace, dataElementIdentifier]`, e.g. `["eu.europa.ec.eudi.pid.1", "family_name"]`; a string is rejected. Claim names containing dots, array elements, and data elements of other name spaces than the docType's can now be requested. The login config lists each claim with its `path` and the `parent` it is nested in, instead of a dotted `value`
 - Android app: Request the claims of the PID by their claims path pointers
 - BREAKING: Request typed presentations, `PresentationRequestDto`, in `POST /utilities/buildCredentialQueries` and in the new `presentation` of `POST /transaction/create`, instead of a list of credentials: credentials of a DCQL `format` with an `id`, their claims as all of `required` and `ifAvailable`, or as `alternatives`, `multiple`, `intentToRetain` of mdocs, and `sets` of alternative combinations of credentials with ISO `purposeHints`. A transaction still accepts a raw `dcqlQuery` instead. Over ISO 18013-7 Annex C, a typed request is sent as VC-K builds its `DeviceRequest`, with use cases and alternative data elements, instead of as converted from its DCQL query. `POST /utilities/buildCredentialQueries` also returns this `deviceRequest`, or why ISO can not express the request
 - UI: Request the form as typed presentation, each credential with an ID derived from its type, e.g. `pid`, and offer ISO 18013-7 Annex C if the service could build its `DeviceRequest`, telling why not otherwise, instead of if every credential is an mdoc
 - Android app: Create the transaction with the typed presentation of the PID, without building its DCQL query first
 - UI: Request optional claims of a credential, presented only if it contains them all, or alternative claims, of which the first option it satisfies is presented, besides the checked claims
 - UI: Request sets of credentials, each required or optional, with options of credentials to present together, and a purpose of the set for ISO 18013-7 Annex C
 - UI: Preview the DCQL query and the decoded ISO DeviceRequest of the custom request, or why a protocol can not express it, and request an edited DCQL query as is
 - UI: Set the ID of a requested credential, accept several credentials of its type (`multiple`), and the data elements of an mdoc the verifier intends to retain, under "Advanced" of each credential
 - Request credentials only of issuers certified by trusted certificate authorities, as `trustedAuthorities` of a typed credential: the IDs of the authorities `GET /api/trust/issuer-authorities` lists, those of the issuance anchors this service trusts per credential type, requested by their subject key identifiers as DCQL `trusted_authorities` of type `aki` and ISO `issuerIdentifiers`
 - UI: Accept only issuers certified by checked authorities, under "Advanced" of each credential
 - UI: Load example requests on the custom request page: alternative claims for age verification, optional claims of the PID, a set of PID or mDL, and a required and an optional set with their ISO purposes
 - Mark each claim of the login config as selectively disclosable (`sd`) or not, as its type metadata says (`never`), instead of only the whole credential type; the UI shows a claim that is not as always presented, does not request it on its own, and offers it neither as optional nor as alternative claim
 - Report the credential sets of the request with the option the accepted presentations satisfy, in `credentialSets` of `GET /api/single/{id}` and on the result page, and name the credential query an ISO 18013-7 Annex C document answers, if only one requests its docType
 - UI: Tell that ISO 18013-7 Annex C can not request alternative claims of an mdoc whose first option has several claims besides those all options share, which VC-K rejects, as ISO replaces each of them on its own
 - UI: Summarize the custom request in plain language, in the first tab of its preview: its credential sets and options, and per credential its requested, optional, alternative and always presented claims, and further options
 - Fix: Expect the origin of `app.public-context` in DC API requests, e.g. `https://rp.example.com` of `https://rp.example.com/`, instead of the URL as configured, which wallets reject in signed OpenID4VP requests as not matching the calling origin, if it has a path or a trailing slash

Version 9.0.0:
 - Update to VC-K 9.0.0
 - Use VC-K prepared HTTP responses for signed OpenID4VP request objects and response acknowledgements
 - Preserve prepared response status, headers and encoded body through the Spring adapter, including `Cache-Control: no-store` on acknowledgements
 - Validate wallet responses with VC-K validation reports: trust per credential type (LoTEs and A-SIT root), status lists, and a policy configurable in `app.validation` (strict by default); show every check on the result page, and claims only of accepted credentials
 - Trust credential types without a list of their own through the Pub-EAA providers list, and status list signers through the revocation services of the lists; fetch the lists of the development and acceptance stages by default, skipping lists a stage does not publish
 - Cache status list tokens until their `ttl` elapses or they expire, at most 5 minutes, sharing concurrent fetches; time out fetching them after 5 seconds
 - Status lists: Accept CWTs tagged as COSE_Sign1 (tag 18), and report a token that cannot be parsed with the content type it has been served with
 - Status lists: Verify the signature of CWTs whose protected header is encoded in deterministic order, e.g. of the EUDI Wallet reference implementation, until Signum verifies the protected header as received
 - Configure a WRPRC as JWT (`path`) and CWT (`cwt-path`) in one `app.wrp.rc` entry, sending the JWT in OpenID4VP `verifier_info` and the CWT in ISO 18013-7 Annex C `euWrprc`; load CWTs binary, base64-encoded, or tagged as CWT (tag 61) and/or COSE_Sign1 (tag 18), and always send them untagged; reject a WRPRC entry that has neither
 - Show the summary of a WRPRC given only as CWT, and the service description of WRPRCs that encode `srv_description` as one array of localized strings
 - Create signed requests by reference with VC-K: the QR code carries the wallet URL VC-K generates, and the request object is served by the request VC-K created for it, with the selected WRPAC
 - BREAKING: Rename the verifier profile `MDOCd23` to `MDOC10`, as it uses OpenID4VP 1.0; clients selecting it by `profileName` have to use the new name
 - Fetch the WRPRC providers lists of the configured stages, too, as VC-K 9.0.0-RC1 knows them
 - Test cases of the EUDI.Wallet Launchpad 2026 playbook v3: offer only the Digital Credentials API for ISO 18013-7 Annex C and OpenID4VP DC API cases, and report when the browser lacks the API or the protocol of the case (`DigitalCredential.userAgentAllowsProtocol`); list Photo ID and mVC cases (Remote_Presentation_22 to 27) as not supported

Version 8.0.0:
 - Add WRPAC and WRPRC support, see Readme
 - Allow configuring and selecting multiple WRP access certificates per transaction
 - DC API: Authenticate the reader in ISO 18013-7 Annex C requests (`readerAuth`) with the selected WRPAC
 - Fetch the Lists of Trusted Entities with `LoteProfile` from the stages configured in `app.trust-list-stages`
 - Status lists: Detect CWT status lists and identifier lists from the body, also when served with another media type, accept the CWT tag, and reject unsuccessful HTTP responses
 - Remove support for Presentation Exchange
 - Remove ID tokens from the result
 - Remove the `emptyIssuerTrustList` flag of transactions: test an untrusted issuer with a credential whose issuer is not on the LoTE
 - Remove the ITB remote verifier test cases (PRE-01 to PRE-14), and the standalone test pages `av.html`, `ehic.html`, `mdl.html`, `pidsdjwt.html` and `pidmdoc.html`; the native browser demos moved to the remote presentation case
 - Update the Gradle conventions plugin to 20260828 and the Gradle wrapper to 9.7.1
 - Update to Spring Boot 4.1.1
 - Implement test cases for EUDI Launchpad 2026
 - Update to VC-K 8.0.0-RC1

Version 7.0.0:
 - Update to VC-K 7.0.0
 - Rework resolving credential schemes
 - Update to Spring Boot 4.1.0
 - Display trust evaluation of received credentials
 - Show option to use DCAPI for every profile
 - Add native apps to demonstrate DCAPI usage (see repository) 

Version 6.0.0:
- Update to VC-K 6.0.0
- Update to EU PID 3.5.0
- Remove `jvm` suffix from `vck` in `lib.versions` to restore composite build functionality
- Use `JwsCompactTyped` instead of `JwsSigned`
- Register credential schemes from remote SD-JWT Type Metadata documents (`RemoteCredentialMetadataRegistry`) instead of compiling in a library per credential; drop the `ageverification`, `eupidcredential`, `eupidcredential-sdjwt`, `mobiledrivinglicence`, `powerofrepresentation`, `certificateofresidence`, `taxid`, and `ehic` dependencies
- Generate the UI credential/attribute picker (`/js/login-config.js`) from those type-metadata documents instead of a hand-maintained static file

Version 5.13.0:
 - Update to VC-K 5.13.0
 - Migrate to Spring Boot 4.0.6 (Spring Framework 7, Spring Security 7, Jakarta EE 11)
 - Update Spring Cloud to 2025.1.1 (Oakwood)
 - Update Spring Boot Admin client to 4.0.4
 - Upgrade JVM toolchain to Java 21
 - Enable virtual threads (`spring.threads.virtual.enabled`)
 - Switch primary HTTP message converter to kotlinx.serialization backed by `joseCompliantSerializer`
 - Coroutine migration: controller handler methods are now `suspend`; `ReentrantLock` replaced by `Mutex` in `ApiController` and `TransactionStore`; `TransactionStore` public API is now suspending

Version 5.12.0:
 - Update to VC-K 5.12.0
 - Treat all attributes selected by the user as required
 - DC API:
    - Support verification of DC API responses
    - Support combined requests
    - Support OID4VP unsigned, signed (encrypted and unencrypted) and ISO 18013-7 requests
 - Raw Requests
 - Add presentation submission validation

Version 5.11.0:
 - Update to VC-K 5.11.0
 - First public release

Version 5.10.0:
 - Update to VC-K 5.10.0
 - Add Age Verification credential
 - Offer test cases from EUDI Launchpad event December 2025

Version 5.9.0:
 - Update to VC-K 5.9.0

Version 5.8.0:
 - Update to VC-K 5.8.0
 - Update credentials
 - Prepare for open source

Version 5.7.1:
 - Update to VC-K 5.7.1
 - Add profile ISO 18013-7 with Draft23

Version 5.7.0:
 - Update to VC-K 5.7.0

Version 5.6.1:
 - Add support for European Health Insurance Card (EHIC) credential (1.1.0)
 - Update to VC-K 5.6.6

Version 5.6.0:
 - Update to VC-K 5.6.0

Version 5.5.3:
 - Add basic Digital Credentials API support
 - Add PID with SD-JWT claim names and new `vct` `urn:eudi:pid:1`

Version 5.5.2:
 - Change profile "Potential v2" to request encryption
 - Update to VC-K 5.5.2

Version 5.5.1:
 - Add more profiles, also with deprecated `client_id_scheme`
 - Update to VC-K 5.5.1

Version 5.5.0:
 - Update to Spring Boot 3.4.3
 - Update to VC-K 5.5.0

Version 5.4.5:
 - Add support for selecting DCQL in the web interface

Version 5.4.4:
 - Update Power of Representation credential to 1.2.0, fixing the `sdJwtType`
 - Update Company Registration credential to 1.1.0, fixing the `sdJwtType`

Version 5.4.3:
 - Disable attribute selection on some credential types, because they are not selectively disclosable: PoR, HealthID

Version 5.4.0:
 - Update to VC-K 5.4.0
 - Update to EU PID 3.0.0, conforming to ARF 1.5.0
 - Update ePrescription to HealthID

Version 5.3.3:
 - Update to VC-K 5.3.3
 - Fixes ISO 18013-7 implementation

Version 5.3.2:
 - Update to VC-K 5.3.2
 - Fixes ISO value digests

Version 5.3.1:
- Update to VC-K 5.3.1
- Provide `jar-issuer` metadata file, set public HTTPS URL as `iss` for signed authorization requests

Version 5.3.0:
 - Update to VC-K 5.3.0

Version 5.2.3:
 - Update to VC-K 5.2.3

Version 5.2.1:
 - Update to VC-K 5.2.1

Version 5.2.0:
 - Update to VC-K 5.2.0
 - Remove URL prefix from request details
 - Allow selecting URL prefix when displaying QR Code

Version 5.1.0:
 - Update to VC-K 5.1.0

Version 5.0.3:
 - Update to VC-K 5.0.1
 - Update UI to allow for combined presentation of two or more credentials

Version 5.0.2:
 - Refactor to use transactions for QR code generation and receiving credentials

Version 5.0.1:
 - Remove storing user in session, but pass reference by query param
 - Implement OpenID4VP correctly by returning `redirect_uri` on receiving authentication response from wallet

Version 5.0.0:
 - Update to VC-K 5.0.0
