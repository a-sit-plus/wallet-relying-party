import {formatPath, pathKey} from '../claim-paths.js'
import {credentialIds, requestedCredentials} from '../credential-ids.js'

// What DCQL and ISO allow as ID of a Credential Query: "alphanumeric, underscore (_), or hyphen (-) characters"
const ID_PATTERN = /^[A-Za-z0-9_-]+$/

// Further options of a requested credential, hidden behind a button: the ID of its Credential Query, whether several
// credentials may be presented, and for an mdoc the requested data elements the verifier intends to retain
export default {
    props: {
        credential: {},
        request: {},
    },
    emits: ['updateCredentialOptions'],
    data() {
        return {open: false}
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
        hasOptions() {
            return !!this.credential.id || this.credential.multiple || this.retained.length > 0
        },
    },
    methods: {
        update(changes) {
            this.$emit('updateCredentialOptions', this.credential, changes)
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
