import {pathKey} from './claim-paths.js'
import {credentialIds, requestedCredentials} from './credential-ids.js'

// The purposes of use cases ISO/IEC DIS 18013-5:2026, 10.2.5 defines
const PURPOSES = {1: 'identity verification', 2: 'driving privilege verification', 3: 'age verification'}

// "a", "a and b", "a, b and c"
function list(items) {
    return items.length <= 1 ? items.join('') : `${items.slice(0, -1).join(', ')} and ${items[items.length - 1]}`
}

// What is requested of one credential, in sentences
function describeCredential(credential, id) {
    const attributes = credential.attributes || []
    const labelOf = key => attributes.find(attr => pathKey(attr.path) === key)?.label || key
    const isMdoc = credential.representation.value === 'ISO_MDOC'
    const checked = attributes.filter(attr => attr.isSelected && attr.sd !== false).map(attr => attr.label)
    const always = attributes.filter(attr => attr.sd === false).map(attr => attr.label)
    const extraClaims = credential.extraClaims
    const sentences = []

    if (checked.length) sentences.push(`Requests ${list(checked)}.`)
    else if (!extraClaims) sentences.push('Requests the claims its type metadata mark as mandatory.')
    if (extraClaims?.type === 'optional' && extraClaims.claims.length) {
        const claims = extraClaims.claims.map(labelOf)
        sentences.push(`Also ${list(claims)}, but only if the credential has ${claims.length > 1 ? 'all of them' : 'it'}` +
            (isMdoc ? ' (not requested over ISO 18013-7 Annex C).' : '.'))
    }
    if (extraClaims?.type === 'alternatives') {
        const options = extraClaims.options.map(option => option.length ? list(option.map(labelOf)) : 'nothing further')
        sentences.push(`${checked.length ? 'Also' : 'Requests'} ${options.join(', or else ')}: the first one the ` +
            'credential has.')
    }
    if (always.length) sentences.push(`${list(always)} ${always.length > 1 ? 'are' : 'is'} always presented.`)
    if (credential.multiple) sentences.push('Several credentials of this type are accepted.')
    const authorities = credential.trustedAuthorities?.length || 0
    if (authorities) {
        sentences.push(`Only from issuers certified by ${authorities === 1 ? 'the selected authority' :
            `one of the ${authorities} selected authorities`}.`)
    }
    const retained = (credential.intentToRetain || [])
        .filter(key => attributes.some(attr => attr.isSelected && pathKey(attr.path) === key))
        .map(labelOf)
    if (isMdoc && retained.length) sentences.push(`The verifier intends to retain ${list(retained)}.`)

    return {
        name: [credential.schemeType.label, credential.representation.label].filter(Boolean).join(', '),
        id,
        sentences,
    }
}

// The request of the form in plain language: its credential sets, each with its options of credentials and what is
// requested of each credential; null for an edited DCQL query, which is requested as is
export function summarizeRequest(request) {
    if (request.rawDcql) return null
    const credentials = requestedCredentials(request.credentials || [])
    const ids = credentialIds(credentials)
    const byUid = new Map(credentials.map((credential, index) => [credential.uid, describeCredential(credential, ids[index])]))
    const sets = request.sets?.length
        ? request.sets
        : [{required: true, purpose: null, options: [credentials.map(credential => credential.uid)], implicit: true}]
    return sets.map((set, index) => ({
        title: set.implicit ? 'Every credential is required' : [
            `Set ${index + 1}`,
            set.required ? 'required' : 'optional',
            set.purpose ? `for ${PURPOSES[set.purpose] || `purpose ${set.purpose}`} (ISO only)` : null,
        ].filter(Boolean).join(', '),
        options: set.options
            .map(option => option.map(uid => byUid.get(uid)).filter(Boolean))
            .filter(option => option.length),
    }))
}
