// The purposes ISO/IEC DIS 18013-5:2026, 10.2.5 defines for use cases (PurposeCode of the controller ISO)
const PURPOSES = [
    {value: 1, label: 'Identity verification'},
    {value: 2, label: 'Driving privilege verification'},
    {value: 3, label: 'Age verification'},
]

// Sets of credentials, see RequestedCredentialSet of VC-K: every required set has to be satisfied by one of its
// options, each a combination of credentials, an optional set may be. Without sets, every credential is required.
// Each option lists its credentials by their uid in the form.
export default {
    props: {
        request: {},
    },
    emits: ['updateSets'],
    data() {
        return {PURPOSES}
    },
    computed: {
        credentials() {
            return (this.request.credentials || []).filter(credential => credential.schemeType)
        },
        sets() {
            return this.request.sets || null
        },
        // Credentials that no set requests, which the service rejects, as they would not be requested at all
        unrequested() {
            const requested = new Set(this.sets.flatMap(set => set.options.flat()))
            return this.credentials.filter(credential => !requested.has(credential.uid))
        },
        // Options without credentials, which the service rejects, as presenting nothing satisfies them
        emptyOptions() {
            return this.sets.flatMap((set, setIndex) => set.options
                .map((option, optionIndex) => option.length ? null : `option ${optionIndex + 1} of set ${setIndex + 1}`)
                .filter(Boolean))
        },
        // For ISO 18013-7 Annex C: sets with an option that another one of them contains, e.g. [pid, mdl] and
        // [pid], which ISO can not satisfy, as exactly one document set of a use case has to be satisfied
        isoNestedSets() {
            return this.sets
                .map((set, index) => ({set, index}))
                .filter(({set}) => set.options.some((option, i) => set.options.some((other, j) =>
                    i !== j && option.length > 0 && option.every(uid => other.includes(uid))
                )))
                .map(({index}) => index + 1)
        },
    },
    methods: {
        label(credential) {
            return [credential.schemeType?.label, credential.representation?.label].filter(Boolean).join(', ')
        },
        // Starts with what is requested without sets: one required set with one option of every credential
        start() {
            this.$emit('updateSets', [{required: true, purpose: null, options: [this.credentials.map(it => it.uid)]}])
        },
        update(change) {
            const next = this.sets.map(set => ({...set, options: set.options.map(option => [...option])}))
            change(next)
            this.$emit('updateSets', next.length ? next : null)
        },
        toggle(setIndex, optionIndex, uid, checked) {
            this.update(next => {
                const option = next[setIndex].options[optionIndex]
                next[setIndex].options[optionIndex] = checked ? [...option, uid] : option.filter(it => it !== uid)
            })
        },
        moveOption(setIndex, optionIndex, offset) {
            this.update(next => {
                const options = next[setIndex].options
                const [option] = options.splice(optionIndex, 1)
                options.splice(optionIndex + offset, 0, option)
            })
        },
    },
    template: `
<div v-if="!sets" class="mb-3">
    <button type="button" class="btn btn-light" :disabled="credentials.length === 0" @click="start()"
            title="Request alternative combinations of credentials, or optional ones">
        <i class="bi-plus"></i>Credential sets
    </button>
</div>
<div v-else class="border rounded p-3 mb-3">
    <div class="d-flex justify-content-between align-items-center mb-1">
        <span class="fw-semibold">Credential sets</span>
        <button type="button" class="btn btn-sm btn-light" title="Remove the sets: every credential is required"
                @click="$emit('updateSets', null)"><i class="bi-trash3"></i></button>
    </div>
    <p class="form-text mt-0 mb-2">
        Every required set is satisfied by one of its options, each a combination of credentials, an optional one may be.
    </p>
    <div v-for="(set, setIndex) in sets" :key="setIndex" class="border rounded p-2 mb-2">
        <div class="d-flex flex-wrap gap-2 align-items-center justify-content-between mb-2">
            <span class="fw-semibold small">Set {{ setIndex + 1 }}</span>
            <span class="d-flex flex-wrap gap-2 align-items-center">
                <select class="form-select form-select-sm w-auto" :value="set.required ? 'required' : 'optional'"
                        @change="update(next => next[setIndex].required = $event.target.value === 'required')">
                    <option value="required">Required</option>
                    <option value="optional">Optional</option>
                </select>
                <select class="form-select form-select-sm w-auto" :value="set.purpose ?? ''"
                        title="The purpose of this set, a hint for the user, sent over ISO 18013-7 Annex C only"
                        @change="update(next => next[setIndex].purpose = $event.target.value ? Number($event.target.value) : null)">
                    <option value="">No purpose (ISO)</option>
                    <option v-for="purpose in PURPOSES" :key="purpose.value" :value="purpose.value">
                        {{ purpose.label }} (ISO)
                    </option>
                </select>
                <button type="button" class="btn btn-sm btn-light" title="Remove this set"
                        @click="update(next => next.splice(setIndex, 1))"><i class="bi-trash3"></i></button>
            </span>
        </div>
        <div v-for="(option, optionIndex) in set.options" :key="optionIndex"
             class="d-flex flex-wrap gap-2 align-items-center border-top pt-1 mt-1">
            <span class="small text-muted">Option {{ optionIndex + 1 }}</span>
            <div v-for="credential in credentials" :key="credential.uid" class="form-check form-check-inline mb-0">
                <input class="form-check-input" type="checkbox"
                       :id="'set-' + setIndex + '-option-' + optionIndex + '-' + credential.uid"
                       :checked="option.includes(credential.uid)"
                       @change="toggle(setIndex, optionIndex, credential.uid, $event.target.checked)">
                <label class="form-check-label small"
                       :for="'set-' + setIndex + '-option-' + optionIndex + '-' + credential.uid">{{ label(credential) }}</label>
            </div>
            <span class="btn-group btn-group-sm ms-auto">
                <button type="button" class="btn btn-light" :disabled="optionIndex === 0" title="Move up"
                        @click="moveOption(setIndex, optionIndex, -1)"><i class="bi-arrow-up"></i></button>
                <button type="button" class="btn btn-light" :disabled="optionIndex === set.options.length - 1"
                        title="Move down" @click="moveOption(setIndex, optionIndex, 1)"><i class="bi-arrow-down"></i></button>
                <button type="button" class="btn btn-light" :disabled="set.options.length === 1" title="Remove this option"
                        @click="update(next => next[setIndex].options.splice(optionIndex, 1))"><i class="bi-trash3"></i></button>
            </span>
        </div>
        <button type="button" class="btn btn-sm btn-light mt-1"
                @click="update(next => next[setIndex].options.push([]))"><i class="bi-plus"></i>Option</button>
    </div>
    <button type="button" class="btn btn-sm btn-light"
            @click="update(next => next.push({required: false, purpose: null, options: [[]]}))">
        <i class="bi-plus"></i>Set
    </button>

    <div v-if="!sets.some(set => set.required)" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="alert">
        At least one set has to be required, as optional sets alone are satisfied by presenting nothing.
    </div>
    <div v-if="emptyOptions.length" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="alert">
        Select credentials for {{ emptyOptions.join(', ') }}: an option without credentials is satisfied by nothing.
    </div>
    <div v-if="unrequested.length" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="alert">
        No set requests {{ unrequested.map(label).join('; ') }}: add it to an option, or remove the credential.
    </div>
    <div v-if="isoNestedSets.length" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="note">
        ISO 18013-7 Annex C can not express set {{ isoNestedSets.join(', set ') }}, as one of its options contains
        another one, and exactly one has to be satisfied over ISO: request the credentials of the smaller option in a
        required set, and the others in an optional one instead.
    </div>
    <p v-if="sets.some(set => set.purpose)" class="form-text mb-0 mt-2">
        Purposes are sent over ISO 18013-7 Annex C only, as OpenID4VP has no purpose of a credential set.
    </p>
</div>
`
}
