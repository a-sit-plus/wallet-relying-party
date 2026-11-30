import {formatPath, pathKey} from '../claim-paths.js'
import {credentialIds, requestedCredentials} from '../credential-ids.js'

// The certificate authorities of trusted issuers, loaded once for every credential of the page
let issuerAuthorities = null

function loadIssuerAuthorities() {
    issuerAuthorities ??= fetch('api/trust/issuer-authorities', {cache: 'no-store'})
        .then(response => response.ok ? response.json() : [])
        .catch(error => {
            console.warn('Failed to load the issuer authorities', error)
            return []
        })
    return issuerAuthorities
}

// What DCQL and ISO allow as ID of a Credential Query: "alphanumeric, underscore (_), or hyphen (-) characters"
const ID_PATTERN = /^[A-Za-z0-9_-]+$/

// Further options of a requested credential, hidden behind a button: the ID of its Credential Query, whether several
// credentials may be presented, for an mdoc the requested data elements the verifier intends to retain, and the
// certificate authorities whose issuers the verifier accepts
export default {
    props: {
        credential: {},
        request: {},
    },
    emits: ['updateCredentialOptions'],
    data() {
        return {open: false, authorities: []}
    },
    async mounted() {
        this.authorities = await loadIssuerAuthorities()
    },
    computed: {
        isMdoc() {
            return this.credential.representation?.value === 'ISO_MDOC'
        },
        // The ID the credential gets without one of its own, derived from its type
        derivedId() {
            const credentials = requestedCredentials(this.request.credentials || [])
                .map(credential => credential === this.credential ? {...credential, id: null} : credential)
            const index = credentials.findIndex(credential => credential.uid === this.credential.uid)
            return index < 0 ? '' : credentialIds(credentials)[index]
        },
        idError() {
            const id = this.credential.id
            if (!id) return null
            if (!ID_PATTERN.test(id)) return 'Only letters, digits, "_" and "-" are allowed.'
            const shared = requestedCredentials(this.request.credentials || [])
                .filter(credential => credential !== this.credential && credential.id === id)
            return shared.length ? 'Another credential has this ID.' : null
        },
        // The checked claims, which are requested from the mdoc, and may be retained
        requestedClaims() {
            return (this.credential.attributes || []).filter(attr => attr.isSelected)
        },
        retained() {
            return this.credential.intentToRetain || []
        },
        // The authorities that certify issuers of the credential's type, by its identifier (vct or docType)
        typeAuthorities() {
            return this.authorities.filter(authority => authority.credentialTypes.includes(this.credential.schemeType?.value))
        },
        trusted() {
            return this.credential.trustedAuthorities || []
        },
        hasOptions() {
            return !!this.credential.id || this.credential.multiple || this.retained.length > 0 || this.trusted.length > 0
        },
    },
    methods: {
        update(changes) {
            this.$emit('updateCredentialOptions', this.credential, changes)
        },
        toggleTrusted(authority, checked) {
            this.update({
                trustedAuthorities: checked
                    ? [...this.trusted, authority.id]
                    : this.trusted.filter(it => it !== authority.id),
            })
        },
        toggleRetained(attr, checked) {
            const key = pathKey(attr.path)
            this.update({intentToRetain: checked ? [...this.retained, key] : this.retained.filter(it => it !== key)})
        },
        formatPath,
        pathKey,
    },
    template: `
<button type="button" class="btn btn-sm btn-light mb-2" @click="open = !open" :aria-expanded="open">
    <i :class="open ? 'bi-chevron-down' : 'bi-chevron-right'"></i> Advanced
    <span v-if="!open && hasOptions" class="badge text-bg-secondary ms-1">set</span>
</button>
<div v-if="open" class="border rounded p-2 mb-3">
    <div class="mb-2">
        <label class="form-label small mb-0" :for="credential.uid + '-id'">ID of the credential query</label>
        <input type="text" class="form-control form-control-sm font-monospace" :id="credential.uid + '-id'"
               :class="idError ? 'is-invalid' : ''"
               :value="credential.id || ''" :placeholder="derivedId"
               @input="update({id: $event.target.value.trim() || null})">
        <div v-if="idError" class="invalid-feedback">{{ idError }}</div>
        <div v-else class="form-text mt-0">Names the presentation in the response. Empty: derived from the type.</div>
    </div>
    <div class="form-check mb-2">
        <input class="form-check-input" type="checkbox" :id="credential.uid + '-multiple'"
               :checked="credential.multiple === true"
               @change="update({multiple: $event.target.checked})">
        <label class="form-check-label small" :for="credential.uid + '-multiple'">
            Accept several credentials of this type (DCQL <code>multiple</code>, ISO <code>uniqueDocSetRequired</code>)
        </label>
    </div>
    <div class="mb-2">
        <div class="small mb-1">Accepted issuers</div>
        <div v-if="typeAuthorities.length === 0" class="form-text mt-0">
            No certificate authority of trusted issuers of this type is known: credentials of any issuer are accepted.
        </div>
        <template v-else>
            <div v-for="authority in typeAuthorities" :key="authority.id" class="form-check">
                <input class="form-check-input" type="checkbox" :id="credential.uid + '-authority-' + authority.id"
                       :checked="trusted.includes(authority.id)"
                       @change="toggleTrusted(authority, $event.target.checked)">
                <label class="form-check-label small" :for="credential.uid + '-authority-' + authority.id">
                    {{ authority.subject }}
                    <span class="text-primary font-monospace text-break" title="Subject key identifier, requested as AKI">{{ authority.id }}</span>
                </label>
            </div>
            <div class="form-text mt-0">
                Only credentials whose issuer a checked authority certified are presented (DCQL
                <code>trusted_authorities</code>, ISO <code>issuerIdentifiers</code>). None checked: any issuer.
            </div>
        </template>
    </div>
    <div v-if="isMdoc">
        <div class="small mb-1">Data elements the verifier intends to retain</div>
        <div v-if="requestedClaims.length === 0" class="form-text mt-0">Check claims to retain them.</div>
        <div v-for="attr in requestedClaims" :key="pathKey(attr.path)" class="form-check form-check-inline"
             :title="formatPath(attr.path)">
            <input class="form-check-input" type="checkbox" :id="credential.uid + '-retain-' + pathKey(attr.path)"
                   :checked="retained.includes(pathKey(attr.path))"
                   @change="toggleRetained(attr, $event.target.checked)">
            <label class="form-check-label small" :for="credential.uid + '-retain-' + pathKey(attr.path)">{{ attr.label }}</label>
        </div>
    </div>
</div>
`
}
