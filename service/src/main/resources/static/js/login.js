import {createApp, ref, watch, computed, nextTick} from 'vue'
import {pathKey} from './claim-paths.js'
import {FORMATS, credentialIds, requestedCredentials} from './credential-ids.js'

// --- STATIC --------------------------------------------------------

const STATIC_DEV = false

const URLs = {
    transactionUrl: STATIC_DEV ? 'api/transaction-create' : 'transaction/create',
    resultUrl: 'api/single/',
    buildCredentialQueriesUrl: 'utilities/buildCredentialQueries',
    logUrl: 'logs/',
    successPageUrl: 'customer-success.html?id=',
    postUrl: 'transaction/result/'
}

// identifies a requested credential in the form (keys, radio groups), as scheme labels are not unique
let nextCredentialUid = 0

// The claims of a credential (JsonClaimsDto or MdocClaimsDto): the checked ones are required, with the optional
// claims if the credential contains them all, or with the first option of alternative claims it satisfies. Without any,
// the service requests the mandatory claims of its type.
function claimsOf(credential) {
    const paths = keys => keys
        .map(key => credential.attributes.find(attr => pathKey(attr.path) === key)?.path)
        .filter(Boolean)
    // claims that are not selectively disclosable are presented anyway, so they are not requested on their own
    const required = credential.attributes.filter(attr => attr.isSelected && attr.sd !== false).map(attr => attr.path)
    const extraClaims = credential.extraClaims
    if (extraClaims?.type === 'alternatives') {
        return {type: 'alternatives', common: required, options: extraClaims.options.map(paths)}
    }
    const ifAvailable = extraClaims?.type === 'optional' ? paths(extraClaims.claims) : []
    return required.length || ifAvailable.length ? {type: 'all', required, ifAvailable} : undefined
}

// The controller of the purposes of use cases ISO/IEC DIS 18013-5:2026, 10.2.5 defines, e.g. 3 for age verification
const ISO_PURPOSE_CONTROLLER = 'org.iso.jtc1.sc17'

function normalizeCertificateItems(items) {
    if (!Array.isArray(items)) return []
    return items.filter(item => item && typeof item === "object")
}

const createBasicSetup = function (config, options = {}) {

    // --- STATE ---------------------------------------------------

    const reqSelection = ref({
        credentials: [],
        dcqlQuery: null,
        dcqlQueryError: null,
        // the ISO DeviceRequest of the typed request, or why ISO can not express it
        deviceRequest: null,
        deviceRequestError: null,
        // sets of credentials (each option by the uids of its credentials), or none to require every credential
        sets: null,
        // whether the DCQL query has been edited, and is requested as is instead of the typed request
        rawDcql: false,
        selectedWrpacId: null,
        selectedWrprcId: null,
    })
    const selections = ref({})
    const credentialRequestOptions = ref({})
    const error = ref({type: null, message: null})
    const reqResult = ref({
        profiles: null,
    })
    const activeProfileName = ref(null)
    const activeProfile = computed(() => {
        if (!reqResult.value?.profiles || !activeProfileName.value) {
            return null
        }
        return reqResult.value.profiles.find(profile => profile.name === activeProfileName.value) || null
    })
    const reqChanged = ref({
        oldRequestJSON: null,
        changed: false,
    })
    // ISO 18013-7 Annex C can be offered for a typed request ISO can express, as the service built its DeviceRequest,
    // and for an edited DCQL query of mdocs, which the service converts, if ISO can express it.
    const isMdocRequest = computed(() => {
        if (!reqSelection.value.rawDcql) return reqSelection.value.deviceRequest != null
        const credentials = reqSelection.value.credentials || []
        return credentials.length > 0 && credentials.every(c => c?.representation?.value === 'ISO_MDOC')
    })
    // Why ISO 18013-7 Annex C is not offered, if the service says so
    const isMdocRequestUnavailableReason = computed(() =>
        reqSelection.value.rawDcql ? null : reqSelection.value.deviceRequestError
    )
    const requestedCredentialsChanged = ref({
        oldRequestedCredentialsJSON: null,
        changed: false,
    })
    const wrpacPreviews = ref([])
    const wrprcPreviews = ref([])

    let resultInterval = null
    let requestQueriesPromise = null

    // --- FUNCTIONS -----------------------------------------------

    // The typed request of the form (PresentationRequestDto): every credential of a chosen type and presentation type,
    // with its claims as claims path pointers, e.g. ["address", "street_address"] or [namespace, element], see
    // claimsOf, and the sets of alternative combinations of them, or none to require every credential.
    function createPresentationRequest() {
        const credentials = requestedCredentials(reqSelection.value.credentials)
        const ids = credentialIds(credentials)
        const idByUid = new Map(credentials.map((credential, index) => [credential.uid, ids[index]]))
        const sets = (reqSelection.value.sets || []).map(set => ({
            options: set.options.map(option => option.map(uid => idByUid.get(uid)).filter(Boolean)),
            required: set.required,
            ...(set.purpose ? {purposeHints: {[ISO_PURPOSE_CONTROLLER]: set.purpose}} : {}),
        }))
        return {
            ...(sets.length ? {sets} : {}),
            credentials: credentials.map((credential, index) => {
                const {format, typeMember} = FORMATS[credential.representation.value]
                const claims = claimsOf(credential)
                const retained = credential.representation.value === 'ISO_MDOC'
                    ? (credential.intentToRetain || [])
                        .map(key => credential.attributes.find(attr => pathKey(attr.path) === key))
                        .filter(attr => attr?.isSelected)
                        .map(attr => attr.path)
                    : []
                return {
                    format,
                    id: ids[index],
                    [typeMember]: credential.schemeType.value,
                    ...(claims ? {claims} : {}),
                    ...(credential.multiple ? {multiple: true} : {}),
                    ...(credential.trustedAuthorities?.length ? {trustedAuthorities: credential.trustedAuthorities} : {}),
                    ...(retained.length ? {intentToRetain: retained} : {}),
                }
            }),
        }
    }

    function createRequestBuilderJSON() {
        return JSON.stringify(createPresentationRequest())
    }

    async function buildCredentialQueries(requestBuilderJson) {
        const response = await fetch(URLs.buildCredentialQueriesUrl, {
            method: "POST",
            headers: {
                'Accept': 'application/json',
                'Content-Type': 'application/json',
            },
            body: requestBuilderJson
        });
        if (!response.ok) {
            const errorMessage = await parseErrorResponse(response)
            throw new Error('Network response was not ok: ' + errorMessage);
        }
        let queries = await response.json();

        return {
            dcqlQuery: queries["dcqlQuery"] == null ? null : JSON.stringify(queries["dcqlQuery"], null, 4),
            dcqlQueryError: queries["dcqlQueryError"],
            deviceRequest: queries["deviceRequest"],
            deviceRequestError: queries["deviceRequestError"],
        }
    }

    function clearError() {
        error.value.type = null
        error.value.message = null
    }

    function setError(type, message = null) {
        error.value.type = type
        error.value.message = message
    }

    async function parseErrorResponse(response) {
        const contentType = response.headers.get('content-type') || ''
        let errorBody = "Unknown error"

        try {
            if (contentType.includes('json')) {
                errorBody = await response.json()
            } else {
                errorBody = await response.text()
            }
        } catch (parseError) {
            console.warn('Failed to parse error response', parseError)
        }

        if (typeof errorBody === 'string' && errorBody.trim()) {
            return errorBody
        }
        if (errorBody && typeof errorBody === 'object') {
            return errorBody.detail || errorBody.error || errorBody.message || JSON.stringify(errorBody)
        }
        return response.statusText
    }

    function validateDcApiSelection(selection) {
        const errors = [];
        // ISO Annex C only counts as a selection when the current request is actually mdoc.
        const isoSelected = selection?.isoMdoc === true && isMdocRequest.value
        if (!selection || !['NONE', 'SIGNED', 'UNSIGNED'].includes(selection.oid4vpMode)) {
            errors.push("Please choose an OpenID4VP mode for the Digital Credentials API request.");
        } else if (selection.oid4vpMode === 'NONE' && !isoSelected) {
            errors.push("Please select at least one Digital Credentials API request type.");
        }
        return errors;
    }

    async function prefetchCredentialRequestOptions(profile, selection) {
        console.log('prefetchCredentialRequestOptions for profile', profile.name, 'with selection', selection)
        if (!profile || !profile.url) {
            if (profile) credentialRequestOptions.value[profile.name] = null
            return
        }

        try {
            // clear previous error
            clearError()
            const requestUrl = new URL(profile.dcApiUrl || profile.url)

            const validationErrors = validateDcApiSelection(selection);
            if (validationErrors.length > 0) {
                credentialRequestOptions.value[profile.name] = null;
                // Nothing selected yet is a normal idle state, not an error to surface.
                return;
            }

            requestUrl.searchParams.set('oid4vpMode', selection.oid4vpMode)
            requestUrl.searchParams.set('isoMdoc', String(selection.isoMdoc === true && isMdocRequest.value))
            requestUrl.searchParams.set('encrypt', String(selection.encrypt !== false))
            console.log("Going to pre-fetch from requestUri", requestUrl.toString())

            const response = await fetch(requestUrl);
            if (!response.ok) {
                const errorMessage = await parseErrorResponse(response)

                if (response.status === 400 && typeof errorMessage === 'string' && errorMessage.startsWith("Wrong representation")) {
                    setError("INCOMPATIBLE_PRESENTATION_TYPE");
                    credentialRequestOptions.value[profile.name] = null;
                    return;
                } else {
                    throw new Error('Network response was not ok: ' + errorMessage);
                }
            }

            const options = await response.json();

            credentialRequestOptions.value[profile.name] = options
            console.log('pre-fetched options for profile', profile.name, options)
        } catch (err) {
            console.log('error in pre-fetch: ', err)
            setError("GENERIC", "Error in pre-fetching DC API options: " + err)
            credentialRequestOptions.value[profile.name] = null
            throw err
        }
    }

    async function updateProfile(profile) {
        console.log('updateProfile', profile)

        let credentials = []
        for (let key in profile.credentials) {
            let credential = profile.credentials[key]

            // for value in profile, get expanded label/value form from config
            const schemeType = config.schemeTypes.find((type) => type.value == credential.schemeType)
            const representation = config.representation.find((type) => type.value == credential.representation)

            let attrs = []
            if (schemeType) {
                // find attributes that are marked as isSelected in profile
                const selected = new Set(credential.attributes.filter(x => x.isSelected).map(x => pathKey(x.path)))

                // copy all attributes from config for this credential type, and mark some as isSelected;
                // copies keep the selection per credential when the same type is requested twice
                attrs = schemeType.attributes.map(attr => ({...attr, isSelected: selected.has(pathKey(attr.path))}))
            }

            credentials.push({
                uid: nextCredentialUid++,
                // a stable ID of the credential, e.g. of a test case, or none to derive it from its type
                id: credential.id,
                schemeType: schemeType,
                representation: representation,
                // sd/validRepresentations come from the resolved scheme (as in updateSchemeType), not the
                // profile entry — inline page profiles omit them, which left Attributes blank until reselect.
                validRepresentations: schemeType ? schemeType.validRepresentations : undefined,
                sd: schemeType ? schemeType.sd : credential.sd,
                attributes: attrs,
                // optional or alternative claims of the profile, each claim by the key of its path
                extraClaims: credential.extraClaims ?? null,
            })
        }
        // sets of the profile, referencing its credentials by their IDs
        const uidById = new Map(credentials.map(credential => [credential.id, credential.uid]))
        const sets = profile.sets?.map(set => ({
            required: set.required,
            purpose: set.purpose ?? null,
            options: set.options.map(option => option.map(id => uidById.get(id)).filter(uid => uid != null)),
        })) ?? null

        reqSelection.value = {
            credentials: credentials,
            profileLabel: profile.label,
            profileName: profile.name,
            sets: sets,
            rawDcql: false,
            selectedWrpacId: reqSelection.value.selectedWrpacId ?? null,
            selectedWrprcId: reqSelection.value.selectedWrprcId ?? null,
        }
        console.log('updateProfile result', reqSelection.value)

        handleRequestChanged()
    }

    // Loads an example request (see request-examples.js) into the form of the current profile
    async function loadExample(example) {
        console.log('loadExample', example)
        await updateProfile({
            label: reqSelection.value.profileLabel,
            name: reqSelection.value.profileName,
            sets: example.sets,
            credentials: example.credentials.map(credential => ({
                id: credential.id,
                schemeType: credential.schemeType,
                representation: credential.representation,
                attributes: credential.claims.map(path => ({path, isSelected: true})),
                extraClaims: credential.extraClaims?.type === 'optional'
                    ? {type: 'optional', claims: credential.extraClaims.claims.map(pathKey)}
                    : credential.extraClaims?.type === 'alternatives'
                        ? {type: 'alternatives', options: credential.extraClaims.options.map(option => option.map(pathKey))}
                        : null,
            })),
        })
    }

    async function updateSchemeType(credential, schemeType) {
        console.log('updateSchemeType', schemeType)
        credential.schemeType = schemeType
        credential.attributes = schemeType.attributes.map(attr => ({...attr}))
        credential.extraClaims = null
        credential.intentToRetain = []
        credential.trustedAuthorities = []
        credential.validRepresentations = schemeType.validRepresentations
        credential.sd = schemeType.sd
        // pre-select the first valid representation if none is selected or the current one is not supported
        if (!credential.representation || !schemeType.validRepresentations.includes(credential.representation.value)) {
            credential.representation = config.representation
                .find(r => schemeType.validRepresentations.includes(r.value)) || null
        }
        handleRequestChanged()
    }

    async function updateSelectedWrpac(selectedWrpacId) {
        console.log('updateSelectedWrpac', selectedWrpacId)
        reqSelection.value.selectedWrpacId = selectedWrpacId
        compareRequestChanged()
    }

    async function updateSelectedWrprc(selectedWrprcId) {
        console.log('updateSelectedWrprc', selectedWrprcId)
        reqSelection.value.selectedWrprcId = selectedWrprcId
        compareRequestChanged()
    }

    async function updateRepresentation(credential, representation) {
        console.log('updateRepresentation', representation)
        credential.representation = representation
        handleRequestChanged()
    }

    async function updateAttribute(attribute) {
        console.log('updateAttribute', attribute)
        attribute.isSelected = !attribute.isSelected
        if (attribute.isSelected) {
            // a checked claim is required, so it is no longer optional or part of an alternative
            const key = pathKey(attribute.path)
            for (const credential of reqSelection.value.credentials) {
                if (!credential.attributes.includes(attribute) || !credential.extraClaims) continue
                const extraClaims = credential.extraClaims
                credential.extraClaims = extraClaims.type === 'optional'
                    ? {...extraClaims, claims: extraClaims.claims.filter(it => it !== key)}
                    : {...extraClaims, options: extraClaims.options.map(option => option.filter(it => it !== key))}
            }
        }
        handleRequestChanged()
    }

    // The ID of a credential's query (null to derive it), whether several credentials may be presented, for an mdoc
    // the keys of the data elements to retain, and the IDs of the authorities whose issuers are accepted
    async function updateCredentialOptions(credential, changes) {
        console.log('updateCredentialOptions', changes)
        Object.assign(credential, changes)
        handleRequestChanged()
    }

    // Sets of credentials, or none to require every credential
    async function updateSets(sets) {
        console.log('updateSets', sets)
        reqSelection.value.sets = sets
        handleRequestChanged()
    }

    // Optional claims ({type: 'optional', claims}) or alternative ones ({type: 'alternatives', options}) of a
    // credential, each claim by the key of its path, or none
    async function updateExtraClaims(credential, extraClaims) {
        console.log('updateExtraClaims', extraClaims)
        credential.extraClaims = extraClaims
        handleRequestChanged()
    }

    async function addCredential() {
        console.log('addCredential')
        reqSelection.value.credentials.push({
            "uid": nextCredentialUid++,
            "schemeType": null,
            "representation": null,
            "sd": null,
            "attributes": []
        })
        handleRequestChanged()
    }

    async function removeCredential(credential) {
        console.log('removeCredential', credential)
        const index = reqSelection.value.credentials.indexOf(credential)
        reqSelection.value.credentials.splice(index, 1)
        if (reqSelection.value.sets) {
            reqSelection.value.sets = reqSelection.value.sets.map(set => ({
                ...set,
                options: set.options.map(option => option.filter(uid => uid !== credential.uid)),
            }))
        }
        handleRequestChanged()
    }

    async function updateDcqlQuery(dcqlQuery) {
        console.log('updateDcqlQuery', dcqlQuery)
        reqSelection.value.dcqlQuery = dcqlQuery
        reqSelection.value.rawDcql = true
        compareRequestChanged()
    }

    // Requests the form again instead of the edited DCQL query, building its queries anew
    async function resetDcqlQuery() {
        console.log('resetDcqlQuery')
        requestedCredentialsChanged.value.oldRequestedCredentialsJSON = null
        await handleRequestChanged()
    }

    function validate() {
        const errors = [];

        // get allowed values
        const allowedSchemeTypes = config.schemeTypes.map(x => x.value)
        const allowedRepresentations = config.representation.map(x => x.value)

        // check credentials
        for (let index in reqSelection.value.credentials) {
            const credential = reqSelection.value.credentials[index]

            // check scheme type
            const schemeType = credential.schemeType
            if (schemeType == null || typeof schemeType != "object" || typeof schemeType.value != "string") {
                errors.push("Credential Type not set")
            } else if (!allowedSchemeTypes.includes(schemeType.value)) {
                errors.push("Credential Type invalid")
            }

            // check representation type
            const representation = credential.representation
            if (representation == null || typeof representation != "object" || typeof representation.value != "string") {
                errors.push("Presentation Type not set")
            } else if (!allowedRepresentations.includes(representation.value)) {
                errors.push("Presentation Type invalid")
            }
        }

        return errors
    }

    // A typed request is valid if the service built its DCQL query, and an edited one must be JSON, so check it
    // after the queries have been refreshed rather than in validate().
    function validateDcqlQuery() {
        const errors = []
        const dcqlQuery = reqSelection.value.dcqlQuery

        if (dcqlQuery == null || dcqlQuery === "") {
            const reason = reqSelection.value.dcqlQueryError
            errors.push(reason ? "DCQL Query not set: " + reason : "DCQL Query not set")
            return errors
        }

        try {
            if (JSON.parse(dcqlQuery) == null) {
                errors.push("DCQL Query malformed")
            }
        } catch (err) {
            errors.push("DCQL Query invalid: " + err.message)
        }

        return errors
    }

    // The typed request of the form, or the DCQL query as edited
    function createRequestJSON() {
        const dcqlQuery = reqSelection.value.dcqlQuery === "" ? null : reqSelection.value.dcqlQuery
        const request = {
            ...(reqSelection.value.rawDcql
                ? {dcqlQuery: dcqlQuery == null ? null : JSON.parse(dcqlQuery)}
                : {presentation: createPresentationRequest()}),
            selectedWrpacId: reqSelection.value.selectedWrpacId,
            selectedWrprcId: reqSelection.value.selectedWrprcId,
            ...(options.transactionFields || {}),
        }

        return JSON.stringify(request)
    }

    async function invokeDCAPI(url, selection) {
        try {
            clearError()

            const validationErrors = validateDcApiSelection(selection);
            if (validationErrors.length > 0) {
                setError("GENERIC", validationErrors.join(" "));
                return;
            }

            if (reqResult.value == null || reqResult.value.profiles == null)
                return;

            const requestUrl = new URL(url)
            const segments = requestUrl.pathname.split('/').filter(Boolean);
            const id = segments.pop();

            const profile = reqResult.value.profiles.find(p => p.url === url || p.dcApiUrl === url);
            if (!profile) {
                throw new Error("Profile not found for url: " + url);
            }

            const credentialRequestOptionsToUse = credentialRequestOptions.value[profile.name];

            if (!credentialRequestOptionsToUse) {
                setError("GENERIC", "Credential request options not ready. They might still be loading. Please try again shortly.");
                console.error("Credential request options not found for profile:", profile.name);
                return;
            }

            console.log(`Credential request options: `, credentialRequestOptionsToUse)

            const walletResponse = await navigator.credentials.get(credentialRequestOptionsToUse);

            if (walletResponse.constructor.name !== 'DigitalCredential') {
                throw new Error("Digital Credentials response not understood")
            }

            console.log("Response Data: " + walletResponse.data + " Protocol: " + walletResponse.protocol)

            const serverResponse = await fetch(URLs.postUrl + id, {
                method: 'POST',
                headers: {
                    'Accept': 'application/json',
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify(walletResponse)
            });

            let serverResponseJson = await serverResponse.json();
            console.log(`Server Response: `, serverResponseJson)

            if (!serverResponse.ok) {
                throw new Error('Network response was not ok: ' + serverResponseJson.error);
            }

            clearError()
            options.onAuthenticationCompleted?.(id)
        } catch (err) {
            console.log('error: ', err)
            setError("GENERIC", "Error in DC API: " + err)
        }
    }

    async function generateQrCode() {
        console.log('generateQrCode', reqSelection.value)

        try {
            const validationErrors = validate()
            if (validationErrors.length > 0) {
                reqResult.value = null
                setError("GENERIC", "Validation Error: " + validationErrors.join(", "))
                return
            }

            await handleRequestChanged()

            const dcqlErrors = validateDcqlQuery()
            if (dcqlErrors.length > 0) {
                reqResult.value = null
                setError("GENERIC", "Validation Error: " + dcqlErrors.join(", "))
                return
            }

            const requestJSON = createRequestJSON()
            console.log(`generateQrCode: fetching ${requestJSON}`)

            // request QR code, link url and id
            const response = await fetch(URLs.transactionUrl, {
                method: STATIC_DEV ? 'GET' : 'POST',
                headers: {"Content-Type": "application/json"},
                body: STATIC_DEV ? null : requestJSON,
            })
            if (response.ok) {
                const data = await response.json()
                console.log('generateQrCode: got ', data)
                reqResult.value = {
                    profiles: data.profiles
                }

                const newSelections = {}
                const newCredentialRequestOptions = {}
                for (const profile of data.profiles) {
                    newSelections[profile.name] = options.defaultDcApiSelection || {
                        oid4vpMode: 'SIGNED', // Default: signed OpenID4VP, encrypted, no ISO
                        isoMdoc: false,
                        encrypt: true,
                    }
                    newCredentialRequestOptions[profile.name] = null
                }
                selections.value = newSelections
                credentialRequestOptions.value = newCredentialRequestOptions

                clearError()
                resetRequestChanged()
            } else {
                const data = (await response.text())
                console.log(`generateQrCode: error ${data}`)
                throw data
            }
        } catch (err) {
            console.log(`error: ${err}`)
            reqResult.value = null
            setError("GENERIC", "Error generating request: " + err)
            throw err
        }
    }

    async function loadResult() {
        try {
            if (reqResult.value == null || reqResult.value.profiles == null)
                return;
            for (const item of reqResult.value.profiles) {
                let response = await fetch(URLs.resultUrl + item.id);
                if (response.ok) {
                    try {
                        const data = await response.json();
                        if (data != null) {
                            console.log('loadResult got: ', data);
                            // navigate to the success page
                            window.location.href = URLs.successPageUrl + item.id
                        }
                    } catch (error) {
                        // do nothing
                    }
                }
                let logResponse = await fetch(URLs.logUrl + item.id);
                if (logResponse.ok) {
                    try {
                        const data = await logResponse.json();
                        data.forEach(it => console.log(it))
                    } catch (error) {
                        // do nothing
                    }
                }
            }
        } catch (error) {
            console.log('error: ', error)
        }
    }

    async function startPeriodicUpdate() {
        if (resultInterval == null) {
            loadResult() // initially
            resultInterval = setInterval(loadResult, 2000) // periodically
        }
    }

    function resetRequestChanged() {
        try {
            const requestJSON = createRequestJSON()
            const changed = requestJSON != reqChanged.value.oldRequestJSON
            reqChanged.value.changed = false
            reqChanged.value.oldRequestJSON = requestJSON
        } catch (error) {
            reqChanged.value.changed = false
        }
    }

    function compareRequestedCredentialsChanged() {
        try {
            const requestBuilderJSON = createRequestBuilderJSON()
            const changed = requestBuilderJSON != requestedCredentialsChanged.value.oldRequestedCredentialsJSON
            requestedCredentialsChanged.value.changed = changed
        } catch (error) {
            requestedCredentialsChanged.value.changed = true
        }
    }

    function compareRequestChanged() {
        compareRequestedCredentialsChanged()
        if(requestedCredentialsChanged.value.changed) {
            reqChanged.value.changed = true
        } else {
            try {
                const requestJSON = createRequestJSON()
                const changed = requestJSON != reqChanged.value.oldRequestJSON
                reqChanged.value.changed = changed
            } catch (error) {
                reqChanged.value.changed = true
            }
        }
    }

    async function handleRequestChanged() {
        compareRequestChanged()
        if(requestedCredentialsChanged.value.changed == false) {
            return
        }

        if (requestQueriesPromise != null) {
            await requestQueriesPromise
            return
        }

        requestQueriesPromise = (async () => {
            // refresh credential queries
            const requestBuilderJson = createRequestBuilderJSON()
            const newQueries = await buildCredentialQueries(requestBuilderJson)
            requestedCredentialsChanged.value.oldRequestedCredentialsJSON = requestBuilderJson
            requestedCredentialsChanged.value.changed = false

            reqSelection.value.dcqlQuery = newQueries["dcqlQuery"]
            reqSelection.value.dcqlQueryError = newQueries["dcqlQueryError"]
            reqSelection.value.deviceRequest = newQueries["deviceRequest"]
            reqSelection.value.deviceRequestError = newQueries["deviceRequestError"]
            // the form changed, so its typed request replaces an edited DCQL query
            reqSelection.value.rawDcql = false
        })()

        try {
            await requestQueriesPromise
        } finally {
            requestQueriesPromise = null
        }
    }

    watch([selections, activeProfile], async () => {
        const profile = activeProfile.value
        if (!profile) return
        if (!selections.value[profile.name]) return
        if (!profile.supportedOptions?.includes('DC_API')) {
            return
        }
        await prefetchCredentialRequestOptions(profile, selections.value[profile.name])
    }, {deep: true})

    watch(activeProfile, (profile) => {
        clearError()
        if (!profile?.supportedOptions?.includes('DC_API')) {
            return
        }
        const currentSelection = selections.value[profile.name] || {}
        if (!['NONE', 'SIGNED', 'UNSIGNED'].includes(currentSelection.oid4vpMode)) {
            selections.value[profile.name] = {
                ...currentSelection,
                oid4vpMode: 'SIGNED',
                isoMdoc: currentSelection.isoMdoc === true,
                encrypt: currentSelection.encrypt !== false,
            }
        }
    })

    watch(() => error.value.type, async (type) => {
        if (!type) return
        await nextTick()
        document.getElementById('error-alert')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })

    updateProfile(config.profiles[0])
    loadCertificatePreviews()

    async function loadCertificatePreviews() {
        try {
            const [accessResp, registrationsResp] = await Promise.all([
                fetch("api/wrp/certs/access", {cache: "no-store"}),
                fetch("api/wrp/certs/registrations", {cache: "no-store"}),
            ])
            wrpacPreviews.value = accessResp.ok ? normalizeCertificateItems(await accessResp.json()) : []
            wrprcPreviews.value = registrationsResp.ok ? normalizeCertificateItems(await registrationsResp.json()) : []
            syncCertificateSelection()
        } catch (err) {
            console.log('loadCertificatePreviews error: ', err)
            wrpacPreviews.value = []
            wrprcPreviews.value = []
            syncCertificateSelection()
        }
    }

    function syncCertificateSelection() {
        const wrpacIds = new Set(wrpacPreviews.value.map(item => item.id))
        const wrprcIds = new Set(wrprcPreviews.value.map(item => item.id))
        if (reqSelection.value.selectedWrpacId !== null && !wrpacIds.has(reqSelection.value.selectedWrpacId)) {
            reqSelection.value.selectedWrpacId = null
        }
        if (reqSelection.value.selectedWrprcId !== null && !wrprcIds.has(reqSelection.value.selectedWrprcId)) {
            reqSelection.value.selectedWrprcId = null
        }
    }
    // --- RETURNS -------------------------------------------------

    return {
        config,
        wrpacPreviews,
        wrprcPreviews,
        reqSelection,
        isMdocRequest,
        isMdocRequestUnavailableReason,
        selections,
        reqResult,
        activeProfileName,
        activeProfile,
        error,
        reqChanged,
        updateProfile,
        loadExample,
        updateSchemeType,
        updateRepresentation,
        updateSelectedWrpac,
        updateSelectedWrprc,
        addCredential,
        removeCredential,
        updateDcqlQuery,
        resetDcqlQuery,
        updateAttribute,
        updateExtraClaims,
        updateSets,
        updateCredentialOptions,
        generateQrCode,
        startPeriodicUpdate,
        resetRequestChanged,
        compareRequestChanged,
        invokeDCAPI,
        loadCertificatePreviews,
    }
}

export {createBasicSetup}
