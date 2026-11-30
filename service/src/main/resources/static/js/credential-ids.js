// Which credentials of the form are requested, and the IDs of their DCQL Credential Queries (OpenID4VP 1.0, 6.1)

// The DCQL format of each presentation type (OpenID4VP 1.0, B), and the member naming its credential type
export const FORMATS = {
    SD_JWT: {format: 'dc+sd-jwt', typeMember: 'vct'},
    ISO_MDOC: {format: 'mso_mdoc', typeMember: 'docType'},
    PLAIN_JWT: {format: 'jwt_vc_json', typeMember: 'type'},
}

// An ID of a DCQL Credential Query (OpenID4VP 1.0, 6.1) for a credential type: its last name that is not a version,
// e.g. "pid" for urn:eudi:pid:1 and eu.europa.ec.eudi.pid.1, or "mDL" for org.iso.18013.5.1.mDL
function credentialIdBase(identifier) {
    const names = String(identifier || '').split(/[:.]/).filter(name => name && !/^\d+$/.test(name))
    return (names.pop() || 'credential').replace(/[^A-Za-z0-9_-]/g, '_')
}

// The credentials of the form that are requested: those with a credential type and a presentation type
export function requestedCredentials(credentials) {
    return credentials.filter(credential => credential.schemeType?.value && FORMATS[credential.representation?.value])
}

// The ID of each credential: the one it has (e.g. of a test case), or one derived from its type, unique in the request
export function credentialIds(credentials) {
    const used = new Set(credentials.map(credential => credential.id).filter(Boolean))
    return credentials.map(credential => {
        if (credential.id) return credential.id
        const base = credentialIdBase(credential.schemeType?.value)
        let id = base
        for (let n = 2; used.has(id); n++) id = `${base}_${n}`
        used.add(id)
        return id
    })
}
