import {formatPath, pathKey} from '../claim-paths.js'

// Claims picked from a list, each by the key of its path: shown as removable badges, with a select to add another
const ClaimPicker = {
    props: {
        claims: {default: () => []},
        // the claims that may be added, as {key, label, depth, shownPath}
        addable: {default: () => []},
        // label and full path of each claim by its key
        names: {default: () => new Map()},
        placeholder: {default: 'Add a claim…'},
    },
    emits: ['update'],
    methods: {
        add(event) {
            const key = event.target.value
            event.target.value = ''
            if (key) this.$emit('update', [...this.claims, key])
        },
        remove(key) {
            this.$emit('update', this.claims.filter(it => it !== key))
        },
    },
    template: `
<span v-for="claim in claims" :key="claim" class="badge text-bg-light border me-1 mb-1"
      :title="names.get(claim)?.title || claim">
    {{ names.get(claim)?.label || claim }}
    <button type="button" class="btn-close ms-1" style="font-size: .5rem" aria-label="Remove"
            @click="remove(claim)"></button>
</span>
<select class="form-select form-select-sm mt-1" @change="add($event)">
    <option value="">{{ placeholder }}</option>
    <option v-for="row in addable" :key="row.key" :value="row.key">
        {{ '\u00a0'.repeat(row.depth * 2) }}{{ row.label }} ({{ row.shownPath }})
    </option>
</select>
`
}

export default {
    props: {
        credential: {}
    },
    components: {
        'claim-picker': ClaimPicker,
    },
    emits: [
        'updateAttribute',
        // optional claims ({type: 'optional', claims}) or alternative ones ({type: 'alternatives', options}), or none
        'updateExtraClaims',
    ],
    computed: {
        // ISO mdoc elements are always individually disclosable; SD-JWT claims only when their type metadata do not
        // mark them as never selectively disclosable (sd). Without any such claim, the credential is presented
        // all-or-nothing (the v-else branch).
        selectable() {
            return this.isMdoc || (this.credential.attributes || []).some(attr => attr.sd !== false)
        },
        isMdoc() {
            return this.credential.representation?.value === 'ISO_MDOC'
        },
        // The claims depth-first, each under the claim it is nested in (its parent path, as the type metadata
        // structure it, e.g. ["address", "street_address"] under ["address"]), with its nesting depth.
        rows() {
            const items = this.credential.attributes || []
            const children = new Map()
            const roots = []
            const known = new Set(items.map(item => pathKey(item.path)))
            for (const item of items) {
                const parentKey = item.parent ? pathKey(item.parent) : null
                if (parentKey && known.has(parentKey)) {
                    if (!children.has(parentKey)) children.set(parentKey, [])
                    children.get(parentKey).push(item)
                } else {
                    roots.push(item)
                }
            }
            const rows = []
            const visit = (item, depth) => {
                rows.push({item, depth})
                for (const child of children.get(pathKey(item.path)) || []) visit(child, depth + 1)
            }
            roots.forEach(item => visit(item, 0))
            return rows
        },
        extraClaims() {
            return this.credential.extraClaims || null
        },
        // Label and full path of each claim by its key, for the claim pickers
        names() {
            return new Map(this.rows.map(row => [pathKey(row.item.path), {label: row.item.label, title: this.fullPath(row.item)}]))
        },
        // For an mdoc, how ISO 18013-7 Annex C requests the alternative claims, as VC-K converts them (ItemsRequest
        // .ofCombinations): claims all options share are requested directly, and the other claim of the first option
        // with the other options as its alternatives. If an option has no other claims, e.g. it is empty, or every
        // other option contains it, ISO can not express it, and only the shared claims are requested. If the first
        // option has several other claims, ISO would replace each on its own, so a response could mix the options:
        // then the request can not be sent over ISO at all.
        isoAlternatives() {
            if (!this.isMdoc || this.extraClaims?.type !== 'alternatives') return null
            const options = this.extraClaims.options
            const shared = options.reduce((first, second) => first.filter(key => second.includes(key)))
            const rests = options.map(option => option.filter(key => !shared.includes(key)))
            // the same options once each, as VC-K requests them
            const distinctRests = rests.filter((rest, index) =>
                rests.findIndex(other => JSON.stringify([...other].sort()) === JSON.stringify([...rest].sort())) === index)
            // options without differences, e.g. a single one, are requested exactly, without alternatives
            if (distinctRests.length === 1) return null
            const unexpressible = rests
                .map((rest, index) => rest.length === 0 ? index + 1 : null)
                .filter(Boolean)
            const firstHasSeveral = unexpressible.length === 0 && distinctRests[0].length > 1
            return {shared, unexpressible, firstHasSeveral}
        },
        // The claims that are not checked, which may be optional or alternatives, as the checked ones are required
        uncheckedRows() {
            return this.rows
                .filter(row => !row.item.isSelected && row.item.sd !== false)
                .map(row => ({key: pathKey(row.item.path), label: row.item.label, depth: row.depth, shownPath: this.shownPath(row.item)}))
        },
    },
    methods: {
        key(item) {
            return this.credential.uid + '-' + pathKey(item.path)
        },
        // The path below its parent, or for an mdoc the data element identifier, its name space being in the title
        shownPath(item) {
            if (this.isMdoc && item.path.length === 2) return item.path[1]
            return formatPath(item.path.slice(item.parent ? item.parent.length : 0))
        },
        fullPath(item) {
            return formatPath(item.path)
        },
        indent(depth) {
            return {marginLeft: `${depth * 1.5}rem`}
        },
        addable(claims) {
            return this.uncheckedRows.filter(row => !claims.includes(row.key))
        },
        updateExtraClaims(extraClaims) {
            this.$emit('updateExtraClaims', this.credential, extraClaims)
        },
        updateOption(index, claims) {
            const options = this.extraClaims.options.map((option, i) => i === index ? claims : option)
            this.updateExtraClaims({type: 'alternatives', options})
        },
        addOption() {
            this.updateExtraClaims({type: 'alternatives', options: [...this.extraClaims.options, []]})
        },
        removeOption(index) {
            const options = this.extraClaims.options.filter((_, i) => i !== index)
            this.updateExtraClaims(options.length ? {type: 'alternatives', options} : null)
        },
        // Moves an option up or down in the order of preference
        moveOption(index, offset) {
            const options = [...this.extraClaims.options]
            const [option] = options.splice(index, 1)
            options.splice(index + offset, 0, option)
            this.updateExtraClaims({type: 'alternatives', options})
        },
    },
    template: `
<p v-if="credential.attributes.length == 0">Please select a Credential Type.</p>
<template v-else-if="selectable">
    <div v-for="row in rows"
         :key="key(row.item)"
         :title="fullPath(row.item)"
         :style="indent(row.depth)"
         class="form-check">
        <input class="attributes form-check-input"
               type="checkbox"
               :name="credential.uid + '-attributes'"
               :checked="row.item.isSelected || row.item.sd === false"
               :disabled="row.item.sd === false"
               @click="$emit('updateAttribute', row.item)">
        <label class="form-check-label">
            {{ row.item.label }} <span class="text-primary font-monospace">{{ shownPath(row.item) }}</span>
            <span v-if="row.item.sd === false" class="text-body-secondary small"
                  title="Not selectively disclosable, so presented with every presentation of the credential">
                (always presented)</span>
        </label>
    </div>

    <div v-if="!extraClaims" class="mt-2">
        <button type="button" class="btn btn-sm btn-light me-1" @click="updateExtraClaims({type: 'optional', claims: []})"
                title="Request further claims only if the credential contains them">
            <i class="bi-plus"></i>Optional claims
        </button>
        <button type="button" class="btn btn-sm btn-light" @click="updateExtraClaims({type: 'alternatives', options: [[], []]})"
                title="Request one of several combinations of further claims">
            <i class="bi-plus"></i>Alternative claims
        </button>
    </div>

    <div v-else-if="extraClaims.type === 'optional'" class="border rounded p-2 mt-2">
        <div class="d-flex justify-content-between align-items-center">
            <span class="fw-semibold small">Optional claims</span>
            <button type="button" class="btn btn-sm btn-light" title="Remove the optional claims"
                    @click="updateExtraClaims(null)"><i class="bi-trash3"></i></button>
        </div>
        <p class="form-text mt-0 mb-1">
            Presented with the checked claims only if the credential contains all of them.
        </p>
        <div v-if="isMdoc" class="alert alert-warning small py-1 px-2 mb-1" role="note">
            ISO 18013-7 Annex C can not request optional claims, as ISO has no optional data elements:
            over ISO, only the checked claims are requested, without these.
        </div>
        <claim-picker :claims="extraClaims.claims" :addable="addable(extraClaims.claims)" :names="names"
                      @update="claims => updateExtraClaims({type: 'optional', claims})"></claim-picker>
    </div>

    <div v-else class="border rounded p-2 mt-2">
        <div class="d-flex justify-content-between align-items-center">
            <span class="fw-semibold small">Alternative claims</span>
            <button type="button" class="btn btn-sm btn-light" title="Remove the alternative claims"
                    @click="updateExtraClaims(null)"><i class="bi-trash3"></i></button>
        </div>
        <p class="form-text mt-0 mb-1">
            Presented with the checked claims: the first option the credential satisfies.
        </p>
        <div v-for="(option, index) in extraClaims.options" :key="index" class="mb-2">
            <div class="d-flex justify-content-between align-items-center">
                <span class="small">
                    Option {{ index + 1 }}<span v-if="index === 0" class="text-muted"> (preferred)</span>
                    <span v-if="option.length === 0" class="text-muted">: no further claims</span>
                </span>
                <span class="btn-group btn-group-sm">
                    <button type="button" class="btn btn-light" :disabled="index === 0" title="Prefer this option"
                            @click="moveOption(index, -1)"><i class="bi-arrow-up"></i></button>
                    <button type="button" class="btn btn-light" :disabled="index === extraClaims.options.length - 1"
                            title="Prefer the next option" @click="moveOption(index, 1)"><i class="bi-arrow-down"></i></button>
                    <button type="button" class="btn btn-light" title="Remove this option"
                            @click="removeOption(index)"><i class="bi-trash3"></i></button>
                </span>
            </div>
            <claim-picker :claims="option" :addable="addable(option)" :names="names"
                          @update="claims => updateOption(index, claims)"></claim-picker>
        </div>
        <button type="button" class="btn btn-sm btn-light" @click="addOption()"><i class="bi-plus"></i>Option</button>
        <div v-if="isoAlternatives && isoAlternatives.unexpressible.length" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="note">
            ISO 18013-7 Annex C can not express
            option {{ isoAlternatives.unexpressible.join(', option ') }}, as
            {{ isoAlternatives.unexpressible.length > 1 ? 'they add' : 'it adds' }} no claim to those all options share:
            over ISO, only the checked claims<span v-if="isoAlternatives.shared.length"> and those all options share</span>
            are requested, without any alternatives.
        </div>
        <div v-else-if="isoAlternatives && isoAlternatives.firstHasSeveral" class="alert alert-warning small py-1 px-2 mt-2 mb-0" role="note">
            ISO 18013-7 Annex C can not request these alternatives, as option 1 has several claims besides those all
            options share: ISO replaces each of them with an alternative on its own, so a response could mix the
            options. Over ISO, this request is not offered; put an option with a single further claim first instead.
        </div>
        <div v-else-if="isoAlternatives" class="alert alert-info small py-1 px-2 mt-2 mb-0" role="note">
            Over ISO 18013-7 Annex C, the claim of option 1 is requested with the other options as its alternatives:
            the wallet may replace it by a whole other option, and wallets before ISO/IEC 18013-5:2026 present option 1
            only.
        </div>
    </div>
</template>
<div v-else>
    <p>For this credential, attributes can not be selectively disclosed.</p>
    <ul class="list-group list-group-flush">
        <li class="list-group-item" v-for="row in rows" :key="key(row.item)" :style="indent(row.depth)">
            {{ row.item.label }} <span class="text-primary font-monospace">{{ shownPath(row.item) }}</span>
        </li>
    </ul>
</div>
`
}
