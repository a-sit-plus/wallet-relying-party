import {DC_API_PROTOCOLS, dcApiSupport} from '../dc-api-support.mjs'

const PROTOCOL_LABELS = {
    [DC_API_PROTOCOLS.openId4VpSigned]: 'signed OpenID4VP',
    [DC_API_PROTOCOLS.openId4VpUnsigned]: 'unsigned OpenID4VP',
    [DC_API_PROTOCOLS.isoMdoc]: 'ISO 18013-7 Annex C',
}

export default {
    props: [
        'result',
        'changed',
        'error',
        'dcapiSelection',
        'isoMdocRequest',
        // why ISO 18013-7 Annex C can not be offered, e.g. a credential that is not an mdoc
        'isoMdocUnavailableReason',
        'profileNames',
        'flow'
    ],
    data() {
        return {
            activeProfileName: null,
            // Digital Credentials API availability in this browser, and the protocols it offers.
            dcApi: dcApiSupport(window)
        }
    },
    computed: {
        // Test cases of a DC API flow ('annex-c', 'dcapi') offer only the DC API, redirect test cases only links.
        offersLinks() {
            return !this.flow || this.flow === 'redirect'
        },
        offersDcApi() {
            return this.flow !== 'redirect'
        },
        selectedProtocols() {
            const selection = this.dcapiSelection || {}
            return [
                selection.oid4vpMode === 'SIGNED' ? DC_API_PROTOCOLS.openId4VpSigned : null,
                selection.oid4vpMode === 'UNSIGNED' ? DC_API_PROTOCOLS.openId4VpUnsigned : null,
                this.isoMdocRequest && selection.isoMdoc ? DC_API_PROTOCOLS.isoMdoc : null,
            ].filter(Boolean)
        },
        unsupportedProtocols() {
            return this.selectedProtocols.filter(protocol => this.dcApi.allows(protocol) === false)
        },
        unsupportedProtocolLabels() {
            return this.unsupportedProtocols.map(protocol => `${PROTOCOL_LABELS[protocol]} (${protocol})`).join(', ')
        },
        // The browser ignores requests of protocols it does not offer, so the call fails only if none is left.
        noSupportedProtocol() {
            return this.selectedProtocols.length > 0 && this.unsupportedProtocols.length === this.selectedProtocols.length
        },
        regularProfiles() {
            return this.displayProfiles.filter(profile => !this.isDcApiProfile(profile))
        },
        dcApiProfiles() {
            return this.displayProfiles.filter(profile => this.isDcApiProfile(profile))
        },
        displayProfiles() {
            const profiles = this.result?.profiles || []
            return this.profileNames ? profiles.filter(profile => this.profileNames.includes(profile.name)) : profiles
        }
    },
    emits: [
        'generateQrCode',
        'invokeDCAPI',
        'profileTabChanged',
        'update:dcapiSelection'
    ],
    methods: {
        activateProfile(profileName) {
            this.activeProfileName = profileName
            this.$emit('profileTabChanged', profileName)
        },
        ensureActiveProfile() {
            const profiles = this.displayProfiles
            if (profiles.length === 0) {
                this.activeProfileName = null
                return
            }

            if (!profiles.some(profile => profile.name === this.activeProfileName)) {
                this.activateProfile(profiles[0].name)
            }
        }
    },
    watch: {
        result: {
            handler() {
                this.ensureActiveProfile()
            },
            deep: true,
            immediate: true
        }
    },
    mounted() {
        this.ensureActiveProfile()
    },
    template: `
<div v-if="result != null && result.profiles != null && changed.changed" class="z-3 position-absolute rounded w-100">
    <div class="card w-50 mx-auto mt-5 text-center">
        <div class="card-body">
            <h5 class="card-title">Request Data Changed</h5>
            <p class="card-text">You have changed the request data. Please refresh the request by clicking below.</p>
            <button @click="$emit('generateQrCode')" class="btn btn-primary">Refresh Request</button>
        </div>
    </div>
</div>

<div v-if="result != null && result.profiles != null && error.type === 'GENERIC' && !changed.changed" class="z-3 position-absolute rounded w-100">
    <div class="card w-50 mx-auto mt-5 text-center">
        <div class="card-body">
            <h5 class="card-title">Request redeemed</h5>
            <p class="card-text">An error has occurred, or the request has been cancelled. To retry, please refresh the request by clicking below.</p>
            <button @click="$emit('generateQrCode')" class="btn btn-primary">Refresh Request</button>
        </div>
    </div>
</div>

<div v-if="result != null && result.profiles != null"
     class="card mb-3"
     :class="{ 'blur' : changed.changed || error.type === 'GENERIC'}">

    <div class="card-header">
        <ul class="nav nav-tabs card-header-tabs" role="tablist">
            <li class="nav-item" v-for="profile in displayProfiles">
                <button class="nav-link" data-bs-toggle="tab"
                        :data-bs-target="'#tab-' + profile.name"
                        :class="{ 'active' : activeProfileName === profile.name}"
                        @click="activateProfile(profile.name)"
                        type="button">
                    {{ profile.label }}
                </button>
            </li>
        </ul>
    </div>
    <div class="card-body container position-relative">
        <div v-if="error.type === 'INCOMPATIBLE_PRESENTATION_TYPE' && !changed.changed" class="z-3 position-absolute rounded w-100">
            <div class="card w-50 mx-auto mt-3 text-center">
                <div class="card-body">
                    <h5 class="card-title">Incompatible Presentation Type</h5>
                    <p class="card-text">The current representation is not possible together with ISO 18013-7 Annex C. Please set the presentation type to ISO mDoc and refresh the request.</p>
                </div>
            </div>
        </div>
        <div class="tab-content"
             :class="{ 'blur' : error.type === 'INCOMPATIBLE_PRESENTATION_TYPE' && !changed.changed }">
            <div v-for="profile in displayProfiles"
                 class="tab-pane"
                 role="tabpanel"
                 :id="'tab-' + profile.name"
                 :class="{ 'active' : activeProfileName === profile.name}">

                 <p>Details: {{profile.description}}</p>
                <div class="options-grid">
                <div v-if="offersLinks && profile.supportedOptions.includes('CROSS_DEVICE')" class="option-card border rounded p-2 bg-white">
                    <h2>Option A: Cross device</h2>
                    <p>Scan the QR code with your Wallet App:</p>
                    <div class="text-left">
                        <a target="_blank" :href="profile.url">
                            <img width="300px" :src="profile.png"/>
                        </a>
                    </div>
                </div>
                <div v-if="offersLinks && profile.supportedOptions.includes('SAME_DEVICE')" class="option-card border rounded p-2 bg-white">
                    <h2>Option B: Same device</h2>
                    <p>Click the following button to open the Wallet App on this device:</p>
                    <div class="text-center">
                        <a target="_blank" :href="profile.url" class="btn btn-primary m-3">Open App Wallet</a>
                    </div>
                    <p>The whole link is: <a target="_blank" :href="profile.url">{{ profile.url }}</a></p>
                </div>
                
                <div v-if="offersDcApi && profile.supportedOptions.includes('DC_API')" class="option-card border rounded p-2 bg-white">
                    <h2>{{ offersLinks ? 'Option C: ' : '' }}Digital Credentials API</h2>
                    <div v-if="!dcApi.available" class="alert mb-0" :class="flow ? 'alert-danger' : 'alert-info'" role="alert">
                        This browser does not support the Digital Credentials API<span v-if="flow">, which this test case requires</span>.
                        <span v-if="!flow">Use Option A or B, or </span>Open this page in a browser that supports <code>navigator.credentials.get({ digital })</code>.
                    </div>
                    <template v-else>
                    <p v-if="!flow">Select the request types to offer in a single browser call:</p>
                    <p v-else>Protocol: <strong>{{ flow === 'annex-c' ? 'ISO 18013-7 Annex C' : 'OpenID4VP' }}</strong></p>
                    <fieldset v-if="!flow" class="text-start mb-2">
                        <legend class="fs-6 fw-bold">OpenID4VP</legend>
                        <div class="form-check">
                            <input class="form-check-input" type="radio" :id="'dcapi-oid4vp-none-' + profile.name"
                                   :name="'dcapi-oid4vp-' + profile.name"
                                   :checked="dcapiSelection.oid4vpMode === 'NONE'"
                                   @change="$emit('update:dcapiSelection', { ...dcapiSelection, oid4vpMode: 'NONE' })">
                            <label class="form-check-label" :for="'dcapi-oid4vp-none-' + profile.name">None</label>
                        </div>
                        <div class="form-check">
                            <input class="form-check-input" type="radio" :id="'dcapi-oid4vp-signed-' + profile.name"
                                   :name="'dcapi-oid4vp-' + profile.name"
                                   :checked="dcapiSelection.oid4vpMode === 'SIGNED'"
                                   @change="$emit('update:dcapiSelection', { ...dcapiSelection, oid4vpMode: 'SIGNED' })">
                            <label class="form-check-label" :for="'dcapi-oid4vp-signed-' + profile.name">Signed OpenID4VP</label>
                        </div>
                        <div class="form-check">
                            <input class="form-check-input" type="radio" :id="'dcapi-oid4vp-unsigned-' + profile.name"
                                   :name="'dcapi-oid4vp-' + profile.name"
                                   :checked="dcapiSelection.oid4vpMode === 'UNSIGNED'"
                                   @change="$emit('update:dcapiSelection', { ...dcapiSelection, oid4vpMode: 'UNSIGNED' })">
                            <label class="form-check-label" :for="'dcapi-oid4vp-unsigned-' + profile.name">Unsigned OpenID4VP</label>
                        </div>
                    </fieldset>
                    <div v-if="!flow && isoMdocRequest" class="form-check text-start">
                        <input class="form-check-input" type="checkbox" :id="'dcapi-iso-' + profile.name"
                               :checked="dcapiSelection.isoMdoc === true"
                               @change="$emit('update:dcapiSelection', { ...dcapiSelection, isoMdoc: $event.target.checked })">
                        <label class="form-check-label" :for="'dcapi-iso-' + profile.name">ISO 18013-7 Annex C</label>
                    </div>
                    <div v-if="(!flow || flow === 'annex-c') && !isoMdocRequest && isoMdocUnavailableReason"
                         class="alert alert-info small text-start py-1 px-2 mb-2" role="note">
                        ISO 18013-7 Annex C is not available: {{ isoMdocUnavailableReason }}
                    </div>
                    <div v-if="!flow" class="form-check text-start">
                        <input class="form-check-input" type="checkbox" :id="'dcapi-encrypt-' + profile.name"
                               :checked="dcapiSelection.encrypt !== false"
                               @change="$emit('update:dcapiSelection', { ...dcapiSelection, encrypt: $event.target.checked })">
                        <label class="form-check-label" :for="'dcapi-encrypt-' + profile.name">Encrypt response (OpenID4VP)</label>
                    </div>
                    <div v-if="unsupportedProtocols.length" class="alert mt-3 mb-0 text-start"
                         :class="noSupportedProtocol ? 'alert-danger' : 'alert-warning'" role="alert">
                        This browser does not offer {{ unsupportedProtocolLabels }} over the Digital Credentials API<span v-if="!noSupportedProtocol">, so it will not be part of the request</span>.
                        <span v-if="noSupportedProtocol">Open this page in a browser that supports this protocol<span v-if="!flow">, or select another one</span>.</span>
                    </div>
                    <div class="text-center mt-3">
                        <button @click="$emit('invokeDCAPI', profile.dcApiUrl || profile.url, dcapiSelection)"
                                :disabled="(dcapiSelection.oid4vpMode === 'NONE' && !(isoMdocRequest && dcapiSelection.isoMdoc)) || noSupportedProtocol"
                                class="btn btn-primary">Start Request</button>
                    </div>
                    </template>
                </div>
                
                </div>
            </div>
        </div>
    </div>
</div>
`
}
