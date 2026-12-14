import {decodeCbor} from '../cbor.js'
import {summarizeRequest} from '../request-summary.js'

// The request of the form in plain language, and the requests the service builds from it, with why a protocol can
// not express it: the DCQL query for
// OpenID4VP, which may be edited to request it as is, and the ISO DeviceRequest for ISO 18013-7 Annex C, which gets
// its reader authentication and WRPRC only when the request is created.
export default {
    props: {
        request: {},
    },
    emits: ['updateDcqlQuery', 'resetDcqlQuery'],
    data() {
        return {tab: 'summary'}
    },
    computed: {
        summary() {
            return summarizeRequest(this.request)
        },
        dcqlAvailable() {
            return this.request.rawDcql || this.request.dcqlQuery != null
        },
        isoAvailable() {
            return !this.request.rawDcql && this.request.deviceRequest != null
        },
        // The DeviceRequest decoded, with encoded CBOR data items decoded too, and byte strings as h'…'
        deviceRequestJson() {
            if (!this.isoAvailable) return null
            try {
                const bytes = Uint8Array.from(this.request.deviceRequest.match(/../g), hex => parseInt(hex, 16))
                return JSON.stringify(decodeCbor(bytes), (key, value) => value instanceof Uint8Array
                    ? `h'${Array.from(value, byte => byte.toString(16).padStart(2, '0')).join('')}'`
                    : value, 2)
            } catch (error) {
                return `Can not decode the DeviceRequest: ${error.message}`
            }
        },
    },
    template: `
<ul class="nav nav-tabs mb-2">
    <li class="nav-item">
        <a :class="'nav-link' + (tab === 'summary' ? ' active' : '')" href="#" @click.prevent="tab = 'summary'">Summary</a>
    </li>
    <li class="nav-item">
        <a :class="'nav-link' + (tab === 'dcql' ? ' active' : '')" href="#" @click.prevent="tab = 'dcql'">
            DCQL <span class="text-muted small">OpenID4VP</span>
            <i :class="dcqlAvailable ? 'bi-check-circle text-success' : 'bi-x-circle text-danger'" class="ms-1"></i>
        </a>
    </li>
    <li class="nav-item">
        <a :class="'nav-link' + (tab === 'iso' ? ' active' : '')" href="#" @click.prevent="tab = 'iso'">
            DeviceRequest <span class="text-muted small">ISO 18013-7 Annex C</span>
            <i v-if="!request.rawDcql" :class="isoAvailable ? 'bi-check-circle text-success' : 'bi-x-circle text-danger'"
               class="ms-1"></i>
        </a>
    </li>
</ul>

<template v-if="tab === 'summary'">
    <p v-if="!summary" class="small text-muted mb-0">The edited DCQL query is requested as is, instead of the form.</p>
    <p v-else-if="summary.every(set => set.options.length === 0)" class="small text-muted mb-0">
        No credential is requested yet: choose a credential type and a presentation type.
    </p>
    <template v-else>
    <div v-for="(set, setIndex) in summary" :key="setIndex" class="mb-3">
        <div class="fw-semibold small">
            {{ set.title }}<span v-if="set.options.length > 1">: one of these options</span>
        </div>
        <div v-for="(option, optionIndex) in set.options" :key="optionIndex"
             :class="set.options.length > 1 ? 'border-start ps-2 ms-1 mt-1' : 'mt-1'">
            <div v-if="set.options.length > 1" class="small text-muted">Option {{ optionIndex + 1 }}</div>
            <div v-for="credential in option" :key="credential.id" class="small mb-1">
                <span class="fw-semibold">{{ credential.name }}</span>
                <span class="text-primary font-monospace ms-1">{{ credential.id }}</span>:
                {{ credential.sentences.join(' ') }}
            </div>
        </div>
    </div>
    </template>
</template>

<template v-else-if="tab === 'dcql'">
    <div v-if="request.rawDcql" class="alert alert-info small py-1 px-2 mb-2 d-flex justify-content-between align-items-center" role="note">
        <span>The edited DCQL query is requested as is, instead of the form.</span>
        <button type="button" class="btn btn-sm btn-light" @click="$emit('resetDcqlQuery')">Use the form again</button>
    </div>
    <div v-else-if="request.dcqlQueryError" class="alert alert-warning small py-1 px-2 mb-2" role="alert">
        {{ request.dcqlQueryError }}
    </div>
    <textarea class="form-control font-monospace small" rows="14" style="resize: vertical"
              :value="request.dcqlQuery"
              placeholder="Enter a DCQL query (JSON)"
              @input="$emit('updateDcqlQuery', $event.target.value)"></textarea>
    <p class="form-text mb-0">Editing the query requests it as is, instead of the form, until the form changes.</p>
</template>

<template v-else>
    <p v-if="request.rawDcql" class="small text-muted mb-0">
        The DeviceRequest of an edited DCQL query is converted from it when the request is created, if ISO can
        express it.
    </p>
    <div v-else-if="request.deviceRequestError" class="alert alert-warning small py-1 px-2 mb-0" role="alert">
        ISO 18013-7 Annex C can not request this: {{ request.deviceRequestError }}
    </div>
    <template v-else-if="deviceRequestJson">
        <pre class="border rounded bg-light p-2 small mb-1" style="max-height: 24rem">{{ deviceRequestJson }}</pre>
        <p class="form-text mb-0">
            Decoded from CBOR, without the reader authentication and the WRPRC added when the request is created.
        </p>
    </template>
</template>
`
}
